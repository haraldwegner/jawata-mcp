package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.3 S2 (D3 (a) and (b)): {@code plan_steps(action=enter)} takes a {@code sprint} beside {@code stage}; with both the plan attaches to that
 * stage of that sprint; a bare stage that two sprints hold is refused with a sentence naming both sprints; a plan with no stage is accepted and
 * counted as not attached.
 */
class PlanStepsEnterSprintTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STEPS = "\"steps\":[{\"title\":\"A\",\"check\":{\"tool\":\"compile_workspace\"}}]";

    private final ProjectRecord record = ProjectRecord.inMemory();
    private final PlanStepsTool tool = new PlanStepsTool(record);

    private ToolResponse enter(String more) throws Exception {
        return tool.execute(JSON.readTree("{\"action\":\"enter\",\"name\":\"plan\"," + STEPS + more + "}"));
    }

    @SuppressWarnings("unchecked")
    private static PlanId planOf(ToolResponse response) {
        return new PlanId((String) ((Map<String, Object>) response.getData()).get("planId"));
    }

    private void sprintsHoldingStage(String stage, String... sprints) {
        for (String sprint : sprints) {
            record.addSprint(sprint).addStage(stage, "", "the record", "from the plan", "", false, "");
        }
    }

    @Test
    @DisplayName("(i) a plan entered with sprint and stage hangs under that stage of that sprint and is not counted as not attached")
    void aPlanEnteredWithSprintAndStageIsAttachedThere() throws Exception {
        sprintsHoldingStage("1.3", "28i");

        ToolResponse response = enter(",\"sprint\":\"28i\",\"stage\":\"1.3\"");

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        assertEquals(List.of(planOf(response)), record.plansUnder("28i", "1.3"));
        assertEquals(List.of(), record.notAttached());
    }

    @Test
    @DisplayName("(ii) a bare stage that two sprints hold is refused with a sentence that names both sprints, and no plan is opened")
    void aBareStageOfTwoSprintsIsRefusedNamingBoth() throws Exception {
        sprintsHoldingStage("1.3", "28i", "28j");

        ToolResponse response = enter(",\"stage\":\"1.3\"");

        assertFalse(response.isSuccess());
        String message = response.getError().getMessage();
        assertTrue(message.contains("the stage '1.3' is held by the sprints '28i' and '28j'; name the sprint with the sprint argument; no plan is opened"), message);
        assertEquals(0, record.ledger().planCount());
    }

    @Test
    @DisplayName("(iii) a plan with no stage is accepted and is counted as not attached")
    void aPlanWithNoStageIsCountedAsNotAttached() throws Exception {
        sprintsHoldingStage("1.3", "28i");

        ToolResponse response = enter("");

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        assertEquals(List.of(planOf(response)), record.notAttached());
    }

    @Test
    @DisplayName("(iv) the published input schema of plan_steps lists the property sprint")
    void theSchemaListsTheSprint() {
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) tool.getInputSchema().get("properties");

        assertTrue(properties.containsKey("sprint"), properties.keySet().toString());
    }

    @Test
    @DisplayName("(v) a sprint named with a stage that sprint does not hold, or a sprint the record does not hold, is refused with the sentence of the decision, and no plan is opened")
    void aSprintThatHoldsNoSuchStageIsRefused() throws Exception {
        sprintsHoldingStage("1.3", "28i");

        ToolResponse otherStage = enter(",\"sprint\":\"28i\",\"stage\":\"9.9\"");
        ToolResponse otherSprint = enter(",\"sprint\":\"28z\",\"stage\":\"1.3\"");

        assertFalse(otherStage.isSuccess());
        assertTrue(otherStage.getError().getMessage().contains("the sprint '28i' holds no stage '9.9'; no plan is opened"), otherStage.getError().getMessage());
        assertFalse(otherSprint.isSuccess());
        assertTrue(otherSprint.getError().getMessage().contains("the sprint '28z' holds no stage '1.3'; no plan is opened"), otherSprint.getError().getMessage());
        assertEquals(0, record.ledger().planCount());
    }

    @Test
    @DisplayName("(vi) a sprint named with no stage is refused with the sentence of the decision, and no plan is opened")
    void aSprintWithNoStageIsRefused() throws Exception {
        sprintsHoldingStage("1.3", "28i");

        ToolResponse response = enter(",\"sprint\":\"28i\"");

        assertFalse(response.isSuccess());
        assertTrue(response.getError().getMessage().contains("the sprint argument needs the stage argument; no plan is opened"), response.getError().getMessage());
        assertEquals(0, record.ledger().planCount());
    }

    @Test
    @DisplayName("(vii) with sprint and stage on a stage that two sprints hold, the plan attaches to the named sprint only")
    void aPlanWithSprintAttachesToTheNamedSprintOnly() throws Exception {
        sprintsHoldingStage("1.3", "28i", "28j");

        ToolResponse response = enter(",\"sprint\":\"28j\",\"stage\":\"1.3\"");

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        assertEquals(List.of(planOf(response)), record.plansUnder("28j", "1.3"));
        assertEquals(List.of(), record.plansUnder("28i", "1.3"));
        assertEquals(List.of(), record.notAttached());
    }
}
