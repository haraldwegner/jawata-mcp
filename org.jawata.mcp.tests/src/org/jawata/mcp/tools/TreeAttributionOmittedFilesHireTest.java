package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
import org.jawata.mcp.execution.TreeAttribution;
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
 * The answer of a hire whose brain leaves a large file in the hire's folder carries what is known about that file beside its name (row
 * 28hb-224, part 2, piece B1). It sits in this package because the hire's synchronous entry is package-private.
 */
class TreeAttributionOmittedFilesHireTest {

    private static final ObjectMapper JSON = new ObjectMapper();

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

    private static final String BRIEF = "Describe every member of org.jawata.mcp.execution.";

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
        dir = Files.createTempDirectory("jawata-omitted-hire-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        host = HostProcesses.system();
    }

    @AfterEach
    void tearDown() throws Exception {
        long until = System.nanoTime() + 8_000_000_000L;
        while (System.nanoTime() < until && HireRegistry.shared().nameOf("cataloguer", BRIEF).isPresent()) {
            Thread.sleep(20);
        }
        if (HireRegistry.shared().nameOf("cataloguer", BRIEF).isPresent()) {
            HireRegistry.shared().stopNaming("cataloguer", BRIEF);
        }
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
    @DisplayName("OF-6: the answer of a hire whose brain leaves a 25_000-character file in the hire's folder carries the omitted-files key beside changesOmitted, with one row for that file")
    @SuppressWarnings("unchecked")
    void of6TheAnswerOfAHireCarriesTheFactsOfAnOmittedFile() throws Exception {
        Path repo = Files.createDirectory(dir.resolve("repo"));
        host.run(HostCommand.of(List.of("git", "init", "-q")).in(repo));
        Files.writeString(repo.resolve("note.md"), "alpha\n");
        host.run(HostCommand.of(List.of("git", "add", "-A")).in(repo));
        host.run(HostCommand.of(List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe", "commit", "-qm", "base")).in(repo));

        ToolResponse response = hireIn(repo, aBrainThatLeavesALargeFileIn(repo));

        Map<String, Object> data = (Map<String, Object>) response.getData();
        assertTrue(data != null && data.get("changesOmitted") != null, "the answer carries no changesOmitted: " + data);
        assertEquals(List.of("big.txt"), data.get("changesOmitted"), String.valueOf(data));
        Object rows = data.get(TreeAttribution.OmittedFile.ANSWER_KEY);
        assertTrue(rows instanceof List<?> list && list.size() == 1, "the answer carries no single omitted-files row: " + rows);
        Map<String, Object> row = ((List<Map<String, Object>>) rows).get(0);
        assertEquals("big.txt", row.get("path"), String.valueOf(row));
        assertEquals(Boolean.TRUE, row.get("createdByRun"), String.valueOf(row));
        assertEquals(Boolean.TRUE, row.get("cleanBefore"), String.valueOf(row));
        assertTrue(row.get("blobAfter") instanceof String blob && blob.length() == 40, "no blob id: " + row);
    }

    // ---- running a hire --------------------------------------------------------------------

    private ToolResponse hireIn(Path folder, HostCommand brain) throws Exception {
        HireTool hire = new SynchronousHire(new StandsIn(host, brain), artifacts, plans, () -> events, this::registryWithRealFiles,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"));
        ObjectNode step = JSON.createObjectNode();
        step.put("tool", "files");
        step.set("arguments", JSON.createObjectNode().put("action", "search").put("folder", folder.toString()).put("glob", "note.md").put("pattern", "alpha"));
        Path seat = Files.createTempFile(dir, "seat-", ".md");
        Files.writeString(seat, CATALOGUER_SEAT);
        JsonNode arguments = JSON.createObjectNode()
            .put("hirer", "chief-engineer")
            .put("seat", "cataloguer")
            .put("seatFile", seat.toString())
            .put("brief", BRIEF)
            .put("task", "describing the execution package")
            .put("workingDirectory", folder.toString())
            .set("steps", JSON.createArrayNode().add(step));
        return hire.execute(arguments);
    }

    private ToolRegistry registryWithRealFiles() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new FilesTool());
        return registry;
    }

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

    /** A hire whose execute runs the hire on the calling thread and answers when it has finished. */
    private static final class SynchronousHire extends HireTool {

        SynchronousHire(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans,
                Supplier<LearnerEventStore> journal, Supplier<ToolRegistry> registry, Supplier<SelfEndpoint> self) {
            super(host, artifacts, plans, journal, registry, self, () -> null, () -> held(), null, () -> null);
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            return runAndKeep(arguments, new HireCall(arguments, CallerIdentity.serving()));
        }
    }

    /** Starts a stand-in instead of the real brain CLI. */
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

    /** A brain that writes a 25_000-character file named big.txt into the given folder, answers once and ends. */
    private HostCommand aBrainThatLeavesALargeFileIn(Path folder) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\n"
            + "head -c 25000 /dev/zero | tr '\\0' x > '" + folder.resolve("big.txt") + "'\n"
            + "echo '{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"I wrote one file.\"},{\"type\":\"tool_use\"}]}}'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.07}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }
}
