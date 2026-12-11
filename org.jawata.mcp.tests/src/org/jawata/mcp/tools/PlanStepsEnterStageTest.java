package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 1.3 part A: {@code plan_steps(action=enter, stage)} hangs the entered plan under that stage of its sprint in the project record. */
class PlanStepsEnterStageTest {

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

    @Test
    @DisplayName("entering a plan with a stage that the record holds hangs the plan under that stage of the sprint holding it")
    void aPlanEnteredWithAStageIsAttachedUnderIt() throws Exception {
        record.addSprint("28i").addStage("1.3", "", "the record", "from the plan", "", false, "");

        ToolResponse response = enter(",\"stage\":\"1.3\"");

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        assertEquals(List.of(planOf(response)), record.plansUnder("28i", "1.3"));
        assertEquals(List.of(), record.notAttached());
    }

    @Test
    @DisplayName("entering a plan with no stage leaves it not attached, under no stage")
    void aPlanEnteredWithNoStageIsNotAttached() throws Exception {
        record.addSprint("28i").addStage("1.3", "", "the record", "from the plan", "", false, "");

        ToolResponse response = enter("");

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        assertEquals(List.of(planOf(response)), record.notAttached());
        assertEquals(List.of(), record.plansUnder("28i", "1.3"));
    }

    @Test
    @DisplayName("a stage the record does not hold is refused with a message that names it, and no plan is opened")
    void anUnknownStageIsRefused() throws Exception {
        record.addSprint("28i").addStage("1.3", "", "the record", "from the plan", "", false, "");

        ToolResponse response = enter(",\"stage\":\"9.9\"");

        assertEquals(false, response.isSuccess());
        assertTrue(response.getError().getMessage().contains("9.9"), response.getError().getMessage());
        assertEquals(0, record.ledger().planCount());
    }

    @Test
    @DisplayName("the published input schema of plan_steps lists the optional stage")
    void theSchemaListsTheStage() {
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) tool.getInputSchema().get("properties");

        assertTrue(properties.containsKey("stage"), properties.keySet().toString());
    }
}
