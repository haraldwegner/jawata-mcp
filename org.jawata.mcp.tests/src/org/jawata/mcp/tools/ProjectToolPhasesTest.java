package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Phase;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 B2 cut, step E3, the agents' side of the person's terms: an agent cuts a phase into a sprint ({@code phase_add}), enters a stage
 * into a phase ({@code stage_add} with {@code phase}) and holds a sprint's deliverables ({@code sprint_deliverables}). None of the three marks
 * a stage or starts work.
 */
class ProjectToolPhasesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ToolResponse call(ProjectRecord record, JsonNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    private static ObjectNode action(String name) {
        return JSON.createObjectNode().put("action", name);
    }

    private static ObjectNode stage(String sprint, String id) {
        return action("stage_add").put("sprint", sprint).put("id", id).put("title", "stage " + id).put("origin", "from the plan").put("releaseAdvice", "no");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ToolResponse answer) {
        return (Map<String, Object>) answer.getData();
    }

    @Test
    @DisplayName("phase_add cuts a phase with its own plan into a sprint and stage_add with that phase enters a stage into it; nothing is marked")
    void anAgentCutsAPhaseAndEntersAStageIntoIt() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h");
        String plan = Path.of("plans", "28h", "plan-2e.md").toAbsolutePath().normalize().toString();

        ToolResponse cut = call(record, action("phase_add").put("sprint", "28h").put("name", "2e").put("planDocument", plan));
        ToolResponse entered = call(record, stage("28h", "W1").put("phase", "2e"));

        Sprint sprint = record.sprint("28h").orElseThrow();
        assertAll(
            () -> assertTrue(cut.isSuccess(), String.valueOf(cut.getError())),
            () -> assertEquals("2e", dataOf(cut).get("phase")),
            () -> assertEquals(plan, dataOf(cut).get("planDocument")),
            () -> assertEquals(false, dataOf(cut).get("started")),
            () -> assertTrue(entered.isSuccess(), String.valueOf(entered.getError())),
            () -> assertEquals("2e", dataOf(entered).get("phase")),
            () -> assertEquals(List.of(new Phase("2e", plan, null)), sprint.phases()),
            () -> assertEquals("2e", sprint.stage("W1").orElseThrow().phase()),
            () -> assertEquals("2e", sprint.planOf(sprint.stage("W1").orElseThrow()).phase()),
            () -> assertFalse(sprint.stage("W1").orElseThrow().toDo().marked(), "the stage enters unmarked"));
    }

    @Test
    @DisplayName("phase_add is refused for a name the sprint already has, for no name and for a sprint the record does not hold")
    void whatPhaseAddRefuses() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h");
        assertTrue(call(record, action("phase_add").put("sprint", "28h").put("name", "2e")).isSuccess());

        ToolResponse again = call(record, action("phase_add").put("sprint", "28h").put("name", "2e"));
        ToolResponse unnamed = call(record, action("phase_add").put("sprint", "28h"));
        ToolResponse noSprint = call(record, action("phase_add").put("sprint", "nope").put("name", "A"));

        assertAll(
            () -> assertFalse(again.isSuccess()),
            () -> assertEquals("PHASE_NAME_USED", again.getError().getReason()),
            () -> assertFalse(unnamed.isSuccess()),
            () -> assertFalse(noSprint.isSuccess()),
            () -> assertEquals("NO_SUCH_SPRINT", noSprint.getError().getReason()),
            () -> assertEquals(1, record.sprint("28h").orElseThrow().phases().size()));
    }

    @Test
    @DisplayName("stage_add into a phase the sprint does not have is refused and enters no stage; without a phase the stage is in none")
    void aStageIntoAnUnknownPhaseIsRefused() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h");

        ToolResponse refused = call(record, stage("28h", "W1").put("phase", "2e"));
        ToolResponse plain = call(record, stage("28h", "W2"));

        Sprint sprint = record.sprint("28h").orElseThrow();
        assertAll(
            () -> assertFalse(refused.isSuccess()),
            () -> assertEquals("NO_SUCH_PHASE", refused.getError().getReason()),
            () -> assertTrue(sprint.stage("W1").isEmpty(), "the refused stage was not entered"),
            () -> assertTrue(plain.isSuccess(), String.valueOf(plain.getError())),
            () -> assertEquals("", sprint.stage("W2").orElseThrow().phase()));
    }

    @Test
    @DisplayName("sprint_deliverables holds a sprint's deliverables in place of what was held, for a sprint with no stages; it needs a list")
    void anAgentHoldsTheDeliverablesOfASprint() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("30");
        ObjectNode first = action("sprint_deliverables").put("sprint", "30");
        first.putArray("deliverables").add("A. The network service").add("  ").add("B. Its settings");
        ObjectNode second = action("sprint_deliverables").put("sprint", "30");
        second.putArray("deliverables").add("A. The network service");

        ToolResponse held = call(record, first);
        List<String> afterTheFirst = record.sprint("30").orElseThrow().deliverables();
        ToolResponse replaced = call(record, second);
        ToolResponse noList = call(record, action("sprint_deliverables").put("sprint", "30").put("deliverables", "A"));

        assertAll(
            () -> assertTrue(held.isSuccess(), String.valueOf(held.getError())),
            () -> assertEquals(List.of("A. The network service", "B. Its settings"), afterTheFirst),
            () -> assertEquals(0, dataOf(held).get("stageCount")),
            () -> assertTrue(replaced.isSuccess(), String.valueOf(replaced.getError())),
            () -> assertEquals(List.of("A. The network service"), record.sprint("30").orElseThrow().deliverables()),
            () -> assertFalse(noList.isSuccess()));
    }
}
