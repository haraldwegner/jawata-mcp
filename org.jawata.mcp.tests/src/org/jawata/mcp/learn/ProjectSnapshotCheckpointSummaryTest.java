package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.2 round 7, finding F6 (engine part): each stage row of the snapshot carries {@code checkpointSummary}, the absolute path of the summary
 * file of a reached checkpoint, or JSON null. The file is {@code <checkpoint in lower case>-checkpoint-summary.md} in the folder
 * {@code <sprint>-evidence} beside the sprint's spec document, else its plan document; it is sent only for a closed stage that names a checkpoint.
 */
class ProjectSnapshotCheckpointSummaryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");
    private static final String SPRINT = "28f";

    @TempDir
    Path scratch;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** A sprint whose spec document (or, when {@code step} is PLAN, its plan document) is a file in a folder of the scratch folder. */
    private Sprint sprintWithDocument(DocumentStep step) throws IOException {
        Sprint sprint = record.addSprint(SPRINT);
        Path document = Files.writeString(Files.createDirectories(scratch.resolve("plans")).resolve(step.name().toLowerCase() + ".md"), "the text");
        sprint.setDocumentStep(step, document.toString(), DocumentStepState.NOT_STARTED);
        return sprint;
    }

    /** The summary file {@code c1b2-checkpoint-summary.md} in the evidence folder of the sprint beside the documents of the scratch plans folder. */
    private Path summaryFile() throws IOException {
        Path evidence = Files.createDirectories(scratch.resolve("plans").resolve(SPRINT + "-evidence"));
        return Files.writeString(evidence.resolve("c1b2-checkpoint-summary.md"), "summary");
    }

    /** A stage of the checkpoint named, closed: its plan has passed and, for a checkpoint, its audit lock is open. */
    private void closedStageWithCheckpoint(Sprint sprint, String id, String checkpoint) {
        sprint.addStage(id, "", "title of " + id, "from the plan", checkpoint, false, "");
        PlanId plan = record.ledger().openSprint("work of " + id, "", List.of(new PlannedStep("step", "compile_workspace", MAPPER.createObjectNode(), null, false, false)));
        record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", MAPPER.createObjectNode(), 0, true));
        record.attach(plan, sprint.name(), id);
        if (!checkpoint.isEmpty()) {
            AuditFixtures.signOffCheckpoint(sprint, checkpoint);
        }
        assertTrue(record.stageClosed(sprint.name(), id), "the stage " + id + " is closed");
    }

    private JsonNode stageRow(String stageId) {
        JsonNode snapshot = ProjectSnapshot.of(record, NO_CHAT);
        for (JsonNode sprint : snapshot.path("sprints")) {
            for (JsonNode stage : sprint.path("stages")) {
                if (stage.path("id").asText().equals(stageId)) {
                    return stage;
                }
            }
        }
        throw new AssertionError("no stage row " + stageId + " in " + snapshot.path("sprints"));
    }

    @Test
    @DisplayName("a closed stage with checkpoint C1b2 whose summary file exists beside the spec document shows that file's absolute path")
    void aClosedStageWithItsSummaryFileShowsThePath() throws IOException {
        Sprint sprint = sprintWithDocument(DocumentStep.SPEC);
        closedStageWithCheckpoint(sprint, "S1", "C1b2");
        Path file = summaryFile();
        JsonNode row = stageRow("S1");
        assertEquals(file.toAbsolutePath().toString(), row.path("checkpointSummary").asText("<absent or null>"), row.toString());
    }

    @Test
    @DisplayName("the same stage with the summary file missing shows JSON null, and the key is present")
    void aClosedStageWithNoSummaryFileShowsNull() throws IOException {
        Sprint sprint = sprintWithDocument(DocumentStep.SPEC);
        closedStageWithCheckpoint(sprint, "S1", "C1b2");
        JsonNode row = stageRow("S1");
        assertTrue(row.has("checkpointSummary"), "the key is present: " + row);
        assertTrue(row.get("checkpointSummary").isNull(), "the value is JSON null: " + row.get("checkpointSummary"));
    }

    @Test
    @DisplayName("a stage that names a checkpoint, is not closed and has the summary file shows null")
    void aStageThatIsNotClosedShowsNullEvenWithTheFile() throws IOException {
        Sprint sprint = sprintWithDocument(DocumentStep.SPEC);
        sprint.addStage("S1", "", "title of S1", "from the plan", "C1b2", false, "");
        summaryFile();
        assertTrue(!record.stageClosed(SPRINT, "S1"), "the stage is not closed");
        JsonNode row = stageRow("S1");
        assertTrue(row.has("checkpointSummary"), "the key is present: " + row);
        assertTrue(row.get("checkpointSummary").isNull(), "the value is JSON null: " + row.get("checkpointSummary"));
    }

    @Test
    @DisplayName("a closed stage with no checkpoint shows null, and the key is present")
    void aStageWithNoCheckpointShowsNull() throws IOException {
        Sprint sprint = sprintWithDocument(DocumentStep.SPEC);
        closedStageWithCheckpoint(sprint, "S1", "");
        summaryFile();
        JsonNode row = stageRow("S1");
        assertTrue(row.has("checkpointSummary"), "the key is present: " + row);
        assertTrue(row.get("checkpointSummary").isNull(), "the value is JSON null: " + row.get("checkpointSummary"));
    }

    @Test
    @DisplayName("with no spec document but a plan document, the folder of the plan document is used")
    void withOnlyAPlanDocumentTheFolderOfThePlanIsUsed() throws IOException {
        Sprint sprint = sprintWithDocument(DocumentStep.PLAN);
        closedStageWithCheckpoint(sprint, "S1", "C1b2");
        Path file = summaryFile();
        JsonNode row = stageRow("S1");
        assertEquals(file.toAbsolutePath().toString(), row.path("checkpointSummary").asText("<absent or null>"), row.toString());
    }
}
