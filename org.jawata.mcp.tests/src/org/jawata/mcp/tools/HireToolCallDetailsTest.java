package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A finished hire's answer carries the details its brain's calls kept (28h-C26-25 slice B, T5b fix): {@code callDetails}, keyed by the
 * call's position as text. Driven through {@link HireTool} itself, with the stand-in ACP agent as the brain, so the registry sees the
 * calls on the hire's own thread exactly as a real hire does; {@link HireRegistry}'s own tests prove the registry side.
 */
class HireToolCallDetailsTest {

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
        ttl_secs: 900
        max_iterations: 1
        cost_budget_usd: 2.0
        max_tool_steps: 80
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
        dir = Files.createTempDirectory("jawata-hire-call-details-");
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
    @DisplayName("28h-C26-25 T5b: a finished hire's answer carries callDetails under the position of its call, with the status its brain's completed update gave")
    void aFinishedHiresAnswerCarriesTheDetailsOfItsCall() throws Exception {
        Map<String, Object> data = dataOf(toolWithBrain().execute(hireArgs("ENDCALL:completed")));

        assertTrue(data.get("callDetails") instanceof Map, "the answer carries no callDetails; toolSteps: " + data.get("toolSteps")
            + ", callLines: " + data.get("callLines") + ", progressLines: " + data.get("progressLines"));
        Map<?, ?> detail = (Map<?, ?>) ((Map<?, ?>) data.get("callDetails")).get("0");
        assertEquals("completed", detail.get("status"), "the status of call 0: " + detail);
    }

    @Test
    @DisplayName("28h-C26-25 T5b, the control: a hire whose brain made no call has no callDetails key in its answer")
    void aHireWhoseCallsSaidNothingHasNoCallDetailsKey() throws Exception {
        Map<String, Object> data = dataOf(toolWithBrain().execute(hireArgs("PLAIN")));

        assertTrue(data.containsKey("plan"), "the hire was not accounted; its keys: " + data.keySet());
        assertFalse(data.containsKey("callDetails"), "a hire with no call details was given callDetails: " + data.get("callDetails"));
    }

    private static void assertAll(org.junit.jupiter.api.function.Executable... checks) {
        org.junit.jupiter.api.Assertions.assertAll(checks);
    }

    /** A hire tool whose cataloguer brain is the stand-in ACP agent, started through the engine's own ACP client. */
    private HireTool toolWithBrain() throws Exception {
        String brains = JSON.writeValueAsString(Map.of("claude-code", standInAcpProgram()));
        return new Finished(host, artifacts, plans, () -> events, HireToolCallDetailsTest::registry,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null,
            () -> settings(brains), null, () -> null);
    }

    /** Runs the hire on the calling thread and answers with its finished result, as HireToolTest's Finishing does. */
    private static final class Finished extends HireTool {

        Finished(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans, java.util.function.Supplier<LearnerEventStore> journal,
                 java.util.function.Supplier<ToolRegistry> registry, java.util.function.Supplier<SelfEndpoint> self,
                 java.util.function.Supplier<org.jawata.mcp.knowledge.ExperienceStore> rules,
                 java.util.function.Supplier<org.jawata.spi.host.EngineSettings> settings,
                 java.util.function.Function<String, org.jawata.mcp.knowledge.ExperienceRetrieval.AreaMap> area,
                 java.util.function.Supplier<org.jawata.spi.lang.SourceUnits> sourceUnits) {
            super(host, artifacts, plans, journal, registry, self, rules, settings, area, sourceUnits);
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            return runAndKeep(arguments, new HireCall(arguments, org.jawata.mcp.models.CallerIdentity.serving()));
        }
    }

    /** The seat's brain as the settings store holds it, and the brains the host gives: the stand-in ACP program under claude-code. */
    private static org.jawata.spi.host.EngineSettings settings(String brains) {
        return key -> {
            if (HireTool.BRAINS_SETTING.equals(key)) {
                return Optional.of(brains);
            }
            if (SettingKeys.SEATS_BRAINS.name().equals(key)) {
                return Optional.of("cataloguer=claude-code/claude-sonnet-5");
            }
            return Optional.empty();
        };
    }

    private Map<String, Object> standInAcpProgram() throws Exception {
        Path source = dir.resolve("FakeAcpAgent.java");
        try (InputStream in = HireToolCallDetailsTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in ACP agent is not among the test resources");
            Files.write(source, in.readAllBytes());
        }
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        return Map.of("command", List.of(java, source.toString()), "env", Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    private JsonNode hireArgs(String brief) {
        return JSON.createObjectNode()
            .put("hirer", "chief-engineer")
            .put("seat", "cataloguer")
            .put("seatFile", seat.toString())
            .put("brief", brief)
            .put("task", "describing the execution package")
            .put("workingDirectory", dir.toString())
            .set("steps", JSON.createArrayNode().add(
                JSON.createObjectNode().put("tool", "compile_workspace")
                    .set("arguments", JSON.createObjectNode())));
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ToolResponse response) {
        assertTrue(response.isSuccess(), "the hire was refused: " + (response.getError() == null ? "no error given" : response.getError().getMessage()));
        return (Map<String, Object>) response.getData();
    }
}
