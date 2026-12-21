package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Phase;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Stage;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The agents' door that puts a stage the record already holds into a phase of its sprint, or takes it out of its phase ({@code stage_place}):
 * it marks nothing and approves no plan; an unknown sprint, stage or phase is refused with its sentence and changes nothing; the record's
 * file keeps what it did.
 */
class ProjectToolStagePhaseTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private static ToolResponse call(ProjectRecord record, JsonNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    private static ObjectNode stagePhase(String sprint, String stage, String phase) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "stage_place").put("sprint", sprint).put("stage", stage);
        arguments.put("phase", phase == null ? "" : phase);
        return arguments;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ToolResponse answer) {
        return (Map<String, Object>) answer.getData();
    }

    /** A sprint of two phases and two stages, the first in no phase, the second in the phase 2f. */
    private static Sprint sprintOfTwoPhases(ProjectRecord record) {
        Sprint sprint = record.addSprint("28h");
        sprint.addPhase("2e", "");
        sprint.addPhase("2f", "");
        sprint.addStage("W1", "", "stage W1", "from the plan", "", false, "");
        sprint.addStage("W2", "", "stage W2", "from the plan", "", false, "", List.of(), "2f");
        return sprint;
    }

    @Test
    @DisplayName("stage_place puts a stage the sprint holds into a phase and, with phase \"\", takes it out again; nothing is marked and no plan is approved by either call")
    void aStageIsPutIntoAPhaseAndTakenOutAgain() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoPhases(record);
        List<Phase> phasesBefore = sprint.phases();

        ToolResponse put = call(record, stagePhase("28h", "W1", "2e"));
        Stage afterThePut = sprint.stage("W1").orElseThrow();
        String phaseAfterThePut = afterThePut.phase();
        boolean markedAfterThePut = afterThePut.toDo().marked();
        boolean approvedAfterThePut = sprint.planOf(afterThePut).approved();
        List<Phase> phasesAfterThePut = sprint.phases();
        ToolResponse moved = call(record, stagePhase("28h", "W2", "2e"));
        String phaseAfterTheMove = sprint.stage("W2").orElseThrow().phase();
        ToolResponse out = call(record, stagePhase("28h", "W1", null));
        ToolResponse blankOut = call(record, stagePhase("28h", "W2", "  "));

        assertAll(
            () -> assertTrue(put.isSuccess(), String.valueOf(put.getError())),
            () -> assertEquals("2e", dataOf(put).get("phase")),
            () -> assertEquals("W1", dataOf(put).get("stage")),
            () -> assertEquals("2e", phaseAfterThePut),
            () -> assertFalse(markedAfterThePut, "the put marked the stage"),
            () -> assertFalse(approvedAfterThePut, "the put approved a plan"),
            () -> assertEquals(phasesBefore, phasesAfterThePut, "the put changed a phase or its approval"),
            () -> assertTrue(moved.isSuccess(), String.valueOf(moved.getError())),
            () -> assertEquals("2e", phaseAfterTheMove, "a stage in a phase is put into another one"),
            () -> assertTrue(out.isSuccess(), String.valueOf(out.getError())),
            () -> assertEquals("", dataOf(out).get("phase")),
            () -> assertEquals("", sprint.stage("W1").orElseThrow().phase(), "taken out of its phase"),
            () -> assertTrue(blankOut.isSuccess(), String.valueOf(blankOut.getError())),
            () -> assertEquals("", sprint.stage("W2").orElseThrow().phase(), "a blank phase is no phase"),
            () -> assertFalse(sprint.stage("W1").orElseThrow().toDo().marked(), "the take-out marked the stage"),
            () -> assertFalse(sprint.stage("W2").orElseThrow().toDo().marked(), "the take-out marked the stage"),
            () -> assertEquals(phasesBefore, sprint.phases(), "a phase or its approval changed"));
    }

    @Test
    @DisplayName("an unknown sprint, an unknown stage and an unknown phase are each refused with their sentence and the record's file is byte for byte unchanged")
    void whatStagePhaseRefuses() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Sprint sprint = sprintOfTwoPhases(record);
        byte[] before = Files.readAllBytes(file);

        ToolResponse noSprint = call(record, stagePhase("nope", "W1", "2e"));
        ToolResponse noStage = call(record, stagePhase("28h", "Z9", "2e"));
        ToolResponse noPhase = call(record, stagePhase("28h", "W1", "9z"));
        ToolResponse noStageGiven = call(record, JSON.createObjectNode().put("action", "stage_place").put("sprint", "28h"));

        assertAll(
            () -> assertFalse(noSprint.isSuccess()),
            () -> assertEquals("NO_SUCH_SPRINT", noSprint.getError().getReason()),
            () -> assertEquals("The record holds no sprint 'nope'; add it with sprint_add first", noSprint.getError().getMessage()),
            () -> assertFalse(noStage.isSuccess()),
            () -> assertEquals("NO_SUCH_STAGE", noStage.getError().getReason()),
            () -> assertTrue(noStage.getError().getMessage().contains("Z9") && noStage.getError().getMessage().contains("28h"), noStage.getError().getMessage()),
            () -> assertFalse(noPhase.isSuccess()),
            () -> assertEquals("NO_SUCH_PHASE", noPhase.getError().getReason()),
            () -> assertEquals("Sprint 28h has no phase '9z'; cut it with phase_add first", noPhase.getError().getMessage()),
            () -> assertFalse(noStageGiven.isSuccess()),
            () -> assertTrue(noStageGiven.getError().getMessage().contains("stage is required for stage_place"), noStageGiven.getError().getMessage()),
            () -> assertEquals("", sprint.stage("W1").orElseThrow().phase(), "a refused call changed the stage"),
            () -> assertEquals("2f", sprint.stage("W2").orElseThrow().phase()),
            () -> assertArrayEquals(before, Files.readAllBytes(file), "a refused call wrote the record's file"));
    }

    @Test
    @DisplayName("the record's own answer for a stage or a phase the sprint does not hold is not applied, names the stage or the phase and the sprint, and changes nothing")
    void theRecordRefusesWhatItDoesNotHold() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoPhases(record);

        ProjectRecord.Answer noStage = sprint.placeStage("Z9", "2e", null, null);
        ProjectRecord.Answer noPhase = sprint.placeStage("W1", "9z", null, null);
        ProjectRecord.Answer put = sprint.placeStage("W1", "2e", null, null);

        assertAll(
            () -> assertNotNull(noStage),
            () -> assertFalse(noStage.applied()),
            () -> assertTrue(noStage.reason().contains("Z9") && noStage.reason().contains("28h"), noStage.reason()),
            () -> assertNotNull(noPhase),
            () -> assertFalse(noPhase.applied()),
            () -> assertTrue(noPhase.reason().contains("9z") && noPhase.reason().contains("28h"), noPhase.reason()),
            () -> assertNotNull(put),
            () -> assertTrue(put.applied(), put.reason()),
            () -> assertEquals("2e", sprint.stage("W1").orElseThrow().phase()));
    }

    @Test
    @DisplayName("after a put, a new record read from the same file holds the stage in the phase, and after a take-out it holds it in none")
    void theFileKeepsWhatWasPut() {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        sprintOfTwoPhases(first);

        ToolResponse put = call(first, stagePhase("28h", "W1", "2e"));
        Sprint afterThePut = ProjectRecord.keptInFile(file, null).sprint("28h").orElseThrow();
        List<String> phasesAfterThePut = afterThePut.stages().stream().map(Stage::phase).toList();
        ToolResponse out = call(first, stagePhase("28h", "W2", null));
        Sprint afterTheTakeOut = ProjectRecord.keptInFile(file, null).sprint("28h").orElseThrow();

        assertAll(
            () -> assertTrue(put.isSuccess(), String.valueOf(put.getError())),
            () -> assertEquals(List.of("2e", "2f"), phasesAfterThePut),
            () -> assertTrue(out.isSuccess(), String.valueOf(out.getError())),
            () -> assertEquals(List.of("2e", ""), afterTheTakeOut.stages().stream().map(Stage::phase).toList()),
            () -> assertFalse(afterTheTakeOut.stage("W1").orElseThrow().toDo().marked()));
    }
}
