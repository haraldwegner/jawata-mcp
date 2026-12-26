package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * R1.2-3 round 3, task B: the release progress row of a sprint carries {@code releaseState}, a word the record decides: "released"
 * when every release stage is published, else "waits for you" when the first unpublished release stage is closed, else
 * "after &lt;stage&gt;". Only the release row carries the key; a found sprint's rows carry none.
 */
class ProjectSnapshotReleaseStateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** Where a found sprint's plan is written. */
    @TempDir
    Path planFolder;

    private static void addStage(Sprint sprint, String id, boolean releases, String checkpoint) {
        sprint.addStage(id, "", "title of " + id, "from the plan", checkpoint, releases, "");
    }

    /** A plan of {@code steps} checked steps attached to the stage, with {@code passed} of them passed. */
    private PlanId planUnder(Sprint sprint, String stage, String name, int steps, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", MAPPER.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", MAPPER.createObjectNode(), 0, true));
        }
        record.attach(plan, sprint.name(), stage);
        return plan;
    }

    /** A stage whose plan has passed is closed. */
    private void closeStage(Sprint sprint, String id) {
        planUnder(sprint, id, "work of " + id, 1, 1);
        assertTrue(record.stageClosed(sprint.name(), id), "the stage " + id + " is closed");
    }

    /** The release of a stage is ordered and the stage is released. */
    private void releaseStage(Sprint sprint, String id) {
        record.restoreGivenOrders(List.of(new org.jawata.mcp.learn.ReleaseOrder(sprint.name(), id, "", Instant.parse("2026-12-24T10:00:00Z"),
            org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, org.jawata.mcp.learn.ReleaseOrder.State.USED)));
        assertTrue(record.released(sprint.name(), id), "the stage " + id + " is released");
    }

    private JsonNode sprintRow(String name) {
        for (JsonNode row : ProjectSnapshot.of(record, NO_CHAT).path("sprints")) {
            if (row.path("name").asText().equals(name)) {
                return row;
            }
        }
        throw new AssertionError("no sprint row " + name);
    }

    private static JsonNode rowOf(JsonNode sprintRow, String kind) {
        for (JsonNode row : sprintRow.path("progress")) {
            if (row.path("row").asText().equals(kind)) {
                return row;
            }
        }
        throw new AssertionError("no " + kind + " row in " + sprintRow.path("progress"));
    }

    @Test
    void releasedWhenEveryReleaseStageIsPublished() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "2a", true, "");
        closeStage(sprint, "2a");
        releaseStage(sprint, "2a");

        assertEquals("released", rowOf(sprintRow("28r"), "release").path("releaseState").asText(), "every release stage is published");
    }

    @Test
    void waitsForYouWhenTheUnpublishedReleaseStageIsClosed() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "2a", true, "");
        closeStage(sprint, "2a");

        assertEquals("waits for you", rowOf(sprintRow("28r"), "release").path("releaseState").asText(), "the closed stage has no published order");
    }

    @Test
    void afterTheStageWhenTheUnpublishedReleaseStageIsOpen() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "2a", true, "");
        planUnder(sprint, "2a", "work of 2a", 1, 0);

        assertEquals("after 2a", rowOf(sprintRow("28r"), "release").path("releaseState").asText(), "the first unpublished release stage is 2a and it is not closed");
    }

    @Test
    void theSecondReleaseStageIsNamedWhenTheFirstIsPublished() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "2a", true, "");
        addStage(sprint, "2b", true, "");
        closeStage(sprint, "2a");
        releaseStage(sprint, "2a");
        planUnder(sprint, "2b", "work of 2b", 1, 0);

        assertEquals("after 2b", rowOf(sprintRow("28r"), "release").path("releaseState").asText(), "the first unpublished release stage is 2b");
    }

    @Test
    void aRowAtOneHundredPercentWithNoPublishedOrderIsNeverReleased() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "2a", true, "");
        closeStage(sprint, "2a");

        assertNotEquals("released", rowOf(sprintRow("28r"), "release").path("releaseState").asText(), "unpublished is never released");
    }

    @Test
    void onlyTheReleaseRowCarriesTheKeyAndAFoundSprintHasNone() throws Exception {
        Sprint sprint = record.addSprint("28r");
        sprint.holdDeliverables(List.of("alpha"));
        addStage(sprint, "2a", true, "");
        closeStage(sprint, "2a");

        JsonNode row = sprintRow("28r");
        // The non-release rows are collected first, so the assertion below runs over them unconditionally and cannot pass on an empty list.
        List<JsonNode> nonRelease = new ArrayList<>();
        for (JsonNode each : row.path("progress")) {
            if (!each.path("row").asText().equals("release")) {
                nonRelease.add(each);
            }
        }
        assertFalse(nonRelease.isEmpty(), "the sprint has non-release rows to check");
        for (JsonNode each : nonRelease) {
            assertFalse(each.has("releaseState"), "a non-release row carries no releaseState: " + each);
        }
        assertTrue(rowOf(row, "release").has("releaseState"), "the release row carries releaseState");

        Path plan = planFolder.resolve("28s-plan.md");
        Files.writeString(plan, "# plan\n");
        ObjectNode call = MAPPER.createObjectNode().put("action", "sprint_found").put("name", "28s");
        call.putObject("documents").put("plan", plan.toAbsolutePath().toString());
        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(call);
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        JsonNode found = ProjectSnapshot.of(record, NO_CHAT).path("notInTheRecordYet").path("sprints").get(0);
        for (JsonNode each : found.path("progress")) {
            assertFalse(each.has("releaseState"), "a found sprint's row carries no releaseState: " + each);
        }
    }

    @Test
    void aClosedStageWithAnOpenOrderWaitsForYou() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "2a", true, "");
        closeStage(sprint, "2a");
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD,
            Instant.parse("2026-12-24T10:00:00Z")).applied(), "the order is given");

        assertEquals("waits for you", rowOf(sprintRow("28r"), "release").path("releaseState").asText(), "an OPEN order does not publish the stage");
    }

    @Test
    void anOpenOrderOnTheFirstUnclosedReleaseStageReadsAfterIt() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "2a", true, "");
        planUnder(sprint, "2a", "work of 2a", 1, 0);
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD,
            Instant.parse("2026-12-24T10:00:00Z")).applied(), "the order is given");

        assertEquals("after 2a", rowOf(sprintRow("28r"), "release").path("releaseState").asText(), "an OPEN order does not publish 2a");
    }
}
