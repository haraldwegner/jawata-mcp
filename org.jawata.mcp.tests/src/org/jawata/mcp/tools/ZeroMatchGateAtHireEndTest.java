package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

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
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * A zero-match search gate, run at the end of a hire through {@link HireTool#execute}, against the
 * real {@link FilesTool}. The expected count is given in two shapes: as the step's own field beside
 * its arguments, and inside the step's arguments object. Each shape is run over a search that finds
 * nothing and over one that finds a line, and the verdict of the files gate row is read.
 */
class ZeroMatchGateAtHireEndTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The cataloguer seat's frontmatter, as HireToolTest files its cataloguer fixture. */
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

    /** The brain choices the fixture hires under: every seat is claude-code on sonnet. */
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
        // The brain fixture is a POSIX shell script, as in HireToolTest.
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-zero-match-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        host = HostProcesses.system();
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
                        // best effort; the temp dir is the OS's problem after this
                    }
                });
            }
        }
    }

    /** Waits for the plain cataloguer hire of this class to leave the registry before the store closes. */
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

    // ---- the tests -------------------------------------------------------------------------

    @Test
    @DisplayName("ZM-1: an expect matches 0 field beside a search that finds nothing gives the files row the verdict passed")
    void zm1FieldShapeFindingNothingIsPassed() throws Exception {
        Path folder = folderWithOneNote();

        ToolResponse response = hireWith(fieldShape(folder, "zzz"));

        Map<String, Object> row = filesGateRow(response);
        assertEquals("passed", row.get("verdict"), String.valueOf(row));
    }

    @Test
    @DisplayName("ZM-2: an expect matches 0 field beside a search that finds one line gives the files row the verdict found 1, expected 0")
    void zm2FieldShapeFindingOneIsFoundOneExpectedZero() throws Exception {
        Path folder = folderWithOneNote();

        ToolResponse response = hireWith(fieldShape(folder, "alpha"));

        Map<String, Object> row = filesGateRow(response);
        assertEquals("found 1, expected 0", row.get("verdict"), String.valueOf(row));
    }

    @Test
    @DisplayName("ZM-3: an expect matches 0 inside the arguments of a search that finds nothing gives the files row the verdict passed")
    void zm3InsideShapeFindingNothingIsPassed() throws Exception {
        Path folder = folderWithOneNote();

        ToolResponse response = hireWith(insideShape(folder, "zzz"));

        Map<String, Object> row = filesGateRow(response);
        assertEquals("passed", row.get("verdict"), String.valueOf(row));
    }

    @Test
    @DisplayName("ZM-4: an expect matches 0 inside the arguments of a search that finds one line gives the files row the verdict found 1, expected 0")
    void zm4InsideShapeFindingOneIsFoundOneExpectedZero() throws Exception {
        Path folder = folderWithOneNote();

        ToolResponse response = hireWith(insideShape(folder, "alpha"));

        Map<String, Object> row = filesGateRow(response);
        assertEquals("found 1, expected 0", row.get("verdict"), String.valueOf(row));
    }

    // ---- the steps -------------------------------------------------------------------------

    /** One files step whose expect is the step's own field, beside its arguments. */
    private JsonNode fieldShape(Path folder, String pattern) {
        ObjectNode step = JSON.createObjectNode();
        step.put("tool", "files");
        step.set("arguments", searchArguments(folder, pattern));
        step.set("expect", JSON.createObjectNode().put("matches", 0));
        return JSON.createArrayNode().add(step);
    }

    /** One files step whose expect sits inside its arguments object, with no field beside it. */
    private JsonNode insideShape(Path folder, String pattern) {
        ObjectNode arguments = searchArguments(folder, pattern);
        arguments.set("expect", JSON.createObjectNode().put("matches", 0));
        ObjectNode step = JSON.createObjectNode();
        step.put("tool", "files");
        step.set("arguments", arguments);
        return JSON.createArrayNode().add(step);
    }

    private ObjectNode searchArguments(Path folder, String pattern) {
        return JSON.createObjectNode()
            .put("action", "search")
            .put("folder", folder.toString())
            .put("glob", "note.md")
            .put("pattern", pattern);
    }

    /** A temp folder holding one file, note.md, whose single line is alpha. */
    private Path folderWithOneNote() throws IOException {
        Path folder = Files.createTempDirectory(dir, "search-");
        Files.writeString(folder.resolve("note.md"), "alpha\n");
        return folder;
    }

    // ---- running a hire --------------------------------------------------------------------

    /** Hires the cataloguer seat through HireTool#execute with the given steps, and answers the hire. */
    private ToolResponse hireWith(JsonNode steps) throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, registryWithRealFiles());
        return hire.execute(hireArgs(seatFile(), steps));
    }

    /** The files gate row of the hire's answer; fails the test when the answer carries no such row. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> filesGateRow(ToolResponse response) {
        Map<String, Object> data = (Map<String, Object>) response.getData();
        if (data == null || data.get("gates") == null) {
            throw new AssertionError("the answer carries no gates: " + data);
        }
        List<Map<String, Object>> gates = (List<Map<String, Object>>) data.get("gates");
        return gates.stream()
            .filter(row -> "files".equals(row.get("tool")))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no files gate row: " + gates));
    }

    private static ToolRegistry registryWithRealFiles() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new FilesTool());
        return registry;
    }

    private Path seatFile() throws IOException {
        Path file = Files.createTempFile(dir, "seat-", ".md");
        Files.writeString(file, CATALOGUER_SEAT);
        return file;
    }

    private JsonNode hireArgs(Path seat, JsonNode steps) {
        return JSON.createObjectNode()
            .put("hirer", "chief-engineer")
            .put("seat", "cataloguer")
            .put("seatFile", seat.toString())
            .put("brief", PANEL_BRIEF)
            .put("task", "describing the execution package")
            .put("workingDirectory", dir.toString())
            .set("steps", steps);
    }

    private HireTool toolWith(HostProcesses processes, LearnerEventStore journal, ToolRegistry gates) {
        return new ZeroMatchHire(processes, artifacts, plans, () -> journal, () -> gates,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"));
    }

    /** The brain choices and the registry of brains the fixture hires under. */
    private static EngineSettings held() {
        return key -> {
            if (SettingKeys.SEATS_BRAINS.name().equals(key)) {
                return Optional.of(FIXTURE_CHOICES);
            }
            if (HireTool.BRAINS_SETTING.equals(key)) {
                return Optional.of(FIXTURE_REGISTRY);
            }
            return Optional.empty();
        };
    }

    /**
     * A hire whose execute runs the hire on the calling thread and answers when it has finished, so the
     * test reads the gate rows of the answer it asked for.
     */
    private static final class ZeroMatchHire extends HireTool {

        ZeroMatchHire(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans,
                Supplier<LearnerEventStore> journal, Supplier<ToolRegistry> registry, Supplier<SelfEndpoint> self) {
            super(host, artifacts, plans, journal, registry, self, () -> null, () -> held(), null, () -> null);
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            return runAndKeep(arguments, new HireCall(arguments, CallerIdentity.serving()));
        }
    }

    /** Starts a harmless stand-in instead of the real brain CLI. */
    private static final class StandsIn implements HostProcesses {

        private final HostProcesses real;
        private final HostCommand standIn;

        StandsIn(HostProcesses real, HostCommand standIn) {
            this.real = real;
            this.standIn = standIn;
        }

        @Override
        public Process start(HostCommand command) throws IOException {
            return real.start(standIn);
        }

        @Override
        public HostProcessOutcome run(HostCommand command) throws InterruptedException {
            return real.run(command);
        }

        @Override
        public List<String> executableCandidates(String base) {
            return real.executableCandidates(base);
        }

        @Override
        public List<String> wrapperNames(String base) {
            return real.wrapperNames(base);
        }
    }

    /** A brain that answers with one assistant turn and then the terminal cost, in claude's stream shape. */
    private HostCommand aBrainThatAnswers() throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, """
            #!/bin/sh
            echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"I catalogued the execution package."},{"type":"tool_use"},{"type":"tool_use"}]}}'
            echo '{"type":"result","result":"done","total_cost_usd":0.07}'
            """);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }
}
