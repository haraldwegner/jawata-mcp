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
import org.jawata.mcp.learn.Audit;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Hired;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.AuditOrder;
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
import com.fasterxml.jackson.databind.node.TextNode;

/**
 * 28i R1.1 stage 3, P7: when a hire of the spec-auditor ends and the hire call carried an {@code audit} argument, the hire tool writes the audit
 * into the project record of the hirer's chat through {@link ProjectRecord#auditHireEnded}; a hire of another seat, a hire with no {@code audit}
 * and a chat with no record write nothing and are not refused; a malformed {@code audit} is refused before any brain starts. Each hire goes
 * through {@link HireTool#runAndKeep} with a stand-in host that counts the brains it was asked to start and answers the text a case gives.
 */
class HireToolAuditRecordTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String BRIEF = "Audit the spec of sprint 28k against its raw document.";

    private static final String CHOICES = "spec-auditor=claude-code/claude-sonnet-5;cataloguer=claude-code/claude-sonnet-5";
    private static final String REGISTRY = "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"}}";

    private static final String SIGN_OFF = "Every raw item is disposed.\nVERDICT: SIGN-OFF";

    private Path dir;
    private Path plansFolder;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;

    /** What one hire came to: the tool's answer and how many brains the stand-in host was asked to start. */
    private record Hired1(ToolResponse answer, int brainsStarted) {
    }

    /** A project record holding sprint 28k with its documents on disk. */
    private record Held(ProjectRecord record, Sprint sprint) {
    }

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-hire-audit-record-");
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

    /** A record holding sprint 28k with real brainstorm, spec and plan files; built twice over the same folder it holds the same files. */
    private Held sprintRecord() throws IOException {
        return sprintRecordIn(plansFolder);
    }

    /** As {@link #sprintRecord()}, with the sprint's documents cut in the given folder, which must not hold sprint 28k yet. */
    private Held sprintRecordIn(Path folder) throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28k", folder, null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k");
        return new Held(record, sprint);
    }

    /** The record of {@link #sprintRecord()} for a lambda, which cannot throw the checked exception. */
    private ProjectRecord freshRecord() {
        try {
            return sprintRecord().record();
        } catch (IOException unwritable) {
            throw new java.io.UncheckedIOException(unwritable);
        }
    }

    private static ObjectNode auditOf(String sprint, String gate, String checkpoint) {
        ObjectNode audit = JSON.createObjectNode();
        if (sprint != null) {
            audit.put("sprint", sprint);
        }
        if (gate != null) {
            audit.put("gate", gate);
        }
        if (checkpoint != null) {
            audit.put("checkpoint", checkpoint);
        }
        return audit;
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

    /** One hire of the seat, given the audit (none when null), by a call that no session made, with the brain saying {@code answer}. */
    private Hired1 hired(String seat, String answer, JsonNode audit, Function<String, ProjectRecord> records) throws Exception {
        List<HostCommand> started = new ArrayList<>();
        HireTool tool = toolOf(started, answer, records);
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

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("T8: the published input schema names audit, an object with the string properties checkpoint, gate, phase and sprint, and audit is not required")
    void theSchemaNamesAudit() {
        Map<String, Object> schema = toolOf(new ArrayList<>(), "", chat -> null).getInputSchema();
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        Map<String, Object> audit = (Map<String, Object>) properties.get("audit");

        assertNotNull(audit, "the schema does not name audit: " + properties.keySet());
        Map<String, Object> inner = (Map<String, Object>) audit.get("properties");
        assertAll(
            () -> assertEquals("object", audit.get("type")),
            () -> assertNotNull(inner, "audit names no properties"),
            () -> assertEquals(java.util.Set.of("checkpoint", "gate", "phase", "sprint"), inner == null ? java.util.Set.of() : inner.keySet()),
            () -> assertEquals("string", inner == null ? null : ((Map<String, Object>) inner.get("checkpoint")).get("type")),
            () -> assertEquals("string", inner == null ? null : ((Map<String, Object>) inner.get("phase")).get("type")),
            () -> assertEquals("string", inner == null ? null : ((Map<String, Object>) inner.get("gate")).get("type")),
            () -> assertEquals("string", inner == null ? null : ((Map<String, Object>) inner.get("sprint")).get("type")),
            () -> assertFalse(((List<String>) schema.get("required")).contains("audit"), "audit is required"));
    }

    /** The hire was refused as an invalid parameter audit, in a sentence that names what is wrong ({@code wrong}), and not by the refusal of an unread argument. */
    private void assertRefusedForAudit(Hired1 hired, String wrong) {
        String said = saidBy(hired);
        assertAll(said,
            () -> assertFalse(hired.answer().isSuccess(), "the hire was not refused"),
            () -> assertEquals("INVALID_PARAMETER", hired.answer().isSuccess() ? "" : hired.answer().getError().getCode()),
            () -> assertTrue(said.contains("audit"), said),
            () -> assertTrue(said.contains(wrong), "the refusal does not name " + wrong + ": " + said),
            () -> assertFalse(said.contains("does not read"), "the refusal is the one of an argument the tool does not read: " + said),
            () -> assertEquals(0, hired.brainsStarted(), "a brain was started for a refused hire"));
    }

    @Test
    @DisplayName("T6a: an audit whose gate is not one of the gates is refused as an invalid parameter naming audit, and no brain starts")
    void anUnknownGateIsRefused() throws Exception {
        assertRefusedForAudit(hired("spec-auditor", SIGN_OFF, auditOf("28k", "NOPE", null), chat -> freshRecord()), "gate");
    }

    @Test
    @DisplayName("T6b: an audit with a blank sprint is refused the same way")
    void aBlankSprintIsRefused() throws Exception {
        assertRefusedForAudit(hired("spec-auditor", SIGN_OFF, auditOf("  ", "RAW_SPEC", null), chat -> freshRecord()), "sprint");
    }

    @Test
    @DisplayName("T6c: an audit that is a string and no object is refused the same way")
    void anAuditThatIsAStringIsRefused() throws Exception {
        assertRefusedForAudit(hired("spec-auditor", SIGN_OFF, TextNode.valueOf("RAW_SPEC"), chat -> freshRecord()), "object");
    }

    @Test
    @DisplayName("T6d: an audit with gate CHECKPOINT and a blank checkpoint is refused the same way")
    void aCheckpointGateWithABlankCheckpointIsRefused() throws Exception {
        assertRefusedForAudit(hired("spec-auditor", SIGN_OFF, auditOf("28k", "CHECKPOINT", " "), chat -> freshRecord()), "checkpoint");
    }

    @Test
    @DisplayName("T6f: an audit that names a phase with a gate other than SPEC_PLAN is refused the same way")
    void aPhaseWithAnotherGateIsRefused() throws Exception {
        assertRefusedForAudit(hired("spec-auditor", SIGN_OFF, auditOf("28k", "RAW_SPEC", null).put("phase", "2e"), chat -> freshRecord()), "phase");
    }

    @Test
    @DisplayName("T6g: a spec-auditor hire for the plan of a phase the sprint does not have is refused with the record's sentence, and no brain starts")
    void aPhaseTheSprintDoesNotHaveRefusesTheHire() throws Exception {
        Held held = sprintRecord();
        cutCheckpoints(held);

        Hired1 hired = hired("spec-auditor", SIGN_OFF, auditOf("28k", "SPEC_PLAN", null).put("phase", "9z"), chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertFalse(hired.answer().isSuccess(), "the hire was not refused"),
            () -> assertTrue(saidBy(hired).contains("sprint 28k has no phase 9z"), saidBy(hired)),
            () -> assertEquals(0, hired.brainsStarted(), "a brain was started for a refused hire"),
            () -> assertTrue(held.sprint().audits().stream().noneMatch(audit -> audit.gate() == Gate.SPEC_PLAN), "an audit was written"));
    }

    @Test
    @DisplayName("T3p: gate SPEC_PLAN with phase 2e leaves round 1 of that phase's plan, stamped with the phase's own plan document, a second such hire round 2, and a hire for the sprint's plan its own round 1")
    void eachPhasesPlanCountsItsOwnRounds() throws Exception {
        Held held = sprintRecord();
        cutCheckpoints(held);
        Path phasePlan = Files.writeString(plansFolder.resolve("plan-2e.md"), "the plan of phase 2e");
        assertTrue(held.sprint().addPhase("2e", phasePlan.toString()), "the fixture cuts phase 2e");
        AuditOrder ofThePhase = held.record().auditOrder(new AuditOrder("28k", Gate.SPEC_PLAN, "phase:2e")).order();
        Function<String, ProjectRecord> records = chat -> held.record();

        hired("spec-auditor", SIGN_OFF, auditOf("28k", "SPEC_PLAN", null).put("phase", "2e"), records);
        hired("spec-auditor", SIGN_OFF, auditOf("28k", "SPEC_PLAN", null).put("phase", "2e"), records);
        hired("spec-auditor", SIGN_OFF, auditOf("28k", "SPEC_PLAN", null), records);

        List<Audit> ofThePlanGate = held.sprint().audits().stream().filter(audit -> audit.gate() == Gate.SPEC_PLAN).toList();
        assertAll(
            () -> assertEquals(List.of("phase:2e:1", "phase:2e:2", ":1"), ofThePlanGate.stream().map(audit -> audit.checkpoint() + ":" + audit.round()).toList()),
            () -> assertEquals(phasePlan.toString(), ofThePhase.auditedPath(), "the CONTROL: the record composes the phase's own plan"),
            () -> assertEquals(ofThePhase.auditedSha(), ofThePlanGate.get(0).auditedSha()),
            () -> assertFalse(ofThePlanGate.get(0).auditedSha().isEmpty(), "the CONTROL: the version of the phase's plan is empty"),
            () -> assertFalse(ofThePlanGate.get(0).auditedSha().equals(ofThePlanGate.get(2).auditedSha()), "the phase's audit and the sprint's saw the same version"));
    }

    @Test
    @DisplayName("T6e, the control: a valid audit for the spec-auditor is not refused for its shape, and its brain starts")
    void aValidAuditIsNotRefusedForItsShape() throws Exception {
        Held held = sprintRecord();

        Hired1 hired = hired("spec-auditor", SIGN_OFF, auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertEquals(1, hired.brainsStarted()));
    }

    @Test
    @DisplayName("T1: a spec-auditor hire given audit RAW_SPEC of 28k whose answer says SIGN-OFF leaves one Hired audit that counts, with the hire's plan id and the record's own shas, and the answer still says SIGN-OFF")
    void aSignedOffHireWritesOneHiredAudit() throws Exception {
        Held held = sprintRecord();
        Held reference = sprintRecordIn(Files.createDirectory(dir.resolve("reference-plans")));

        Hired1 hired = hired("spec-auditor", SIGN_OFF, auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        Map<String, Object> data = dataOf(hired);
        String planId = String.valueOf(data.get("plan"));
        reference.record().auditHireEnded("other", "spec-auditor", new AuditOrder("28k", Gate.RAW_SPEC, ""), SIGN_OFF);
        Audit expected = reference.sprint().audits().get(0);
        List<Audit> written = held.sprint().audits();
        assertEquals(1, written.size(), "audits written: " + written);
        Audit audit = written.get(0);
        assertAll(
            () -> assertEquals(Gate.RAW_SPEC, audit.gate()),
            () -> assertEquals(Verdict.SIGN_OFF, audit.verdict()),
            () -> assertEquals(new Hired(planId), audit.source()),
            () -> assertFalse(planId.isBlank() || "null".equals(planId), "the hire's answer names no plan"),
            () -> assertEquals(expected.baselineSha(), audit.baselineSha()),
            () -> assertEquals(expected.auditedSha(), audit.auditedSha()),
            () -> assertFalse(audit.auditedSha().isEmpty(), "the CONTROL: the reference shas are empty"),
            () -> assertTrue(audit.counts()),
            () -> assertEquals("SIGN-OFF", data.get("verdict")));
    }

    @Test
    @DisplayName("T2: the same hire whose answer says REFUSE leaves one audit with the verdict REFUSE, which counts like any hired verdict but NONE")
    void aRefusingHireWritesARefuseAudit() throws Exception {
        Held held = sprintRecord();

        hired("spec-auditor", "The spec drops a requirement of the raw.\nVERDICT: REFUSE", auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        List<Audit> written = held.sprint().audits();
        assertEquals(1, written.size(), "audits written: " + written);
        assertAll(
            () -> assertEquals(Verdict.REFUSE, written.get(0).verdict()),
            () -> assertTrue(written.get(0).counts(), "a hired REFUSE is a counting verdict (Audit#counts: only NONE, or an unsigned import, does not count)"));
    }

    @Test
    @DisplayName("T10: an answer with no verdict line leaves one audit with the verdict NONE that does not count, and the hire's answer says NO VERDICT")
    void anAnswerWithNoVerdictWritesANoneAudit() throws Exception {
        Held held = sprintRecord();

        Hired1 hired = hired("spec-auditor", "I read it and it looks fine.", auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        List<Audit> written = held.sprint().audits();
        assertEquals(1, written.size(), "audits written: " + written);
        assertAll(
            () -> assertEquals(Verdict.NONE, written.get(0).verdict()),
            () -> assertFalse(written.get(0).counts()),
            () -> assertEquals("NO VERDICT", dataOf(hired).get("verdict")));
    }

    @Test
    @DisplayName("T3: gate CHECKPOINT with checkpoint C1 leaves round 1 of C1, a second such hire round 2, and a hire for C2 its own round 1")
    void eachCheckpointCountsItsOwnRounds() throws Exception {
        Held held = sprintRecord();
        cutCheckpoints(held);
        Function<String, ProjectRecord> records = chat -> held.record();

        hired("spec-auditor", SIGN_OFF, auditOf("28k", "CHECKPOINT", "C1"), records);
        assertEquals(1, checkpointAudits(held).size());
        assertAll(
            () -> assertEquals(Gate.CHECKPOINT, checkpointAudits(held).get(0).gate()),
            () -> assertEquals("C1", checkpointAudits(held).get(0).checkpoint()),
            () -> assertEquals(1, checkpointAudits(held).get(0).round()));
        hired("spec-auditor", SIGN_OFF, auditOf("28k", "CHECKPOINT", "C1"), records);
        hired("spec-auditor", SIGN_OFF, auditOf("28k", "CHECKPOINT", "C2"), records);

        assertEquals(List.of("C1:1", "C1:2", "C2:1"),
            checkpointAudits(held).stream().map(audit -> audit.checkpoint() + ":" + audit.round()).toList());
    }

    /**
     * Gives sprint 28k what the record needs to compose a CHECKPOINT order (28i R1.1 P107b): its spec signed through the lock, which leaves the hired
     * RAW_SPEC audit the lock asks for, and the stages S1 and S2 with the checkpoints C1 and C2.
     */
    private static void cutCheckpoints(Held held) {
        held.record().auditHireEnded("fixture", "spec-auditor", new AuditOrder("28k", Gate.RAW_SPEC, ""), SIGN_OFF);
        assertTrue(held.record().signOff(org.jawata.mcp.agent.Channel.HOST, "28k", ProjectRecord.DocumentStep.SPEC).applied(), "the fixture signs the spec");
        assertTrue(held.sprint().addStage("S1", "", "first", "from the plan", "C1", false, "", List.of()), "the fixture cuts stage S1");
        assertTrue(held.sprint().addStage("S2", "S1", "second", "from the plan", "C2", false, "", List.of()), "the fixture cuts stage S2");
    }

    /** The audits of the sprint's checkpoint gate, in the order they were written: the fixture's own RAW_SPEC audit is not among them. */
    private static List<Audit> checkpointAudits(Held held) {
        return held.sprint().audits().stream().filter(audit -> audit.gate() == Gate.CHECKPOINT).toList();
    }

    @Test
    @DisplayName("T4: a spec-auditor hire given no audit leaves the sprint's audits empty, and its answer still carries the verdict")
    void aHireWithNoAuditWritesNothing() throws Exception {
        Held held = sprintRecord();

        Hired1 hired = hired("spec-auditor", SIGN_OFF, null, chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertTrue(held.sprint().audits().isEmpty(), "audits written: " + held.sprint().audits()),
            () -> assertEquals("SIGN-OFF", dataOf(hired).get("verdict")));
    }

    @Test
    @DisplayName("T5: a hire of another seat given a valid audit leaves the sprint's audits empty and is not refused")
    void aHireOfAnotherSeatWritesNothing() throws Exception {
        Held held = sprintRecord();

        Hired1 hired = hired("cataloguer", SIGN_OFF, auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertTrue(held.sprint().audits().isEmpty(), "audits written: " + held.sprint().audits()));
    }

    @Test
    @DisplayName("T7: a spec-auditor hire given a valid audit in a chat that has no record ends normally and says SIGN-OFF")
    void aChatWithNoRecordIsNotAnError() throws Exception {
        Hired1 hired = hired("spec-auditor", SIGN_OFF, auditOf("28k", "RAW_SPEC", null), chat -> null);

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertEquals("SIGN-OFF", dataOf(hired).get("verdict")));
    }

    @Test
    @DisplayName("V1: a spec-auditor hire whose answer's only verdict line is the bold form **Verdict: REFUSE.** answers verdict REFUSE")
    void aBoldRefuseLineAnswersRefuse() throws Exception {
        Hired1 hired = hired("spec-auditor", "The spec drops a requirement.\n**Verdict: REFUSE.**", null, chat -> null);

        assertEquals("REFUSE", dataOf(hired).get("verdict"));
    }

    @Test
    @DisplayName("V2: a spec-auditor hire whose answer's only verdict line is the bold form **Verdict: SIGN-OFF.** answers verdict SIGN-OFF")
    void aBoldSignOffLineAnswersSignOff() throws Exception {
        Hired1 hired = hired("spec-auditor", "Every raw item is disposed.\n**Verdict: SIGN-OFF.**", null, chat -> null);

        assertEquals("SIGN-OFF", dataOf(hired).get("verdict"));
    }

    @Test
    @DisplayName("V3: a spec-auditor hire whose answer holds VERDICT: SIGN-OFF and later VERDICT: REFUSE answers REFUSE, the last line wins")
    void theLastVerdictLineWins() throws Exception {
        Hired1 hired = hired("spec-auditor", "First look.\nVERDICT: SIGN-OFF\nOn the second look a requirement is dropped.\nVERDICT: REFUSE", null, chat -> null);

        assertEquals("REFUSE", dataOf(hired).get("verdict"));
    }

    @Test
    @DisplayName("V4: a spec-auditor hire whose answer holds a line VERDICT: MAYBE and no other verdict line answers NO VERDICT")
    void anUnknownVerdictWordAnswersNoVerdict() throws Exception {
        Hired1 hired = hired("spec-auditor", "I cannot decide.\nVERDICT: MAYBE", null, chat -> null);

        assertEquals("NO VERDICT", dataOf(hired).get("verdict"));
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
