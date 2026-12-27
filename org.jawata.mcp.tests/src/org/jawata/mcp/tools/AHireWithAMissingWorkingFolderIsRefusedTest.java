package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcessOutcome;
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
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * A hire whose working folder does not exist is refused before its program is started (Stage 5, step 5.8,
 * finding 28i-R11main-1). The brain is a recording stand-in that refuses every start, so no real process runs.
 */
class AHireWithAMissingWorkingFolderIsRefusedTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The cataloguer seat's frontmatter, as HireToolTest holds it. */
    private static final String CATALOGUER_SEAT = """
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

    private static final String PANEL_BRIEF = "Describe every member of org.jawata.mcp.execution.";

    private static final String FIXTURE_CHOICES = "cataloguer=claude-code/claude-sonnet-5;developer=claude-code/claude-sonnet-5;"
        + "pm=claude-code/claude-sonnet-5;consultant=claude-code/claude-sonnet-5;test-manager=claude-code/claude-sonnet-5;"
        + "observer=claude-code/claude-sonnet-5;chief-engineer=claude-code/claude-sonnet-5;senior-developer=claude-code/claude-sonnet-5";
    private static final String FIXTURE_REGISTRY = "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"},"
        + "\"cursor\":{\"vendor\":\"cursor\",\"model\":\"Sonnet\"},\"codex\":{\"vendor\":\"openai\",\"model\":\"codex\"},"
        + "\"copilot\":{\"vendor\":\"github\",\"model\":\"copilot\"},\"antigravity\":{\"vendor\":\"google\",\"model\":\"gemini\"}}";

    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;
    private HostProcesses host;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-hire-missing-folder-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        host = new StandInOnlyHost(HostProcesses.system());
    }

    @AfterEach
    void tearDown() throws Exception {
        untilThatHireHasLeft();
        if (store != null) {
            store.close();
        }
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // best effort
                    }
                });
            }
        }
    }

    @Test
    @DisplayName("5.8: a hire whose working folder does not exist is refused naming that folder by its full path and the words 'does not exist or is not a folder'")
    void aHireWithAMissingFolderIsRefusedNamingIt() throws Exception {
        Path missing = dir.resolve("no-such-folder");
        List<List<String>> started = new ArrayList<>();

        ToolResponse response = toolWith(aHostRecording(started, true)).execute(hireArgs(seatFile(CATALOGUER_SEAT), missing));
        String report = theReportOf(response);
        untilThatHireHasLeft();

        assertAll(
            () -> assertTrue(report.contains("finished"), "the hire did not end: " + report),
            () -> assertTrue(report.contains(missing.toAbsolutePath().normalize().toString()),
                "the refusal does not name the folder: " + report),
            () -> assertTrue(report.contains("does not exist or is not a folder"), report));
    }

    @Test
    @DisplayName("5.8: a hire whose working folder does not exist starts no process")
    void aHireWithAMissingFolderStartsNothing() throws Exception {
        Path missing = dir.resolve("no-such-folder");
        List<List<String>> started = new ArrayList<>();

        toolWith(aHostRecording(started, true)).execute(hireArgs(seatFile(CATALOGUER_SEAT), missing));
        untilThatHireHasLeft();

        assertTrue(started.isEmpty(), "a process was started in a missing folder: " + started);
    }

    @Test
    @DisplayName("5.8 control: a hire whose working folder exists is not refused for that reason and is asked to start once")
    void aHireWithAnExistingFolderIsNotRefusedForTheFolder() throws Exception {
        List<List<String>> started = new ArrayList<>();

        ToolResponse response = toolWith(aHostRecording(started, true)).execute(hireArgs(seatFile(CATALOGUER_SEAT), dir));
        untilThatHireHasLeft();

        assertAll(
            () -> assertFalse(String.valueOf(response.getError()).contains("does not exist or is not a folder"), String.valueOf(response.getError())),
            () -> assertEquals(1, started.size(), "the stand-in was not asked to start once: " + started));
    }

    /** What hire_wait answers once the hire the response started has ended (the hire runs on, so its end is collected as a client does). */
    private static String theReportOf(ToolResponse started) {
        String hireId = String.valueOf(((Map<?, ?>) started.getData()).get("hireId"));
        ObjectNode wait = JSON.createObjectNode().put("hireId", hireId).put("waitSeconds", 30);
        return String.valueOf(new HireWaitTool(HireRegistry.shared()).execute(wait).getData());
    }

    /** Waits for the cataloguer hire of PANEL_BRIEF to leave the registry, as HireToolTest#untilThatHireHasLeft does. */
    private static void untilThatHireHasLeft() throws InterruptedException {
        long until = System.nanoTime() + 8_000_000_000L;
        while (System.nanoTime() < until && HireRegistry.shared().nameOf("cataloguer", PANEL_BRIEF).isPresent()) {
            Thread.sleep(20);
        }
        if (HireRegistry.shared().nameOf("cataloguer", PANEL_BRIEF).isPresent()) {
            HireRegistry.shared().stopNaming("cataloguer", PANEL_BRIEF);
            until = System.nanoTime() + 3_000_000_000L;
            while (System.nanoTime() < until && HireRegistry.shared().nameOf("cataloguer", PANEL_BRIEF).isPresent()) {
                Thread.sleep(20);
            }
        }
    }

    private Path seatFile(String markdown) throws Exception {
        Path file = Files.createTempFile(dir, "seat-", ".md");
        Files.writeString(file, markdown);
        return file;
    }

    private JsonNode hireArgs(Path seat, Path workingFolder) {
        ObjectNode args = JSON.createObjectNode();
        args.put("hirer", "chief-engineer");
        args.put("seat", "cataloguer");
        args.put("seatFile", seat.toString());
        args.put("brief", PANEL_BRIEF);
        args.put("task", "describing the execution package");
        args.put("workingDirectory", workingFolder.toString());
        args.set("steps", JSON.createArrayNode().add(
            JSON.createObjectNode().put("tool", "compile_workspace").set("arguments", JSON.createObjectNode())));
        return args;
    }

    private HireTool toolWith(HostProcesses processes) {
        return new Hires(processes, artifacts, plans, () -> events);
    }

    /** A hire tool with the seat choices and brain registry the HireToolTest fixtures hold, and the resident's endpoint. */
    private static final class Hires extends HireTool {

        Hires(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans, java.util.function.Supplier<LearnerEventStore> journal) {
            super(host, artifacts, plans, journal, () -> aRegistryWithACleanGate(),
                () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null, () -> settingsWith(Map.of()), null, () -> null);
        }
    }

    private static org.jawata.spi.host.EngineSettings settingsWith(Map<String, String> given) {
        return key -> {
            if (given.containsKey(key)) {
                return Optional.ofNullable(given.get(key));
            }
            if (SettingKeys.SEATS_BRAINS.name().equals(key)) {
                return Optional.of(FIXTURE_CHOICES);
            }
            if (HireTool.BRAINS_SETTING.equals(key)) {
                return Optional.of(FIXTURE_REGISTRY);
            }
            return Optional.empty();
        };
    }

    private static ToolRegistry aRegistryWithACleanGate() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(aCleanGate("compile_workspace"));
        registry.register(aCleanGate("run_tests"));
        return registry;
    }

    private static Tool aCleanGate(String name) {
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

    /** A host that records every command it is asked to start and runs the real one, or refuses it when told to. */
    private HostProcesses aHostRecording(List<List<String>> started, boolean refuse) {
        return new HostProcesses() {
            @Override
            public Process start(HostCommand command) throws IOException {
                if (command.workingDirectory() != null && !Files.isDirectory(command.workingDirectory())) {
                    // The real host is asked: it refuses a missing folder before any program is started, so nothing runs here.
                    return host.start(command);
                }
                started.add(command.argv());
                if (refuse) {
                    throw new IOException("no such brain on this machine");
                }
                return host.start(command);
            }

            @Override
            public HostProcessOutcome run(HostCommand command) throws InterruptedException {
                return host.run(command);
            }

            @Override
            public List<String> executableCandidates(String base) {
                return host.executableCandidates(base);
            }

            @Override
            public List<String> wrapperNames(String base) {
                return host.wrapperNames(base);
            }
        };
    }
}
