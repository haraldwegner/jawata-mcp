package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.ChoiceAsked;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.ShowstopperRequest;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 stage 2 repair, step R-E1: the snapshot's waitingForYou rows carry a kind (release, signOff, approvePlan), and each phase row carries
 * documentMissing, true when the phase names a document that is not on disk.
 */
class ProjectSnapshotWaitingTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private ProjectRecord record() {
        return ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
    }

    private String document(String name) throws IOException {
        Path file = scratch.resolve(name);
        Files.writeString(file, "the text of " + name);
        return file.toString();
    }

    private String writtenFile(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    /** A plan of {@code steps} checked steps entered into the ledger, with {@code passed} of them passed. */
    private PlanId planOf(ProjectRecord record, String name, int steps, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /** Gives the sprint a brainstorm that is DONE, so that the sprint is not back at its brainstorm and has no decisions row. */
    private void brainstormDone(Sprint sprint) throws IOException {
        sprint.setDocumentStep(DocumentStep.BRAINSTORM, document("brainstorm-" + sprint.name() + ".md"), DocumentStepState.DONE);
    }

    /** Sprint 28j with stage 3 chosen yes and all its checks passed, so stage 3 is a ready release row; no document on any phase. */
    private ProjectRecord readyReleaseRecord() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        sprint.addStage("2", "1", "Two", "from the plan", "", true, "the person sees the page");
        sprint.addStage("3", "2", "Three", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");
        record.attach(planOf(record, "work two", 4, 2), "28j", "2");
        record.attach(planOf(record, "work three", 2, 2), "28j", "3");
        sprint.chooseRelease(Channel.HOST, "3", true);
        return record;
    }

    private static JsonNode sprintNamed(JsonNode snapshot, String name) {
        for (JsonNode sprint : snapshot.path("sprints")) {
            if (sprint.path("name").asText().equals(name)) {
                return sprint;
            }
        }
        throw new AssertionError("no sprint " + name + " in " + snapshot.path("sprints"));
    }

    private static JsonNode documentStepNamed(JsonNode sprint, String phase) {
        for (JsonNode row : sprint.path("documentSteps")) {
            if (row.path("documentStep").asText().equals(phase)) {
                return row;
            }
        }
        throw new AssertionError("no phase " + phase + " in " + sprint);
    }

    @Test
    @DisplayName("a sprint of standing open whose SPEC is in progress gives one waitingForYou row: kind signOff, sprint, phase SPEC, and no other key")
    void aSpecInProgressGivesOneSignOffRow() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);

        JsonNode waiting = ProjectSnapshot.of(record).path("waitingForYou");

        assertEquals(1, waiting.size(), waiting.toString());
        JsonNode row = waiting.get(0);
        assertAll(
            () -> assertEquals("signOff", row.path("kind").asText(), row.toString()),
            () -> assertEquals("28j", row.path("sprint").asText(), row.toString()),
            () -> assertEquals("SPEC", row.path("documentStep").asText(), row.toString()),
            () -> assertEquals(5, row.size(), row.toString()));
    }

    @Test
    @DisplayName("a sprint whose SPEC is not in progress and whose PLAN is in progress gives one waitingForYou row: kind approvePlan, sprint, phase PLAN")
    void aPlanInProgressGivesOneApprovePlanRow() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffSpecPlan(sprint);

        JsonNode waiting = ProjectSnapshot.of(record).path("waitingForYou");

        assertEquals(1, waiting.size(), waiting.toString());
        JsonNode row = waiting.get(0);
        assertAll(
            () -> assertEquals("approvePlan", row.path("kind").asText(), row.toString()),
            () -> assertEquals("28j", row.path("sprint").asText(), row.toString()),
            () -> assertEquals("PLAN", row.path("documentStep").asText(), row.toString()),
            () -> assertEquals(5, row.size(), row.toString()));
    }

    private static List<JsonNode> rowsOfKind(JsonNode snapshot, String kind) {
        List<JsonNode> rows = new ArrayList<>();
        for (JsonNode row : snapshot.path("waitingForYou")) {
            if (kind.equals(row.path("kind").asText())) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static void assertWords(JsonNode row, String gateWord, String needWord) {
        assertAll(
            () -> assertTrue(row.path("gateWord").isTextual(), row.toString()),
            () -> assertEquals(gateWord, row.path("gateWord").asText(), row.toString()),
            () -> assertTrue(row.path("needWord").isTextual(), row.toString()),
            () -> assertEquals(needWord, row.path("needWord").asText(), row.toString()));
    }

    @Test
    @DisplayName("F5: a sprint whose spec waits for sign-off has a signOff row with gateWord Spec and needWord sign-off")
    void aSignOffRowCarriesItsWords() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);

        List<JsonNode> rows = rowsOfKind(ProjectSnapshot.of(record), "signOff");

        assertEquals(1, rows.size(), rows.toString());
        assertWords(rows.get(0), "Spec", "sign-off");
    }

    @Test
    @DisplayName("F5: the sprint's plan wait has gateWord Plan and needWord plan approval, and a phase's own plan row has the same words beside its phase and reason")
    void aPlanApprovalRowCarriesItsWords() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffSpecPlan(sprint);
        String phasePlan = document("plan-2f.md");
        sprint.addPhase("2f", phasePlan);
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:2f", Audit.Verdict.SIGN_OFF, AuditFixtures.shaOf(phasePlan), new Audit.Hired("fixture"));

        List<JsonNode> rows = rowsOfKind(ProjectSnapshot.of(record), "approvePlan");

        JsonNode ofSprint = rows.stream().filter(row -> !row.has("phase")).findFirst().orElseThrow(() -> new AssertionError(rows.toString()));
        JsonNode ofPhase = rows.stream().filter(row -> row.has("phase")).findFirst().orElseThrow(() -> new AssertionError(rows.toString()));
        assertAll(
            () -> assertWords(ofSprint, "Plan", "plan approval"),
            () -> assertWords(ofPhase, "Plan of phase 2f", "plan approval"),
            () -> assertEquals("2f", ofPhase.path("phase").asText(), ofPhase.toString()),
            () -> assertEquals("the plan of phase 2f waits for his approval", ofPhase.path("reason").asText(), ofPhase.toString()));
    }

    @Test
    @DisplayName("F5b: a sprint's own plan row and a phase's plan row of one sprint have different gateWords, Plan and Plan of phase 2f, and are not equal")
    void aSprintAndPhasePlanRowsDiffer() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffSpecPlan(sprint);
        String phasePlan = document("plan-2f.md");
        sprint.addPhase("2f", phasePlan);
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:2f", Audit.Verdict.SIGN_OFF, AuditFixtures.shaOf(phasePlan), new Audit.Hired("fixture"));

        List<JsonNode> rows = rowsOfKind(ProjectSnapshot.of(record), "approvePlan");

        JsonNode ofSprint = rows.stream().filter(row -> !row.has("phase")).findFirst().orElseThrow(() -> new AssertionError(rows.toString()));
        JsonNode ofPhase = rows.stream().filter(row -> row.has("phase")).findFirst().orElseThrow(() -> new AssertionError(rows.toString()));
        assertAll(
            () -> assertFalse(ofSprint.path("gateWord").asText().equals(ofPhase.path("gateWord").asText()), rows.toString()),
            () -> assertFalse(ofSprint.equals(ofPhase), rows.toString()),
            () -> assertWords(ofSprint, "Plan", "plan approval"),
            () -> assertWords(ofPhase, "Plan of phase 2f", "plan approval"));
    }

    @Test
    @DisplayName("F5c: two phases of one sprint, both with plans waiting for approval, give two rows with two different gateWords")
    void twoPhasePlanRowsDiffer() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.DONE);
        AuditFixtures.signOffSpecPlan(sprint);
        for (String name : List.of("2f", "2g")) {
            String phasePlan = document("plan-" + name + ".md");
            sprint.addPhase(name, phasePlan);
            AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:" + name, Audit.Verdict.SIGN_OFF, AuditFixtures.shaOf(phasePlan), new Audit.Hired("fixture"));
        }

        List<JsonNode> rows = rowsOfKind(ProjectSnapshot.of(record), "approvePlan");

        List<String> gates = rows.stream().filter(row -> row.has("phase")).map(row -> row.path("gateWord").asText()).toList();
        assertAll(
            () -> assertEquals(2, gates.size(), rows.toString()),
            () -> assertEquals(Set.of("Plan of phase 2f", "Plan of phase 2g"), Set.copyOf(gates), rows.toString()));
    }

    /** A record kept in a file on a fixed clock, as the showstopper tests keep theirs. */
    private ProjectRecord showstopperRecord(String name) throws IOException {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(record, scratch.resolve(name + "-control.json"));
        return record;
    }

    /** Refuses the gate and raises a showstopper of the given words on the sprint of the record; the raise must be applied. */
    private void raised(ProjectRecord record, Sprint sprint, String gate, String checkpoint, String requirement) throws IOException {
        ShowstopperFixtures.refused(sprint, Audit.Gate.valueOf(gate), checkpoint, 2);
        List<ChoiceAsked> choices = List.of(new ChoiceAsked("Fix it", "the pm orders the fix", "ORDER"), new ChoiceAsked("Go on", "override the step", "OVERRIDE"));
        Answer answer = record.raiseShowstopper(Channel.BRAIN,
            new ShowstopperRequest(sprint.name(), gate, checkpoint, "", requirement, writtenFile("watch.txt", "the lines the rounds changed"), false, choices));
        assertTrue(answer.applied(), answer.reason());
    }

    private Sprint sprintWithStages(ProjectRecord record) throws IOException {
        Sprint sprint = record.addSprint("28p");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec-28p.md"), DocumentStepState.NOT_STARTED);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan-28p.md"), DocumentStepState.NOT_STARTED);
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
        return sprint;
    }

    @Test
    @DisplayName("F5: a showstopper of a spec step has gateWord Spec, needWord stopped and a said and a requirement that are not empty; of a plan step gateWord Plan; of a checkpoint step gateWord Checkpoint <name>")
    void aShowstopperRowCarriesItsWords() throws IOException {
        ProjectRecord specRecord = showstopperRecord("spec");
        raised(specRecord, sprintWithStages(specRecord), "RAW_SPEC", "", "decide whether the spec goes on");
        ProjectRecord planRecord = showstopperRecord("plan");
        raised(planRecord, sprintWithStages(planRecord), "SPEC_PLAN", "", "decide whether the plan goes on");
        ProjectRecord checkpointRecord = showstopperRecord("checkpoint");
        Sprint onCheckpoint = sprintWithStages(checkpointRecord);
        onCheckpoint.mark(Channel.HOST, "S1");
        raised(checkpointRecord, onCheckpoint, "CHECKPOINT", "C1", "decide the checkpoint");

        JsonNode ofSpec = rowsOfKind(ProjectSnapshot.of(specRecord), "showstopper").get(0);
        JsonNode ofPlan = rowsOfKind(ProjectSnapshot.of(planRecord), "showstopper").get(0);
        JsonNode ofCheckpoint = rowsOfKind(ProjectSnapshot.of(checkpointRecord), "showstopper").get(0);

        assertAll(
            () -> assertWords(ofSpec, "Spec", "stopped"),
            () -> assertFalse(ofSpec.path("said").asText().isEmpty(), ofSpec.toString()),
            () -> assertFalse(ofSpec.path("requirement").asText().isEmpty(), ofSpec.toString()),
            () -> assertWords(ofPlan, "Plan", "stopped"),
            () -> assertWords(ofCheckpoint, "Checkpoint C1", "stopped"));
    }

    @Test
    @DisplayName("F5: a sprint back at its brainstorm has a decisions row (BRAINSTORM, Brainstorm, decisions) before its other waiting rows; a sprint past its brainstorm and a closed sprint have none")
    void aSprintAtItsBrainstormHasADecisionsRowFirst() throws IOException {
        ProjectRecord record = record();
        Sprint atBrainstorm = record.addSprint("28j");
        atBrainstorm.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(atBrainstorm);
        Sprint past = record.addSprint("28k");
        brainstormDone(past);
        Sprint closed = record.addSprint("28m");
        closed.restoreStanding(Sprint.Standing.CLOSED, closed.documents(), closed.cutFrom());

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode waiting = snapshot.path("waitingForYou");

        List<JsonNode> decisions = rowsOfKind(snapshot, "decisions");
        assertEquals(1, decisions.size(), waiting.toString());
        assertAll(
            () -> assertEquals("28j", decisions.get(0).path("sprint").asText(), decisions.toString()),
            () -> assertEquals("BRAINSTORM", decisions.get(0).path("documentStep").asText(), decisions.toString()),
            () -> assertWords(decisions.get(0), "Brainstorm", "decisions"),
            () -> assertEquals("decisions", waiting.get(0).path("kind").asText(), waiting.toString()),
            () -> assertEquals("signOff", waiting.get(1).path("kind").asText(), waiting.toString()));
    }

    @Test
    @DisplayName("F5: a release row carries neither gateWord nor needWord")
    void aReleaseRowCarriesNoWords() throws IOException {
        List<JsonNode> rows = rowsOfKind(ProjectSnapshot.of(readyReleaseRecord()), "release");

        assertEquals(1, rows.size(), rows.toString());
        assertAll(
            () -> assertFalse(rows.get(0).has("gateWord"), rows.get(0).toString()),
            () -> assertFalse(rows.get(0).has("needWord"), rows.get(0).toString()));
    }

    @Test
    @DisplayName("a ready release row still carries sprint, stage and state ready, and carries kind release")
    void aReadyReleaseRowCarriesKindRelease() throws IOException {
        JsonNode waiting = ProjectSnapshot.of(readyReleaseRecord()).path("waitingForYou");

        assertEquals(1, waiting.size(), waiting.toString());
        JsonNode row = waiting.get(0);
        assertAll(
            () -> assertEquals("28j", row.path("sprint").asText(), row.toString()),
            () -> assertEquals("3", row.path("stage").asText(), row.toString()),
            () -> assertEquals("ready", row.path("state").asText(), row.toString()),
            () -> assertEquals("release", row.path("kind").asText(), row.toString()));
    }

    @Test
    @DisplayName("a closed sprint whose SPEC is in progress adds no signOff row, and an imported sprint in the same state adds one")
    void aClosedSprintAddsNoSignOffRowAndAnImportedOneDoes() throws IOException {
        ProjectRecord record = record();
        String audit = writtenFile("a1.md", "VERDICT: SIGN-OFF");
        String specClosed = document("spec-28m.md");
        String specImported = document("spec-28n.md");
        ProjectRecord.Documents closedDocs = new ProjectRecord.Documents("raw.md", "brainstorm.md", specClosed, "plan.md", "design.md");
        ProjectRecord.Documents importedDocs = new ProjectRecord.Documents("raw.md", "brainstorm.md", specImported, "plan.md", "design.md");
        assertTrue(record.found("28m", closedDocs, List.of(),
            List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)), List.of(), List.of(), null, null, null).applied());
        assertTrue(record.found("28n", importedDocs, List.of(),
            List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)), List.of(), List.of(), null, null, null).applied());
        assertTrue(record.importSprint(Channel.HOST, "28m").applied());
        assertTrue(record.importSprint(Channel.HOST, "28n").applied());
        assertTrue(record.closeSprint(Channel.HOST, "28m").applied());
        AuditFixtures.signOffRawSpec(record.sprint("28n").orElseThrow());
        assertAll(
            () -> assertTrue(record.sprint("28m").orElseThrow().waitsForHim().isPresent(), "28m must wait, or the test proves nothing"),
            () -> assertTrue(record.sprint("28n").orElseThrow().waitsForHim().isPresent(), "28n must wait, or the test proves nothing"));

        JsonNode waiting = ProjectSnapshot.of(record).path("waitingForYou");

        List<String> signOffSprints = new ArrayList<>();
        for (JsonNode row : waiting) {
            if (row.path("kind").asText().equals("signOff")) {
                signOffSprints.add(row.path("sprint").asText());
            }
        }
        assertEquals(List.of("28n"), signOffSprints, waiting.toString());
    }

    @Test
    @DisplayName("the sprints with a signOff or approvePlan row are exactly those whose waitsForHim is present")
    void theRowsAreExactlyTheWaitingSprints() throws IOException {
        ProjectRecord record = record();
        Sprint waits = record.addSprint("28j");
        waits.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(waits);
        record.addSprint("28k");
        Set<String> expected = new TreeSet<>();
        for (Sprint sprint : record.sprints()) {
            if (sprint.waitsForHim().isPresent()) {
                expected.add(sprint.name());
            }
        }
        assertEquals(Set.of("28j"), expected);

        JsonNode waiting = ProjectSnapshot.of(record).path("waitingForYou");

        Set<String> shown = new TreeSet<>();
        for (JsonNode row : waiting) {
            String kind = row.path("kind").asText();
            if (kind.equals("signOff") || kind.equals("approvePlan")) {
                shown.add(row.path("sprint").asText());
            }
        }
        assertEquals(expected, shown, waiting.toString());
    }

    @Test
    @DisplayName("in a sprint that waits for his sign-off and has a ready release row, the signOff row comes before the release row")
    void theSignOffRowComesBeforeTheReleaseRow() throws IOException {
        ProjectRecord record = readyReleaseRecord();
        record.sprint("28j").orElseThrow().setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(record.sprint("28j").orElseThrow());

        JsonNode waiting = ProjectSnapshot.of(record).path("waitingForYou");

        assertEquals(2, waiting.size(), waiting.toString());
        assertAll(
            () -> assertEquals("signOff", waiting.get(0).path("kind").asText(), waiting.toString()),
            () -> assertEquals("release", waiting.get(1).path("kind").asText(), waiting.toString()));
    }

    @Test
    @DisplayName("documentMissing is true for a phase whose document is not on disk, false for one whose document exists and for an empty document, and every phase row carries it as a boolean")
    void documentMissingIsTrueOnlyForAMissingDocument() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.setDocumentStep(DocumentStep.SPEC, scratch.resolve("missing-spec.md").toString(), DocumentStepState.NOT_STARTED);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        sprint.setDocumentStep(DocumentStep.BRAINSTORM, "", DocumentStepState.NOT_STARTED);

        JsonNode shown = sprintNamed(ProjectSnapshot.of(record), "28j");

        assertAll(
            () -> assertTrue(documentStepNamed(shown, "SPEC").path("documentMissing").asBoolean(false), shown.toString()),
            () -> assertFalse(documentStepNamed(shown, "PLAN").path("documentMissing").asBoolean(true), shown.toString()),
            () -> assertFalse(documentStepNamed(shown, "BRAINSTORM").path("documentMissing").asBoolean(true), shown.toString()));
        for (JsonNode row : shown.path("documentSteps")) {
            assertTrue(row.path("documentMissing").isBoolean(), row.toString());
        }
    }

    @Test
    @DisplayName("a phase whose document is not a valid path gives a snapshot whose row reads documentMissing true, and the other phases and sprints are still built")
    void aDocumentThatIsNotAValidPathCountsAsMissing() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.setDocumentStep(DocumentStep.SPEC, "bad\u0000spec.md", DocumentStepState.NOT_STARTED);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        record.addSprint("28k");

        JsonNode snapshot = ProjectSnapshot.of(record);

        JsonNode shown = sprintNamed(snapshot, "28j");
        assertAll(
            () -> assertTrue(documentStepNamed(shown, "SPEC").path("documentMissing").asBoolean(false), shown.toString()),
            () -> assertFalse(documentStepNamed(shown, "PLAN").path("documentMissing").asBoolean(true), shown.toString()),
            () -> assertEquals("28k", sprintNamed(snapshot, "28k").path("name").asText(), snapshot.toString()));
    }
}
