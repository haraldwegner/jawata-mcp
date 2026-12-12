package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.ProgramRoleTable;
import org.jawata.mcp.execution.ProgramRoleTable.Cell;
import org.jawata.mcp.execution.ProgramRoleTable.Role;
import org.jawata.mcp.execution.ProgramRoleTable.State;
import org.jawata.mcp.execution.SeatHire;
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

/**
 * 28h-bugfixes Stage 2d, step 3, exit clause: a RUN cell of the table program x role is hired for real on the two programs installed on this
 * machine, Claude Code and Cursor, in a throwaway folder, with the prompt that asks for one word and no tool. Skipped, with its reason, where
 * the program is not installed or not logged in. The other three programs' RUN cells wait for Phase 4 and are never started from a test
 * (row C27-114). It sits in this package because the hire's synchronous entry is package-private.
 */
class ProgramRoleTableLiveTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String PROMPT = "Reply with the single word OK and call no tool";

    private static final ProgramRoleTable TABLE = ProgramRoleTable.build();

    private static final String REGISTRY = "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"haiku\"},\"cursor\":{\"vendor\":\"cursor\",\"model\":\"auto\"}}";

    private Path folder;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;

    @BeforeEach
    void makeTheThrowawayFolder() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the fixture is a POSIX shell; the Windows path has no equivalent one-liner");
        folder = Files.createTempDirectory("jawata-live-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(folder.resolve("artifacts"));
        plans = new PlanLedger();
    }

    @AfterEach
    void removeTheThrowawayFolder() throws Exception {
        if (store != null) {
            store.close();
        }
        if (folder != null) {
            try (var walk = Files.walk(folder)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // best effort; the folder is named jawata-live-* so the suite's own clean-up finds it
                    }
                });
            }
        }
    }

    @Test
    @DisplayName("claude-code: the RUN cell of the seat that must not write is hired for real and answers OK, with the cell's own report of what holds its writes")
    void claudeCodeRunsItsRunCellForReal() throws Exception {
        aRunCellRunsForReal(SeatHire.Brain.CLAUDE_CODE, List.of("claude", "auth", "status"), "\"loggedIn\": true", "haiku");
    }

    @Test
    @DisplayName("cursor: the RUN cell of the writer is hired for real and answers OK, with the cell's own report of what holds its writes")
    void cursorRunsItsRunCellForReal() throws Exception {
        aRunCellRunsForReal(SeatHire.Brain.CURSOR, List.of("cursor-agent", "status"), "Logged in", null);
    }

    @SuppressWarnings("unchecked")
    private void aRunCellRunsForReal(SeatHire.Brain program, List<String> loginCheck, String loggedInWord, String model) throws Exception {
        String installed = program.program().command();
        Process check;
        try {
            // the engine's own lookup of the program, which also knows the user's local bin folders that a forked test JVM's PATH lacks
            List<String> candidates = HostProcesses.system().executableCandidates(loginCheck.get(0));
            List<String> asked = new java.util.ArrayList<>(loginCheck);
            asked.set(0, candidates.stream().filter(path -> Files.isExecutable(Path.of(path))).findFirst().orElse(loginCheck.get(0)));
            check = new ProcessBuilder(asked).redirectErrorStream(true).start();
        } catch (java.io.IOException notInstalled) {
            assumeTrue(false, installed + " is not installed here: " + notInstalled.getMessage() + " (user.home " + System.getProperty("user.home")
                + ", PATH " + System.getenv("PATH") + ")");
            return;
        }
        String said = new String(check.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        check.waitFor(60, TimeUnit.SECONDS);
        assumeTrue(said.contains(loggedInWord), installed + " is not logged in here: " + said.strip());
        Role role = null;
        for (Role each : TABLE.roles()) {
            if (TABLE.cell(program, each).state() == State.RUN) {
                role = each;
            }
        }
        assertTrue(role != null, program.label() + " has no RUN cell");
        Cell cell = TABLE.cell(program, role);
        ToolResponse response = liveHire(program, role, model);
        Map<String, Object> data = response.isSuccess() ? (Map<String, Object>) response.getData() : Map.of();
        assertAll(
            () -> assertTrue(response.isSuccess(), program.label() + " / " + cell.state() + ": " + response.getError()),
            () -> assertTrue(String.valueOf(data.get("answer")).contains("OK"), "the answer: " + data.get("answer")),
            () -> assertFalse(data.containsKey("seatWriteWarning"), "a RUN cell was warned about: " + data),
            () -> assertEquals(cell.sentence(), "the hire runs: " + data.get("writeContainment")));
    }

    private ToolResponse liveHire(SeatHire.Brain program, Role role, String model) throws Exception {
        // the real program, started by the engine's own host with the PATH of the shell that runs this class (build/run-class.sh)
        String used = model == null ? "auto" : model;
        Path seat = Files.createTempFile(folder, "seat-", ".md");
        Files.writeString(seat, "---\nname: " + role.word() + "\nbrain: " + program.label() + "\nmodel: " + used + "\nkind: code\neffort: medium\n"
            + "tools: [" + String.join(", ", role.tools()) + "]\ngates: []\nttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\n"
            + "You are the " + role.word() + " seat.\n");
        HireTool hire = new LiveHire(HostProcesses.system(), artifacts, plans, () -> events, ProgramRoleTableLiveTest::gateRegistry,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), role.word() + "=" + program.label() + "/" + used);
        JsonNode arguments = JSON.createObjectNode()
            .put("hirer", "chief-engineer")
            .put("seat", role.word())
            .put("seatFile", seat.toString())
            .put("brief", PROMPT)
            .put("task", "answering one word")
            .put("workingDirectory", folder.toString())
            .set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "compile_workspace").set("arguments", JSON.createObjectNode())));
        ToolResponse response = hire.execute(arguments);
        long until = System.nanoTime() + 8_000_000_000L;
        while (System.nanoTime() < until && HireRegistry.shared().nameOf(role.word(), PROMPT).isPresent()) {
            Thread.sleep(20);
        }
        return response;
    }

    /** The synchronous hire of ProgramRoleTableHireTest, on this class's registry. */
    private static final class LiveHire extends HireTool {

        LiveHire(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans, java.util.function.Supplier<LearnerEventStore> journal,
                java.util.function.Supplier<ToolRegistry> registry, java.util.function.Supplier<SelfEndpoint> self, String choice) {
            super(host, artifacts, plans, journal, registry, self, () -> null, () -> settingsHolding(choice), null, () -> null);
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            return runAndKeep(arguments, new HireCall(arguments, CallerIdentity.serving()));
        }
    }

    private static EngineSettings settingsHolding(String choice) {
        return key -> {
            if (SettingKeys.SEATS_BRAINS.name().equals(key)) {
                return Optional.of(choice);
            }
            if (HireTool.BRAINS_SETTING.equals(key)) {
                return Optional.of(REGISTRY);
            }
            return Optional.empty();
        };
    }

    /** The gate the hire's step calls: a fixture answering no errors, so the hire has the step a plan needs; the brain is the real program. */
    private static ToolRegistry gateRegistry() {
        ToolRegistry gates = new ToolRegistry();
        gates.register(new CleanGate());
        return gates;
    }

    /** The one gate the hire's step calls, answering no errors. */
    private static final class CleanGate implements Tool {

        @Override
        public String getName() {
            return "compile_workspace";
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
    }
}
