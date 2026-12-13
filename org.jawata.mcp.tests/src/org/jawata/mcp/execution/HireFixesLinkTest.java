package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.tools.HireTool;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R-A5b: a hire issued through the hire tool with {@code fixes} naming plan P leaves, in the registry, the link from P to the new hire's
 * own plan id, once; a hire issued without {@code fixes} leaves none. Full hires run through {@link HireTool#execute} with a stand-in ACP agent
 * as the brain, as in {@link HireAnswerDataKeysTest}; each is read from the answer the registry kept for it.
 */
class HireFixesLinkTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String SEAT = """
        ---
        name: cataloguer
        brain: claude-code
        model: claude-sonnet-5
        kind: code
        effort: medium
        tools: [inspect, search_symbols, analyze, experience]
        gates: []
        replace_at: 256k
        ---
        You are the cataloguer seat.
        """;

    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;
    private HostProcesses host;
    private Path seat;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        dir = Files.createTempDirectory("jawata-hire-fixes-link-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        host = HostProcesses.system();
        seat = dir.resolve("cataloguer.md");
        Files.writeString(seat, SEAT);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // best effort; the temp dir is the OS's problem after this
                    }
                });
            }
        }
    }

    @Test
    @DisplayName("a hire issued with fixes naming plan P records the link P to its own plan id, and P then reads as superseded once nothing runs it")
    void aHireWithFixesRecordsTheLinkToItsOwnPlan() throws Exception {
        String corrected = "plan-fixes-link-corrected-" + System.nanoTime();
        ObjectNode args = hireArgs("FIXESLINK names it " + System.nanoTime());
        args.put("fixes", corrected);

        ToolResponse started = hireTool().execute(args);
        String ownPlan = plan(started);
        keptAnswerOf(ownPlan);

        assertAll(
            () -> assertEquals(Optional.of(ownPlan), HireRegistry.shared().fixedBy(corrected), "the link from the corrected plan to the new hire's plan"),
            () -> assertTrue(HireRegistry.shared().isSupersededByFix(corrected), "the corrected plan nobody runs, named by a hire's fixes"));
    }

    @Test
    @DisplayName("a hire issued without fixes, or with a blank one, records no link")
    void aHireWithoutFixesRecordsNoLink() throws Exception {
        ObjectNode plain = hireArgs("FIXESLINK plain " + System.nanoTime());
        ObjectNode blank = hireArgs("FIXESLINK blank " + System.nanoTime());
        blank.put("fixes", "  ");

        String plainPlan = plan(hireTool().execute(plain));
        String blankPlan = plan(hireTool().execute(blank));
        keptAnswerOf(plainPlan);
        keptAnswerOf(blankPlan);

        assertAll(
            () -> assertEquals(Optional.empty(), HireRegistry.shared().fixedBy(plainPlan), "a link keyed by the hire's own plan"),
            () -> assertEquals(Optional.empty(), HireRegistry.shared().fixedBy(blankPlan), "a link keyed by the hire's own plan"),
            () -> assertEquals(Optional.empty(), HireRegistry.shared().fixedBy(""), "a link keyed by a blank plan id"),
            () -> assertFalse(HireRegistry.shared().isSupersededByFix(plainPlan), "a plan no hire's fixes names"),
            () -> assertFalse(HireRegistry.shared().isSupersededByFix(blankPlan), "a plan no hire's fixes names"));
    }

    @Test
    @DisplayName("a second hire naming the same plan leaves the first link as it was")
    void aSecondHireNamingThePlanLeavesTheFirstLink() throws Exception {
        String corrected = "plan-fixes-link-twice-" + System.nanoTime();
        ObjectNode first = hireArgs("FIXESLINK first " + System.nanoTime());
        first.put("fixes", corrected);
        ObjectNode second = hireArgs("FIXESLINK second " + System.nanoTime());
        second.put("fixes", corrected);

        String firstPlan = plan(hireTool().execute(first));
        keptAnswerOf(firstPlan);
        String secondPlan = plan(hireTool().execute(second));
        keptAnswerOf(secondPlan);

        assertEquals(Optional.of(firstPlan), HireRegistry.shared().fixedBy(corrected), "the link is written once, by the first hire that names the plan");
    }

    // ---------------------------------------------------------------- fixture, as in HireAnswerDataKeysTest

    private HireTool hireTool() throws Exception {
        String brains = JSON.writeValueAsString(Map.of("claude-code", standInAcpProgram()));
        return new HireTool(host, artifacts, plans, () -> events, HireFixesLinkTest::registry,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null,
            () -> settings(brains), null, () -> null);
    }

    private static org.jawata.spi.host.EngineSettings settings(String brains) {
        return key -> {
            if (HireTool.BRAINS_SETTING.equals(key)) {
                return Optional.of(brains);
            }
            if (SettingKeys.SEATS_BRAINS.name().equals(key)) {
                return Optional.of("cataloguer=claude-code/claude-sonnet-5");
            }
            if (HireTool.MIN_FREE_MEMORY_SETTING.equals(key) || HireTool.STALL_STOP_SETTING.equals(key)) {
                return Optional.of("0");
            }
            return Optional.empty();
        };
    }

    /** The stand-in ACP agent, started through the host's java; it answers and ends. */
    private Map<String, Object> standInAcpProgram() throws Exception {
        String text;
        try (InputStream in = HireFixesLinkTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in ACP agent is not among the test resources");
            text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        Path source = dir.resolve("FakeAcpAgent.java");
        Files.writeString(source, text);
        Files.writeString(dir.resolve("cost"), "0.1");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        return Map.of("command", List.of(java, source.toString()), "env", Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_WORK", dir.toString()));
    }

    private ObjectNode hireArgs(String brief) {
        ObjectNode args = JSON.createObjectNode()
            .put("hirer", "chief-engineer")
            .put("seat", "cataloguer")
            .put("seatFile", seat.toString())
            .put("brief", brief)
            .put("task", "describing the execution package")
            .put("workingDirectory", dir.toString());
        args.set("steps", JSON.createArrayNode().add(
            JSON.createObjectNode().put("tool", "compile_workspace")
                .set("arguments", JSON.createObjectNode())));
        return args;
    }

    /** The plan id the call answered for the hire it started. */
    @SuppressWarnings("unchecked")
    private static String plan(ToolResponse started) {
        assertTrue(started.isSuccess(), "the hire was refused: " + (started.getError() == null ? "no error given" : started.getError().getMessage()));
        return String.valueOf(((Map<String, Object>) started.getData()).get("hireId"));
    }

    /** The answer the registry kept for the hire: the call answers when the plan is open, and the answer lands when the hire ends. */
    private static JsonNode keptAnswerOf(String plan) throws Exception {
        long until = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < until) {
            Optional<JsonNode> kept = HireRegistry.shared().answerOfPlan(plan);
            if (kept.isPresent()) {
                return kept.get();
            }
            Thread.sleep(200);
        }
        return fail("no answer was kept for plan " + plan + " within 120 seconds");
    }

    private static ToolRegistry registry() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(cleanGate("compile_workspace"));
        registry.register(cleanGate("run_tests"));
        return registry;
    }

    private static Tool cleanGate(String name) {
        return new Tool() {
            @Override
            public String getName() {
                return name;
            }

            @Override
            public String getDescription() {
                return "a gate fixture";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        };
    }
}
