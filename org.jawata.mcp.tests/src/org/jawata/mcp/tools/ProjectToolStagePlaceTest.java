package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Serves;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The agents' door that places a stage the record already holds ({@code stage_place}): into a phase, into one of the sprint's deliverables, or
 * among its fixes; a key that is given changes that fact, the empty string for phase or deliverable takes the stage out. {@code stage_add}
 * takes the deliverable and the fix too, and {@code sprint_deliverables} refuses to drop a deliverable a stage still serves.
 */
class ProjectToolStagePlaceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ToolResponse call(ProjectRecord record, JsonNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    /** A stage_place call: a key given as null is left out of the arguments. */
    private static ObjectNode place(String stage, String phase, String deliverable, Boolean fix) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "stage_place").put("sprint", "28h").put("stage", stage);
        if (phase != null) {
            arguments.put("phase", phase);
        }
        if (deliverable != null) {
            arguments.put("deliverable", deliverable);
        }
        if (fix != null) {
            arguments.put("fix", fix);
        }
        return arguments;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ToolResponse answer) {
        return (Map<String, Object>) answer.getData();
    }

    /** A sprint of one phase and two deliverables, with two stages that serve nothing. */
    private static Sprint sprintOfTwoDeliverables(ProjectRecord record) {
        Sprint sprint = record.addSprint("28h");
        sprint.addPhase("2e", "");
        sprint.holdDeliverables(List.of("the door", "the page"));
        sprint.addStage("W1", "", "stage W1", "from the plan", "", false, "");
        sprint.addStage("W2", "", "stage W2", "from the plan", "", false, "");
        return sprint;
    }

    private static ObjectNode stageAdd(String id, String deliverable, Boolean fix) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "stage_add").put("sprint", "28h").put("id", id).put("title", "stage " + id)
            .put("origin", "from the plan").put("releaseAdvice", "no");
        if (deliverable != null) {
            arguments.put("deliverable", deliverable);
        }
        if (fix != null) {
            arguments.put("fix", fix);
        }
        return arguments;
    }

    @Test
    @DisplayName("stage_place with a deliverable of the sprint puts the stage into it and the answer names it; with deliverable \"\" the stage is taken out of it")
    void aStageIsPutIntoADeliverableAndTakenOut() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoDeliverables(record);

        ToolResponse put = call(record, place("W1", null, "the door", null));
        Serves afterThePut = sprint.stage("W1").orElseThrow().serves();
        ToolResponse out = call(record, place("W1", null, "", null));

        assertAll(
            () -> assertTrue(put.isSuccess(), String.valueOf(put.getError())),
            () -> assertEquals("the door", dataOf(put).get("deliverable")),
            () -> assertEquals("the door", afterThePut.deliverable()),
            () -> assertEquals(false, dataOf(put).get("marked")),
            () -> assertTrue(out.isSuccess(), String.valueOf(out.getError())),
            () -> assertEquals("", dataOf(out).get("deliverable")),
            () -> assertEquals(Serves.none(), sprint.stage("W1").orElseThrow().serves(), "taken out of its deliverable"));
    }

    @Test
    @DisplayName("stage_place with fix true makes the stage a fix and with fix false takes it out of the fixes")
    void aStageIsMadeAFixAndTakenOut() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoDeliverables(record);

        ToolResponse made = call(record, place("W1", null, null, true));
        boolean fixedAfterTheMake = sprint.stage("W1").orElseThrow().serves().fixed();
        ToolResponse out = call(record, place("W1", null, null, false));

        assertAll(
            () -> assertTrue(made.isSuccess(), String.valueOf(made.getError())),
            () -> assertEquals(true, dataOf(made).get("fix")),
            () -> assertTrue(fixedAfterTheMake, "the stage is not a fix"),
            () -> assertTrue(out.isSuccess(), String.valueOf(out.getError())),
            () -> assertEquals(false, dataOf(out).get("fix")),
            () -> assertFalse(sprint.stage("W1").orElseThrow().serves().fixed(), "the stage is still a fix"));
    }

    @Test
    @DisplayName("a deliverable for a stage that is a fix, and a deliverable with fix true in one call, are refused with STAGE_SERVES_BOTH and change nothing")
    void aStageServesNotBoth() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoDeliverables(record);
        call(record, place("W1", null, null, true));
        Serves w1Before = sprint.stage("W1").orElseThrow().serves();
        Serves w2Before = sprint.stage("W2").orElseThrow().serves();

        ToolResponse deliverableForAFix = call(record, place("W1", null, "the door", null));
        ToolResponse bothInOneCall = call(record, place("W2", null, "the door", true));

        assertAll(
            () -> assertFalse(deliverableForAFix.isSuccess()),
            () -> assertEquals("STAGE_SERVES_BOTH", deliverableForAFix.getError().getReason()),
            () -> assertFalse(bothInOneCall.isSuccess()),
            () -> assertEquals("STAGE_SERVES_BOTH", bothInOneCall.getError().getReason()),
            () -> assertEquals(w1Before, sprint.stage("W1").orElseThrow().serves(), "the refused call changed the fix"),
            () -> assertEquals(w2Before, sprint.stage("W2").orElseThrow().serves(), "the refused call changed the stage"));
    }

    @Test
    @DisplayName("a deliverable the sprint does not hold is refused with NO_SUCH_DELIVERABLE and changes nothing, the phase given in the same call included")
    void anUnknownDeliverableIsRefused() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoDeliverables(record);
        call(record, place("W1", null, "the page", null));
        Serves before = sprint.stage("W1").orElseThrow().serves();

        ToolResponse refused = call(record, place("W1", "2e", "the moon", null));

        assertAll(
            () -> assertFalse(refused.isSuccess()),
            () -> assertEquals("NO_SUCH_DELIVERABLE", refused.getError().getReason()),
            () -> assertTrue(refused.getError().getMessage().contains("the moon") && refused.getError().getMessage().contains("28h"), refused.getError().getMessage()),
            () -> assertEquals(before, sprint.stage("W1").orElseThrow().serves(), "the refused call changed what the stage serves"),
            () -> assertEquals("", sprint.stage("W1").orElseThrow().phase(), "the refused call changed the phase"));
    }

    @Test
    @DisplayName("stage_place with none of phase, deliverable and fix is refused and changes nothing")
    void noKeyIsRefused() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoDeliverables(record);

        ToolResponse refused = call(record, place("W1", null, null, null));

        assertAll(
            () -> assertFalse(refused.isSuccess()),
            () -> assertTrue(refused.getError().getMessage().contains("at least one of phase, deliverable and fix"), refused.getError().getMessage()),
            () -> assertEquals(Serves.none(), sprint.stage("W1").orElseThrow().serves()),
            () -> assertEquals("", sprint.stage("W1").orElseThrow().phase()));
    }

    @Test
    @DisplayName("stage_add with a deliverable enters the stage serving it, with fix true enters a fix; an unknown deliverable, and a deliverable with fix true, are refused and enter nothing")
    void stageAddTakesTheDeliverableAndTheFix() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoDeliverables(record);

        ToolResponse serving = call(record, stageAdd("W3", "the page", null));
        ToolResponse fix = call(record, stageAdd("W4", null, true));
        ToolResponse unknown = call(record, stageAdd("W5", "the moon", null));
        ToolResponse both = call(record, stageAdd("W6", "the page", true));

        assertAll(
            () -> assertTrue(serving.isSuccess(), String.valueOf(serving.getError())),
            () -> assertEquals("the page", dataOf(serving).get("deliverable")),
            () -> assertEquals(false, dataOf(serving).get("fix")),
            () -> assertEquals(Serves.deliverable("the page"), sprint.stage("W3").orElseThrow().serves()),
            () -> assertTrue(fix.isSuccess(), String.valueOf(fix.getError())),
            () -> assertEquals(true, dataOf(fix).get("fix")),
            () -> assertEquals("", dataOf(fix).get("deliverable")),
            () -> assertEquals(Serves.fix(), sprint.stage("W4").orElseThrow().serves()),
            () -> assertFalse(unknown.isSuccess()),
            () -> assertEquals("NO_SUCH_DELIVERABLE", unknown.getError().getReason()),
            () -> assertEquals("Sprint 28h has no deliverable 'the moon'; hold it with sprint_deliverables first", unknown.getError().getMessage()),
            () -> assertTrue(sprint.stage("W5").isEmpty(), "the stage with an unknown deliverable was entered"),
            () -> assertFalse(both.isSuccess()),
            () -> assertTrue(both.getError().getMessage().contains("a stage serves a deliverable or is a fix, not both"), both.getError().getMessage()),
            () -> assertTrue(sprint.stage("W6").isEmpty(), "the stage with both was entered"));
    }

    @Test
    @DisplayName("sprint_deliverables that drops a deliverable a stage serves is refused with DELIVERABLE_STILL_SERVED and its sentence, and the held deliverables stay")
    void aServedDeliverableCannotBeDropped() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoDeliverables(record);
        call(record, place("W1", null, "the door", null));
        ObjectNode drop = JSON.createObjectNode().put("action", "sprint_deliverables").put("sprint", "28h");
        drop.putArray("deliverables").add("the page");

        ToolResponse refused = call(record, drop);

        assertAll(
            () -> assertFalse(refused.isSuccess()),
            () -> assertEquals("DELIVERABLE_STILL_SERVED", refused.getError().getReason()),
            () -> assertEquals("stage W1 serves deliverable the door; place stage W1 first", refused.getError().getMessage()),
            () -> assertEquals(List.of("the door", "the page"), sprint.deliverables(), "the refused call changed the deliverables"));
    }

    @Test
    @DisplayName("a call with the action stage_phase is refused as an unknown action and changes nothing")
    void theOldNameIsNoAction() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintOfTwoDeliverables(record);

        ToolResponse refused = call(record, JSON.createObjectNode().put("action", "stage_phase").put("sprint", "28h").put("stage", "W1").put("phase", "2e"));

        assertAll(
            () -> assertFalse(refused.isSuccess()),
            () -> assertTrue(refused.getError().getMessage().contains("Unknown action 'stage_phase'"), refused.getError().getMessage()),
            () -> assertEquals("", sprint.stage("W1").orElseThrow().phase(), "the old name still placed the stage"));
    }
}
