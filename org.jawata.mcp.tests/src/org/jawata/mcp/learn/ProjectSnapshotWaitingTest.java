package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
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

    /** Sprint 28j with stage 3 chosen yes and all its checks passed, so stage 3 is a ready release row; no document on any phase. */
    private ProjectRecord readyReleaseRecord() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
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
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);

        JsonNode waiting = ProjectSnapshot.of(record).path("waitingForYou");

        assertEquals(1, waiting.size(), waiting.toString());
        JsonNode row = waiting.get(0);
        assertAll(
            () -> assertEquals("signOff", row.path("kind").asText(), row.toString()),
            () -> assertEquals("28j", row.path("sprint").asText(), row.toString()),
            () -> assertEquals("SPEC", row.path("documentStep").asText(), row.toString()),
            () -> assertEquals(3, row.size(), row.toString()));
    }

    @Test
    @DisplayName("a sprint whose SPEC is not in progress and whose PLAN is in progress gives one waitingForYou row: kind approvePlan, sprint, phase PLAN")
    void aPlanInProgressGivesOneApprovePlanRow() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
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
            () -> assertEquals(3, row.size(), row.toString()));
    }

    @Test
    @DisplayName("a ready release row still carries sprint, stage and state ready, and carries kind release")
    void aReadyReleaseRowCarriesKindRelease() {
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
