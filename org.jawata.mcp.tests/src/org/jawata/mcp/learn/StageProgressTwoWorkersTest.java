package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.PlanStepsTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.3 S2 (D4): the agent that enters a plan names its sprint and stage once; the engine writes the attachment and every step's progress from
 * the gates that ran. A plan entered by main (Single mode) and a plan entered by a pm (Team mode) for the same stage end with the stage's bar at
 * the steps their gates passed, and the test writes nothing to the record but the two plan entries.
 */
class StageProgressTwoWorkersTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    java.nio.file.Path planFolder;

    private final ProjectRecord record = ProjectRecord.inMemory();
    private final PlanStepsTool tool = new PlanStepsTool(record);

    /** Enters a plan of {@code steps} compile_workspace checks for stage X of sprint 28p, through the tool's sprint and stage arguments. */
    @SuppressWarnings("unchecked")
    private PlanId enter(String name, int steps) throws Exception {
        StringBuilder chain = new StringBuilder();
        for (int step = 0; step < steps; step++) {
            chain.append(step == 0 ? "" : ",").append("{\"title\":\"step ").append(step).append("\",\"check\":{\"tool\":\"compile_workspace\"}}");
        }
        ToolResponse response = tool.execute(JSON.readTree("{\"action\":\"enter\",\"name\":\"" + name + "\",\"sprint\":\"28p\",\"stage\":\"X\",\"steps\":[" + chain + "]}"));
        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        return new PlanId((String) ((Map<String, Object>) response.getData()).get("planId"));
    }

    private void passed(PlanId plan, int gates) {
        for (int gate = 0; gate < gates; gate++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
    }

    /** The bar of stage X in sprint 28p, as the project page draws it. */
    private JsonNode barOfTheStage() {
        for (JsonNode sprint : ProjectSnapshot.of(record).get("sprints")) {
            if ("28p".equals(sprint.get("name").asText())) {
                return sprint.get("stages").get(0).get("bar");
            }
        }
        throw new AssertionError("sprint 28p is not in the snapshot");
    }

    @Test
    @DisplayName("a plan of main and a plan of a pm for stage X, with 2 of 3 and 1 of 2 gates passed, show the bar of X at 3 of 5 with no record write but the two plan entries")
    void theBarOfTheStageCountsTheStepsBothWorkersPassed() throws Exception {
        Sprint sprint = record.addSprint("28p");
        sprint.addStage("X", "", "first", "from the plan", "", false, "");
        ApprovedPlan.heldBy(sprint, planFolder);
        // A second sprint holds a stage of the same id, so only the sprint argument can say which one the plans are for.
        record.addSprint("28q").addStage("X", "", "first", "from the plan", "", false, "");

        PlanId single = enter("single plan of main", 3);
        PlanId team = enter("team plan of a pm", 2);
        passed(single, 2);
        passed(team, 1);

        JsonNode bar = barOfTheStage();
        assertEquals(3, bar.get("passed").asInt(), bar.toString());
        assertEquals(5, bar.get("entered").asInt(), bar.toString());
        assertEquals(List.of(single, team), record.plansUnder("28p", "X"));
        assertEquals(List.of(), record.notAttached());
    }
}
