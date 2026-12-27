package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * M14: each sprint row of the snapshot carries {@code stagesDone} and {@code stagesTotal}: the stages closed or released, of the stages the plan
 * names; a stage at or before the last released release stage counts, and a release stage is not counted apart from its place in the order.
 */
class ProjectSnapshotStagesDoneTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");

    private final ProjectRecord record = ProjectRecord.inMemory();

    private static void stage(Sprint sprint, String id, boolean releases) {
        sprint.addStage(id, "", "title of " + id, "from the plan", "", releases, "");
    }

    /** A stage whose plan has passed: the stage is closed. */
    private void closeStage(Sprint sprint, String id) {
        PlanId plan = record.ledger().openSprint("work of " + id, "", List.of(new PlannedStep("step", "compile_workspace", MAPPER.createObjectNode(), null, false, false)));
        record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", MAPPER.createObjectNode(), 0, true));
        record.attach(plan, sprint.name(), id);
        assertTrue(record.stageClosed(sprint.name(), id), "the stage " + id + " is closed");
    }

    /** The release of a stage is ordered: the release order is bound to the stage the record names as its barrier. */
    private void releaseStage(Sprint sprint, String id) {
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, Instant.parse("2026-12-12T10:00:00Z")).applied(),
            "the release order of " + id + " is given");
        assertTrue(record.released(sprint.name(), id), "the stage " + id + " is released");
    }

    private JsonNode sprintRow(String name) {
        JsonNode snapshot = ProjectSnapshot.of(record, NO_CHAT);
        for (JsonNode row : snapshot.path("sprints")) {
            if (row.path("name").asText().equals(name)) {
                return row;
            }
        }
        throw new AssertionError("no sprint row named " + name + " in " + snapshot.path("sprints"));
    }

    @Test
    void aSprintWithNoStageClosedOrReleasedHasZeroDoneOfItsStageCount() {
        Sprint sprint = record.addSprint("none");
        stage(sprint, "A", false);
        stage(sprint, "B", false);
        JsonNode row = sprintRow("none");
        assertEquals(0, row.path("stagesDone").asInt(-1), "stagesDone: " + row);
        assertEquals(2, row.path("stagesTotal").asInt(-1), "stagesTotal: " + row);
    }

    @Test
    void aStageWhosePlansAndCheckpointHavePassedCounts() {
        Sprint sprint = record.addSprint("closed");
        stage(sprint, "A", false);
        stage(sprint, "B", false);
        closeStage(sprint, "A");
        JsonNode row = sprintRow("closed");
        assertEquals(1, row.path("stagesDone").asInt(-1), "stagesDone: " + row);
        assertEquals(2, row.path("stagesTotal").asInt(-1), "stagesTotal: " + row);
    }

    @Test
    void aStageBeforeAReleasedReleaseStageCountsAlthoughItsOwnPlansHaveNotPassed() {
        Sprint sprint = record.addSprint("before");
        stage(sprint, "A", false);
        stage(sprint, "B", true);
        closeStage(sprint, "B");
        releaseStage(sprint, "B");
        JsonNode row = sprintRow("before");
        assertEquals(2, row.path("stagesDone").asInt(-1), "stagesDone: " + row);
        assertEquals(2, row.path("stagesTotal").asInt(-1), "stagesTotal: " + row);
    }

    @Test
    void aStageAfterTheLastReleasedReleaseStageThatIsNotClosedDoesNotCount() {
        Sprint sprint = record.addSprint("after");
        stage(sprint, "A", true);
        closeStage(sprint, "A");
        releaseStage(sprint, "A");
        stage(sprint, "B", false);
        JsonNode row = sprintRow("after");
        assertEquals(1, row.path("stagesDone").asInt(-1), "stagesDone: " + row);
        assertEquals(2, row.path("stagesTotal").asInt(-1), "stagesTotal: " + row);
    }

    @Test
    void aSprintWithNoStagesHasZeroOfZero() {
        record.addSprint("empty");
        JsonNode row = sprintRow("empty");
        assertEquals(0, row.path("stagesDone").asInt(-1), "stagesDone: " + row);
        assertEquals(0, row.path("stagesTotal").asInt(-1), "stagesTotal: " + row);
    }
}
