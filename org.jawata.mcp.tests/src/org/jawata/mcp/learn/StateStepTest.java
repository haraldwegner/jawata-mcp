package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
 * The sprint row of the snapshot carries stateStep: the document step the sprint waits at, named by its DocumentStep name, or JSON null when the
 * sprint is closed. The decisions row of waitingForYou is drawn for a sprint whose stateStep is BRAINSTORM.
 */
class StateStepTest {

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

    /** Gives the sprint a brainstorm that is DONE, so that the sprint is past its brainstorm. */
    private void brainstormDone(Sprint sprint) throws IOException {
        sprint.setDocumentStep(DocumentStep.BRAINSTORM, document("brainstorm-" + sprint.name() + ".md"), DocumentStepState.DONE);
    }

    private static JsonNode sprintNamed(JsonNode snapshot, String name) {
        for (JsonNode sprint : snapshot.path("sprints")) {
            if (sprint.path("name").asText().equals(name)) {
                return sprint;
            }
        }
        throw new AssertionError("no sprint " + name + " in " + snapshot.path("sprints"));
    }

    private static boolean hasDecisionsRowFor(JsonNode snapshot, String sprintName) {
        for (JsonNode row : snapshot.path("waitingForYou")) {
            if ("decisions".equals(row.path("kind").asText()) && sprintName.equals(row.path("sprint").asText())) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("a sprint at its brainstorm has stateStep BRAINSTORM in its sprint row and a decisions row in waitingForYou")
    void aSprintAtItsBrainstormSaysBrainstorm() {
        ProjectRecord record = record();
        record.addSprint("28j");

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode sprint = sprintNamed(snapshot, "28j");

        assertAll(
            () -> assertTrue(sprint.has("stateStep"), sprint.toString()),
            () -> assertEquals("BRAINSTORM", sprint.path("stateStep").asText(), sprint.toString()),
            () -> assertTrue(hasDecisionsRowFor(snapshot, "28j"), snapshot.path("waitingForYou").toString()));
    }

    @Test
    @DisplayName("a sprint past its brainstorm, with its spec not signed and no sign-off wait, has stateStep SPEC and no decisions row")
    void aSprintWritingItsSpecSaysSpec() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode row = sprintNamed(snapshot, "28j");

        assertAll(
            () -> assertTrue(row.has("stateStep"), row.toString()),
            () -> assertEquals("SPEC", row.path("stateStep").asText(), row.toString()),
            () -> assertEquals(false, hasDecisionsRowFor(snapshot, "28j"), snapshot.path("waitingForYou").toString()));
    }

    @Test
    @DisplayName("a sprint past its brainstorm that holds an open sign-off wait has stateStep SIGN_OFF and statePhrase spec not signed off")
    void aSprintWaitingForSignOffSaysSignOff() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.IN_PROGRESS);
        AuditFixtures.signOffRawSpec(sprint);

        JsonNode row = sprintNamed(ProjectSnapshot.of(record), "28j");

        assertAll(
            () -> assertEquals("SIGN_OFF", row.path("stateStep").asText(), row.toString()),
            () -> assertEquals("spec not signed off", row.path("statePhrase").asText(), row.toString()));
    }

    @Test
    @DisplayName("a closed sprint has stateStep as JSON null and statePhrase the empty string")
    void aClosedSprintHasNoStateStep() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.closed();

        JsonNode row = sprintNamed(ProjectSnapshot.of(record), "28j");

        assertAll(
            () -> assertTrue(row.has("stateStep"), row.toString()),
            () -> assertTrue(row.path("stateStep").isNull(), row.toString()),
            () -> assertEquals("", row.path("statePhrase").asText(), row.toString()),
            () -> assertEquals("", SprintStatePhrase.of(sprint), "SprintStatePhrase of a closed sprint"));
    }

    /** Gives the sprint a stage and one plan attached under it; the plan's one step has passed only when {@code passed}, which closes the stage. */
    private void stageWithPlan(ProjectRecord record, Sprint sprint, String stageId, boolean passed) {
        sprint.addStage(stageId, "", "title of " + stageId, "from the plan", "", false, "");
        ObjectMapper mapper = new ObjectMapper();
        PlanId plan = record.ledger().openSprint("work of " + stageId, "",
            List.of(new PlannedStep("step", "compile_workspace", mapper.createObjectNode(), null, false, false)));
        if (passed) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", mapper.createObjectNode(), 0, true));
        }
        assertTrue(record.attach(plan, sprint.name(), stageId), "the plan is attached under the stage " + stageId);
        assertEquals(passed, record.stageClosed(sprint.name(), stageId), "the stage " + stageId + (passed ? " is closed" : " is not closed"));
    }

    @Test
    @DisplayName("an imported sprint with a running stage (a plan attached under it) and no document step done has stateStep null, no statePhrase and no decisions row")
    void aSprintWithARunningStageSaysNothing() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28k");
        stageWithPlan(record, sprint, "1", false);

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode row = sprintNamed(snapshot, "28k");

        assertAll(
            () -> assertTrue(row.path("stateStep").isNull(), row.toString()),
            () -> assertEquals("", row.path("statePhrase").asText("<absent>"), row.toString()),
            () -> assertEquals("", SprintStatePhrase.of(sprint), "SprintStatePhrase of a sprint with a running stage"),
            () -> assertEquals(false, hasDecisionsRowFor(snapshot, "28k"), snapshot.path("waitingForYou").toString()));
    }

    @Test
    @DisplayName("a sprint with a closed stage and no document step done has stateStep null, no statePhrase and no decisions row")
    void aSprintWithAClosedStageSaysNothing() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28k");
        stageWithPlan(record, sprint, "1", true);

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode row = sprintNamed(snapshot, "28k");

        assertAll(
            () -> assertTrue(row.path("stateStep").isNull(), row.toString()),
            () -> assertEquals("", row.path("statePhrase").asText("<absent>"), row.toString()),
            () -> assertEquals(false, hasDecisionsRowFor(snapshot, "28k"), snapshot.path("waitingForYou").toString()));
    }

    @Test
    @DisplayName("a sprint with its spec DONE and no audit at all has a stateStep that is not AUDIT and a statePhrase that is not 'spec in audit'")
    void aSpecWithNoAuditIsNotInAudit() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28k");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.DONE);

        JsonNode row = sprintNamed(ProjectSnapshot.of(record), "28k");

        assertAll(
            () -> assertNotEquals("AUDIT", row.path("stateStep").asText("<absent>"), row.toString()),
            () -> assertNotEquals("spec in audit", row.path("statePhrase").asText("<absent>"), row.toString()));
    }

    @Test
    @DisplayName("a sprint with a RAW_SPEC audit that has not signed off the spec, and no started stage, still has stateStep AUDIT and statePhrase 'spec in audit'")
    void anAuditThatDoesNotSignOffIsInAudit() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28k");
        brainstormDone(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.DONE);
        AuditFixtures.record(sprint, Audit.Gate.RAW_SPEC, "", Audit.Verdict.REFUSE, AuditFixtures.shaOf(sprint.documentStep(DocumentStep.SPEC).document()),
            new Audit.Hired("fixture"));

        JsonNode row = sprintNamed(ProjectSnapshot.of(record), "28k");

        assertAll(
            () -> assertEquals("AUDIT", row.path("stateStep").asText("<absent>"), row.toString()),
            () -> assertEquals("spec in audit", row.path("statePhrase").asText("<absent>"), row.toString()));
    }

    @Test
    @DisplayName("a sprint none of whose stages has started and that is at its brainstorm still has stateStep BRAINSTORM and a decisions row")
    void aSprintWithOnlyUnstartedStagesStaysAtItsBrainstorm() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28k");
        sprint.addStage("1", "", "title of 1", "from the plan", "", false, "");

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode row = sprintNamed(snapshot, "28k");

        assertAll(
            () -> assertEquals("BRAINSTORM", row.path("stateStep").asText("<absent>"), row.toString()),
            () -> assertEquals("back at its brainstorm", row.path("statePhrase").asText("<absent>"), row.toString()),
            () -> assertTrue(hasDecisionsRowFor(snapshot, "28k"), snapshot.path("waitingForYou").toString()));
    }

    @Test
    @DisplayName("every sprint row of the snapshot carries the key stateStep, for an open sprint and for a closed sprint alike")
    void everySprintRowHasTheKey() {
        ProjectRecord record = record();
        record.addSprint("28j");
        Sprint closed = record.addSprint("28k");
        closed.closed();

        JsonNode sprints = ProjectSnapshot.of(record).path("sprints");

        assertEquals(2, sprints.size(), sprints.toString());
        for (JsonNode row : sprints) {
            assertTrue(row.has("stateStep"), row.toString());
        }
    }
}
