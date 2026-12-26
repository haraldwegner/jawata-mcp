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

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A phase's plan that waits for his approval is a row of {@code waitingForYou} (28i R1.1 B2 cut, step E10, second part): one row for each of
 * his phases that has a plan document of its own and whose plan is not approved, in a sprint that is not closed; the sprint's own plan row is
 * unchanged and has no {@code phase} key.
 */
class ProjectSnapshotPhasePlanWaitsTest {

    @TempDir
    Path scratch;

    private static List<JsonNode> rowsOfPhases(JsonNode snapshot) {
        List<JsonNode> rows = new ArrayList<>();
        for (JsonNode row : snapshot.path("waitingForYou")) {
            if (row.has("phase")) {
                rows.add(row);
            }
        }
        return rows;
    }

    /** The phases 2e (approved) and 2f (not approved, its plan audit passed: a phase plan waits for him only after that) with plan files of their own; 2g has none. */
    private Sprint sprintOfThreePhases(ProjectRecord record, String name) throws IOException {
        Sprint sprint = record.addSprint(name);
        Path ofTwoE = Files.writeString(scratch.resolve("2e-plan.md"), "the plan of phase 2e");
        Path ofTwoF = Files.writeString(scratch.resolve("2f-plan.md"), "the plan of phase 2f");
        sprint.addPhase("2e", ofTwoE.toString());
        sprint.addPhase("2f", ofTwoF.toString());
        sprint.addPhase("2g", "");
        sprint.approvePhase("2e", "abc123");
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:2f", Audit.Verdict.SIGN_OFF, AuditFixtures.shaOf(ofTwoF.toString()), new Audit.Hired("fixture"));
        return sprint;
    }

    @Test
    @DisplayName("(7) of two phases with their own plan, one approved and one not, only the one not approved is a row of waitingForYou: approvePlan, documentStep PLAN, its phase, a reason; a phase without its own plan gives none")
    void theUnapprovedPhasePlanWaits() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        sprintOfThreePhases(record, "28h");

        List<JsonNode> rows = rowsOfPhases(ProjectSnapshot.of(record));

        assertEquals(1, rows.size(), rows.toString());
        JsonNode row = rows.get(0);
        assertAll(
            () -> assertEquals("approvePlan", row.path("kind").asText(), row.toString()),
            () -> assertEquals("28h", row.path("sprint").asText(), row.toString()),
            () -> assertEquals("PLAN", row.path("documentStep").asText(), row.toString()),
            () -> assertEquals("2f", row.path("phase").asText(), row.toString()),
            () -> assertFalse(row.path("reason").asText().isEmpty(), row.toString()),
            () -> assertEquals("the plan of phase 2f waits for his approval", row.path("reason").asText(), "the one test that pins the sentence"));
    }

    @Test
    @DisplayName("(7) a sprint that is closed gives no row for the plan of its phase")
    void aClosedSprintGivesNone() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        sprintOfThreePhases(record, "28h");
        assertTrue(record.closeSprint(Channel.HOST, "28h").applied(), "the sprint is closed");

        List<JsonNode> rows = rowsOfPhases(ProjectSnapshot.of(record));

        assertEquals(0, rows.size(), rows.toString());
    }

    /**
     * The sprint 28j is still at its brainstorm, so waitingForYou holds a decisions row for it (no phase key) beside the
     * sprint's own approvePlan row and the phase 2f approvePlan row. WaitingWords adds gateWord and needWord to the
     * sprint's approvePlan row on purpose, so that row carries exactly kind, sprint, documentStep, gateWord and needWord.
     */
    @Test
    @DisplayName("(8) the row of the sprint's own plan has no phase key, beside the row of a phase's plan")
    void theSprintPlanRowHasNoPhaseKey() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        Sprint sprint = sprintOfThreePhases(record, "28j");
        Path spec = scratch.resolve("spec.md");
        Path plan = scratch.resolve("plan.md");
        Files.writeString(spec, "the text of the spec");
        Files.writeString(plan, "the text of the plan");
        sprint.setDocumentStep(DocumentStep.SPEC, spec.toString(), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.PLAN, plan.toString(), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffSpecPlan(sprint);

        JsonNode waiting = ProjectSnapshot.of(record).path("waitingForYou");

        JsonNode sprintRow = null;
        JsonNode phaseRow = null;
        boolean sprintDecisions = false;
        for (JsonNode row : waiting) {
            if (row.path("kind").asText().equals("approvePlan") && !row.has("phase")) {
                sprintRow = row;
            }
            if (row.path("kind").asText().equals("approvePlan") && row.path("phase").asText().equals("2f")) {
                phaseRow = row;
            }
            if (row.path("kind").asText().equals("decisions") && row.path("sprint").asText().equals("28j")
                && row.path("documentStep").asText().equals("BRAINSTORM") && !row.has("phase")) {
                sprintDecisions = true;
            }
        }
        final JsonNode own = sprintRow;
        final JsonNode phaseFound = phaseRow;
        final boolean decisionsFound = sprintDecisions;
        assertAll(
            () -> assertEquals(3, waiting.size(), waiting.toString()),
            () -> assertTrue(own != null, waiting.toString()),
            () -> assertEquals("PLAN", own.path("documentStep").asText(), waiting.toString()),
            () -> assertEquals(5, own.size(), own.toString()),
            () -> assertFalse(own.has("phase"), own.toString()),
            () -> assertTrue(phaseFound != null, waiting.toString()),
            () -> assertTrue(decisionsFound, waiting.toString()));
    }

    private static JsonNode stageRow(JsonNode snapshot, String sprint, String stage) {
        for (JsonNode shown : snapshot.path("sprints")) {
            if (shown.path("name").asText().equals(sprint)) {
                for (JsonNode row : shown.path("stages")) {
                    if (row.path("id").asText().equals(stage)) {
                        return row;
                    }
                }
            }
        }
        throw new AssertionError("no stage row " + sprint + "/" + stage);
    }

    @Test
    @DisplayName("E2: the stage row's noPlan of a phase plan that waits for its audit is the run's audit sentence 'is in its audit (round 1)', and once its audit is signed off it is the plan-missing sentence 'is not approved'")
    void aPhasePlanWaitingForItsAuditShowsTheAuditSentenceInNoPlan() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28h");
        Path ofTwoE = Files.writeString(scratch.resolve("2e-plan.md"), "the plan of phase 2e");
        sprint.addPhase("2e", ofTwoE.toString());
        sprint.addStage("T", "", "T", "from the plan", "", false, "", List.of(), "2e");

        String waiting = stageRow(ProjectSnapshot.of(record), "28h", "T").path("noPlan").asText();
        String ofTheRun = sprint.inAudit(sprint.stage("T").orElseThrow()).orElseThrow();
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:2e", Audit.Verdict.SIGN_OFF, AuditFixtures.shaOf(ofTwoE.toString()), new Audit.Hired("fixture"));
        String signed = stageRow(ProjectSnapshot.of(record), "28h", "T").path("noPlan").asText();

        assertAll(
            () -> assertEquals("the plan of phase 2e of 28h is in its audit (round 1)", waiting),
            () -> assertEquals(ofTheRun, waiting, "the page row reads the run's own sentence"),
            () -> assertEquals("28h T has no plan: the plan of phase 2e is not approved", signed));
    }
}
