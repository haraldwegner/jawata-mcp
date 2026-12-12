package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.ProgramRoleTable;
import org.jawata.mcp.execution.ProgramRoleTable.Cell;
import org.jawata.mcp.execution.ProgramRoleTable.Role;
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
 * 28h-bugfixes Stage 2d, step 3, exit clause: for each of the five programs, a hire through the real refusal path in each role answers
 * as the table program x role says: a REFUSED cell is refused with exactly its sentence and no brain is started, a WARNED cell runs and
 * the answer's warnings and {@code seatWriteWarning} carry exactly its sentence, a RUN cell runs and the answer carries no seat warning and
 * the brain's own report of what holds its writes. It sits in this package because the hire's synchronous entry is package-private.
 */
class ProgramRoleTableHireTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String BRIEF = "Describe every member of org.jawata.mcp.execution.";

    private static final ProgramRoleTable TABLE = ProgramRoleTable.build();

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
        dir = Files.createTempDirectory("jawata-hire-tool-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        host = HostProcesses.system();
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
    @DisplayName("claude-code: no cell is refused or warned, so each role runs, with the brain's own report of what holds its writes and no seat warning")
    void claudeCodeAnswersAsItsCellsSay() throws Exception {
        everyRoleAnswersAsItsCellSays(SeatHire.Brain.CLAUDE_CODE);
    }

    @Test
    @DisplayName("codex: the writer and the reader are refused with the table's sentence and no brain starts; the seat that must not write runs")
    void codexAnswersAsItsCellsSay() throws Exception {
        everyRoleAnswersAsItsCellSays(SeatHire.Brain.CODEX);
    }

    @Test
    @DisplayName("cursor: the reader is refused, the seat that must not write is warned with the table's sentence and still runs, the writer runs")
    void cursorAnswersAsItsCellsSay() throws Exception {
        everyRoleAnswersAsItsCellSays(SeatHire.Brain.CURSOR);
    }

    @Test
    @DisplayName("copilot: the writer and the reader are refused with the table's sentence and no brain starts; the seat that must not write runs")
    void copilotAnswersAsItsCellsSay() throws Exception {
        everyRoleAnswersAsItsCellSays(SeatHire.Brain.COPILOT);
    }

    @Test
    @DisplayName("antigravity: the writer and the reader are refused with the table's sentence, the seat that must not write is warned with it and still runs")
    void antigravityAnswersAsItsCellsSay() throws Exception {
        everyRoleAnswersAsItsCellSays(SeatHire.Brain.ANTIGRAVITY);
    }

    /** What one hire answered, and how many times a brain was started for it. */
    private record Hired(ToolResponse response, int starts) {
    }

    @SuppressWarnings("unchecked")
    private void everyRoleAnswersAsItsCellSays(SeatHire.Brain program) throws Exception {
        for (Role role : TABLE.roles()) {
            Cell cell = TABLE.cell(program, role);
            Hired hired = hireInRole(program, role);
            String where = program.label() + " / " + role.word() + " (" + cell.state() + "): ";
            switch (cell.state()) {
                case REFUSED -> assertAll(
                    () -> assertFalse(hired.response().isSuccess(), where + "the hire was not refused"),
                    // the hire tool's own lead-in, then the cell's sentence word for word
                    () -> assertEquals("the seat file does not describe a hireable seat: " + cell.sentence(), hired.response().getError().getMessage(),
                        where + "the refusal"),
                    () -> assertEquals(0, hired.starts(), where + "a brain was started for a refused hire"));
                case WARNED -> {
                    Map<String, Object> data = (Map<String, Object>) hired.response().getData();
                    assertAll(
                        () -> assertTrue(hired.response().isSuccess(), where + hired.response().getError()),
                        () -> assertEquals(1, hired.starts(), where + "the hire did not run"),
                        () -> assertEquals(cell.sentence(), ((Map<?, ?>) data.get("seatWriteWarning")).get("text"), where + "seatWriteWarning"),
                        () -> assertEquals(cell.sentence(), ((List<?>) data.get("warnings")).get(((List<?>) data.get("warnings")).size() - 1),
                            where + "the warnings: " + data.get("warnings")));
                }
                case RUN -> {
                    Map<String, Object> data = (Map<String, Object>) hired.response().getData();
                    assertAll(
                        () -> assertTrue(hired.response().isSuccess(), where + hired.response().getError()),
                        () -> assertEquals(1, hired.starts(), where + "the hire did not run"),
                        () -> assertFalse(data.containsKey("seatWriteWarning"), where + "a RUN cell was warned about: " + data),
                        () -> assertEquals(cell.sentence(), "the hire runs: " + data.get("writeContainment"), where + "what holds the writes"));
                }
            }
        }
    }

    private Hired hireInRole(SeatHire.Brain program, Role role) throws Exception {
        Path seat = Files.createTempFile(dir, "seat-", ".md");
        Files.writeString(seat, "---\nname: " + role.word() + "\nbrain: " + program.label() + "\nmodel: claude-sonnet-5\nkind: code\neffort: medium\n"
            + "tools: [" + String.join(", ", role.tools()) + "]\ngates: []\nttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\n"
            + "You are the " + role.word() + " seat.\n");
        Path script = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(script, "#!/bin/sh\n"
            + "echo '{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"I catalogued the execution package.\"},{\"type\":\"tool_use\"}]}}'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.07}'\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        StandsIn processes = new StandsIn(host, HostCommand.of(script.toString()));
        ToolRegistry gates = new ToolRegistry();
        gates.register(new CleanGate());
        HireTool hire = new SynchronousHire(processes, artifacts, plans, () -> events, () -> gates,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), role.word() + "=" + program.label() + "/claude-sonnet-5");
        JsonNode arguments = JSON.createObjectNode()
            .put("hirer", "chief-engineer")
            .put("seat", role.word())
            .put("seatFile", seat.toString())
            .put("brief", BRIEF)
            .put("task", "describing the execution package")
            .put("workingDirectory", dir.toString())
            .set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "compile_workspace").set("arguments", JSON.createObjectNode())));
        ToolResponse response = hire.execute(arguments);
        long until = System.nanoTime() + 8_000_000_000L;
        while (System.nanoTime() < until && HireRegistry.shared().nameOf(role.word(), BRIEF).isPresent()) {
            Thread.sleep(20);
        }
        return new Hired(response, processes.starts.get());
    }

    /** A hire whose execute runs the hire on the calling thread and answers when it has finished, on the stored brain the test names. */
    private static final class SynchronousHire extends HireTool {

        SynchronousHire(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans, java.util.function.Supplier<LearnerEventStore> journal,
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
                return Optional.of(FIXTURE_REGISTRY);
            }
            return Optional.empty();
        };
    }

    /** Starts a stand-in instead of the real brain CLI, and counts the starts. */
    private static final class StandsIn implements HostProcesses {

        private final HostProcesses real;
        private final HostCommand standIn;
        private final AtomicInteger starts = new AtomicInteger();

        StandsIn(HostProcesses real, HostCommand standIn) {
            this.real = real;
            this.standIn = standIn;
        }

        @Override
        public Process start(HostCommand command) throws java.io.IOException {
            starts.incrementAndGet();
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
