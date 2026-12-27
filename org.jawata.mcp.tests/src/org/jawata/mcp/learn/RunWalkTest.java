package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.2 arch-6: one walk of the record decides where the run stops and where it ends. These cases pin the walk's answer on a
 * release row, on a release a used order lets past, and on the last marked stage with work.
 */
class RunWalkTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Finds the release row of the given sprint and stage in the snapshot's releases, failing when there is none. */
    private static JsonNode releaseRow(JsonNode snapshot, String sprint, String stage) {
        for (JsonNode row : snapshot.path("releases")) {
            if (sprint.equals(row.path("sprint").asText()) && stage.equals(row.path("stage").asText())) {
                return row;
            }
        }
        throw new AssertionError("no release row for " + sprint + " " + stage);
    }

    /** The row's runStopsHere, failing when the key is absent. */
    private static boolean stops(JsonNode row) {
        assertTrue(row.has("runStopsHere"), "the release row has no runStopsHere: " + row);
        return row.path("runStopsHere").asBoolean();
    }

    /** Every stage row of the snapshot, over all its sprints. */
    private static List<JsonNode> allStageRows(JsonNode snapshot) {
        List<JsonNode> rows = new ArrayList<>();
        for (JsonNode shown : snapshot.path("sprints")) {
            for (JsonNode row : shown.path("stages")) {
                rows.add(row);
            }
        }
        return rows;
    }

    /** Finds the stage row of the given sprint and stage in the snapshot's sprints, failing when there is none. */
    private static JsonNode stageRow(JsonNode snapshot, String sprint, String stage) {
        for (JsonNode shown : snapshot.path("sprints")) {
            if (!sprint.equals(shown.path("name").asText())) {
                continue;
            }
            for (JsonNode row : shown.path("stages")) {
                if (stage.equals(row.path("id").asText())) {
                    return row;
                }
            }
        }
        throw new AssertionError("no stage row for " + sprint + " " + stage);
    }

    /** The stage row's runEndsHere, failing when the key is absent. */
    private static boolean ends(JsonNode row) {
        assertTrue(row.has("runEndsHere"), "the stage row has no runEndsHere: " + row);
        return row.path("runEndsHere").asBoolean();
    }

    /** A plan of two checks, both passed, attached to a stage makes the stage closed. */
    private static PlanId closedPlan(ProjectRecord record, String name) {
        var chain = new ArrayList<PlannedStep>();
        for (int step = 0; step < 2; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", MAPPER.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", MAPPER.createObjectNode(), 0, true));
        }
        return plan;
    }

    @Test
    @DisplayName("stage 2a gets a release that was never given and 2b is marked: the release row of 2a says the run stops there")
    void unGivenReleaseBeforeAMarkStops() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28p");
        sprint.addStage("2a", "", "2a", "from the plan", "", true, "the person sees the page");
        sprint.addStage("2b", "2a", "2b", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "2b");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28p", "2a")));
    }

    @Test
    @DisplayName("a release whose order was used before the run began lets the run past: its row says no stop and the next not-given release row says stop")
    void usedReleaseLetsTheRunPast() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28s");
        sprint.addStage("RB1", "", "RB1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("RB2", "RB1", "RB2", "from the plan", "", true, "the person sees the page");
        sprint.addStage("RB3", "RB2", "RB3", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "RB3");
        record.restoreGivenOrders(List.of(new ReleaseOrder("28s", "RB1", "", Instant.parse("2026-12-24T10:00:00Z"),
            ReleaseOrder.How.TYPED_WORD, ReleaseOrder.State.USED)));

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertFalse(stops(releaseRow(snapshot, "28s", "RB1")));
        assertTrue(stops(releaseRow(snapshot, "28s", "RB2")));
    }

    @Test
    @DisplayName("a release whose order is only given keeps the run stopped on its row")
    void givenOnlyReleaseKeepsTheStop() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28t");
        sprint.addStage("RC1", "", "RC1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("RC2", "RC1", "RC2", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "RC2");
        record.restoreGivenOrders(List.of(new ReleaseOrder("28t", "RC1", "", Instant.parse("2026-12-24T10:00:00Z"),
            ReleaseOrder.How.TYPED_WORD, ReleaseOrder.State.OPEN)));

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28t", "RC1")));
    }

    @Test
    @DisplayName("with no marked stage anywhere no row says the run stops or ends, although a release is not given")
    void noMarkNoStopNoEnd() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28u");
        sprint.addStage("UD1", "", "UD1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("UD2", "UD1", "UD2", "from the plan", "", false, "");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertFalse(stops(releaseRow(snapshot, "28u", "UD1")));
        for (JsonNode row : allStageRows(snapshot)) {
            assertFalse(ends(row), "a stage row says run ends here with no marked stage: " + row);
        }
    }

    @Test
    @DisplayName("two marked stages in one sprint with the later closed: the run ends on the earlier one only")
    void endsOnTheLastMarkedStageWithWork() {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.systemUTC());
        ProjectRecord.Sprint sprint = record.addSprint("28q");
        sprint.addStage("E1", "", "E1", "from the plan", "", false, "");
        sprint.addStage("E2", "E1", "E2", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "E1");
        sprint.mark(Channel.HOST, "E2");
        record.attach(closedPlan(record, "work e2"), "28q", "E2");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(ends(stageRow(snapshot, "28q", "E1")));
        assertFalse(ends(stageRow(snapshot, "28q", "E2")));
    }
}
