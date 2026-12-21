package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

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
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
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
 * 28i R1.1 R-A3(c), finding F3 of C1.1-3: the audit a spec-auditor hire leaves is written into the project record when the hire ends, and the
 * record may refuse it (a file a newer jawata wrote, an unknown chat). The hire's answer then carries {@code auditRecorded {ok, refused}} so a
 * refused write is no longer silent; a hire that attempts no write carries no such entry. Fixtures as in {@link HireToolAuditRecordTest}.
 */
class HireToolAuditRecordedTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String BRIEF = "Audit the spec of sprint 28k against its raw document.";

    private static final String CHOICES = "spec-auditor=claude-code/claude-sonnet-5;cataloguer=claude-code/claude-sonnet-5";
    private static final String REGISTRY = "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"}}";

    private static final String SIGN_OFF = "Every raw item is disposed.\nVERDICT: SIGN-OFF";

    /** The text of a record file a newer jawata wrote: the record that reads it holds nothing and refuses every change. */
    private static final String NEWER = "{\"format\":3,\"sprints\":[{\"name\":\"28z\",\"somethingNewer\":true}]}";

    private Path dir;
    private Path plansFolder;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;

    /** What one hire came to: the tool's answer and how many brains the stand-in host was asked to start. */
    private record Hired1(ToolResponse answer, int brainsStarted) {
    }

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-hire-audit-recorded-");
        plansFolder = Files.createDirectory(dir.resolve("plans"));
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (String seat : List.of("spec-auditor", "cataloguer")) {
            waitUntilTheHireHasLeft(seat);
            if (HireRegistry.shared().nameOf(seat, BRIEF).isPresent()) {
                HireRegistry.shared().stopNaming(seat, BRIEF);
            }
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

    private void waitUntilTheHireHasLeft(String seat) throws InterruptedException {
        long until = System.nanoTime() + 8_000_000_000L;
        while (System.nanoTime() < until && HireRegistry.shared().nameOf(seat, BRIEF).isPresent()) {
            Thread.sleep(20);
        }
    }

    /** A record holding sprint 28k with real brainstorm, spec and plan files. */
    private ProjectRecord sprintRecord() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28k", plansFolder, null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k");
        return record;
    }

    /** A record whose file a newer jawata wrote: it holds no sprint and its {@code cannotBeWritten} gives the file's sentence. */
    private ProjectRecord unwritableRecord() throws IOException {
        Path file = dir.resolve("project-control.json");
        Files.writeString(file, NEWER);
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        assertTrue(record.cannotBeWritten().isPresent(), "CONTROL: the record of the newer file can be written");
        return record;
    }

    private static ObjectNode auditOf(String sprint, String gate) {
        return JSON.createObjectNode().put("sprint", sprint).put("gate", gate);
    }

    private Path seatFileOf(String seat) throws IOException {
        Path seats = Files.createDirectories(dir.resolve("seats"));
        Path file = seats.resolve(seat + ".md");
        Files.writeString(file, "---\nname: " + seat + "\nbrain: claude-code\nmodel: claude-sonnet-5\nkind: code\neffort: medium\n"
            + "tools: [inspect, search_symbols, analyze, experience]\ngates: []\nttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\nYou are the "
            + seat + " seat.\n");
        return file;
    }

    private ObjectNode hireOfSeat(String seat, JsonNode audit) throws IOException {
        Path note = Files.createDirectories(dir.resolve("search")).resolve("note.md");
        Files.writeString(note, "alpha\n");
        ObjectNode gate = JSON.createObjectNode().put("tool", "files");
        gate.set("arguments", JSON.createObjectNode().put("action", "search").put("folder", note.getParent().toString()).put("glob", "note.md").put("pattern", "alpha"));
        ObjectNode arguments = JSON.createObjectNode()
            .put("hirer", "spec-auditor".equals(seat) ? "main" : "chief-engineer")
            .put("seat", seat)
            .put("seatFile", seatFileOf(seat).toString())
            .put("brief", BRIEF)
            .put("task", "auditing the spec of 28k")
            .put("workingDirectory", dir.toString());
        arguments.set("steps", JSON.createArrayNode().add(gate));
        if (audit != null) {
            arguments.set("audit", audit);
        }
        return arguments;
    }

    private HireTool toolOf(List<HostCommand> started, String answer, Function<String, ProjectRecord> records) {
        HostProcesses processes = new StandsIn(started, answer);
        ToolRegistry gates = new ToolRegistry();
        gates.register(new FilesTool());
        EngineSettings held = name -> SettingKeys.SEATS_BRAINS.name().equals(name) ? Optional.of(CHOICES)
            : HireTool.BRAINS_SETTING.equals(name) ? Optional.of(REGISTRY) : Optional.empty();
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token");
        return new HireTool(processes, artifacts, plans, () -> events, () -> gates, () -> endpoint, () -> null, () -> held, null, () -> null, records);
    }

    /** One hire of the seat, given the audit (none when null), by a call that no session made, with the brain saying SIGN_OFF. */
    private Hired1 hired(String seat, JsonNode audit, Function<String, ProjectRecord> records) throws Exception {
        List<HostCommand> started = new ArrayList<>();
        HireTool tool = toolOf(started, SIGN_OFF, records);
        JsonNode arguments = hireOfSeat(seat, audit);
        ToolResponse response = tool.runAndKeep(arguments, new HireTool.HireCall(arguments, Optional.empty()));
        waitUntilTheHireHasLeft(seat);
        return new Hired1(response, started.size());
    }

    private static String saidBy(Hired1 hired) {
        return hired.answer().isSuccess() ? "(success)" : hired.answer().getError().getCode() + ": " + hired.answer().getError().getMessage();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Hired1 hired) {
        assertTrue(hired.answer().isSuccess(), "the hire was refused: " + saidBy(hired));
        return (Map<String, Object>) hired.answer().getData();
    }

    /** The auditRecorded entry of the answer, which must be a map with exactly the keys ok and refused. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> recordedIn(Map<String, Object> data) {
        Object recorded = data.get("auditRecorded");
        assertNotNull(recorded, "the answer carries no auditRecorded: " + data.keySet());
        assertTrue(recorded instanceof Map, "auditRecorded is not a map: " + recorded);
        Map<String, Object> asMap = (Map<String, Object>) recorded;
        assertEquals(Set.of("ok", "refused"), asMap.keySet());
        return asMap;
    }

    @Test
    @DisplayName("R-A3c (a): a spec-auditor hire with a valid audit on a record that cannot be written says auditRecorded ok false with the file's own sentence as refused, and the verdict stays in the answer")
    void aRecordThatCannotBeWrittenSaysRefused() throws Exception {
        ProjectRecord writable = sprintRecord();
        ProjectRecord unwritable = unwritableRecord();
        String sentence = unwritable.cannotBeWritten().orElseThrow();
        // the order is composed when the hire starts, on a record that knows the sprint; the record of the chat is then the one a newer jawata wrote
        AtomicInteger asked = new AtomicInteger();
        Function<String, ProjectRecord> records = chat -> asked.getAndIncrement() == 0 ? writable : unwritable;

        Hired1 hired = hired("spec-auditor", auditOf("28k", "RAW_SPEC"), records);

        Map<String, Object> data = dataOf(hired);
        Map<String, Object> recorded = recordedIn(data);
        assertAll(saidBy(hired),
            () -> assertEquals(Boolean.FALSE, recorded.get("ok")),
            () -> assertEquals(sentence, recorded.get("refused")),
            () -> assertTrue(sentence.contains("newer jawata"), "CONTROL: the sentence is " + sentence),
            () -> assertEquals("SIGN-OFF", data.get("verdict")),
            () -> assertTrue(writable.sprint("28k").orElseThrow().audits().isEmpty(), "an audit was written to the record that held the sprint"));
    }

    @Test
    @DisplayName("R-A3c (b): a spec-auditor hire with a valid audit whose write succeeds says auditRecorded ok true and refused the empty string")
    void aWrittenAuditSaysOk() throws Exception {
        ProjectRecord held = sprintRecord();

        Hired1 hired = hired("spec-auditor", auditOf("28k", "RAW_SPEC"), chat -> held);

        Map<String, Object> recorded = recordedIn(dataOf(hired));
        assertAll(saidBy(hired),
            () -> assertEquals(1, held.sprint("28k").orElseThrow().audits().size(), "CONTROL: the audit was not written"),
            () -> assertEquals(Boolean.TRUE, recorded.get("ok")),
            () -> assertEquals("", recorded.get("refused")));
    }

    @Test
    @DisplayName("R-A3c (c): a spec-auditor hire with a valid audit in a chat that has no record says auditRecorded ok false and refused 'no project record is known for this chat'")
    void aChatWithNoRecordSaysRefused() throws Exception {
        ProjectRecord held = sprintRecord();
        // the order is composed on the first ask; the chat is then known to no record
        AtomicInteger asked = new AtomicInteger();
        Function<String, ProjectRecord> records = chat -> asked.getAndIncrement() == 0 ? held : null;

        Hired1 hired = hired("spec-auditor", auditOf("28k", "RAW_SPEC"), records);

        Map<String, Object> data = dataOf(hired);
        Map<String, Object> recorded = recordedIn(data);
        assertAll(saidBy(hired),
            () -> assertEquals(Boolean.FALSE, recorded.get("ok")),
            () -> assertEquals("no project record is known for this chat", recorded.get("refused")),
            () -> assertEquals("SIGN-OFF", data.get("verdict")));
    }

    @Test
    @DisplayName("R-A3c (d): a spec-auditor hire given no audit, and a hire of another seat given a valid audit, carry no auditRecorded key at all")
    void aHireThatWritesNothingCarriesNoEntry() throws Exception {
        ProjectRecord held = sprintRecord();

        Hired1 noAudit = hired("spec-auditor", null, chat -> held);
        Hired1 otherSeat = hired("cataloguer", auditOf("28k", "RAW_SPEC"), chat -> held);

        assertAll(
            () -> assertFalse(dataOf(noAudit).containsKey("auditRecorded"), "a hire with no audit carries auditRecorded: " + dataOf(noAudit).get("auditRecorded")),
            () -> assertFalse(dataOf(otherSeat).containsKey("auditRecorded"), "a hire of another seat carries auditRecorded: " + dataOf(otherSeat).get("auditRecorded")));
    }

    /** Starts nothing but a harmless stand-in for the brain, which says the given text, and counts what it was asked to start. */
    private final class StandsIn implements HostProcesses {

        private final List<HostCommand> started;
        private final String answer;

        StandsIn(List<HostCommand> started, String answer) {
            this.started = started;
            this.answer = answer;
        }

        @Override
        public Process start(HostCommand command) throws IOException {
            started.add(command);
            Path file = Files.createTempFile(dir, "brain-", ".sh");
            String event = JSON.writeValueAsString(Map.of("type", "assistant", "message",
                Map.of("role", "assistant", "content", List.of(Map.of("type", "text", "text", answer)))));
            Files.writeString(file, "#!/bin/sh\ncat <<'JAWATA_EVENT'\n" + event + "\nJAWATA_EVENT\n"
                + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'\n");
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
            return HostProcesses.system().start(HostCommand.of(file.toString()));
        }

        @Override
        public HostProcessOutcome run(HostCommand command) throws InterruptedException {
            return HostProcesses.system().run(command);
        }

        @Override
        public List<String> executableCandidates(String base) {
            return HostProcesses.system().executableCandidates(base);
        }

        @Override
        public List<String> wrapperNames(String base) {
            return HostProcesses.system().wrapperNames(base);
        }
    }
}
