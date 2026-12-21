package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 C2c G6 (design 5.4 and 6): a sprint keeps, per progress row and for the whole, when its total of steps last changed and by how many;
 * every save of the record notes it, and the snapshot says it in {@code changedAt}, {@code changedBy} and {@code said}.
 */
class SprintTotalsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-12-20T10:15:30Z");
    private static final Instant T1 = Instant.parse("2026-12-21T08:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-24T08:00:00Z");

    /** A clock the test moves on, in the zone it is given. */
    private static final class Moving extends Clock {
        private Instant now;
        private final ZoneId zone;

        Moving(Instant now, ZoneId zone) {
            this.now = now;
            this.zone = zone;
        }

        void moveTo(Instant at) {
            now = at;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId other) {
            return new Moving(now, other);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TempDir
    java.nio.file.Path planFolder;

    private final Moving clock = new Moving(T0, ZoneOffset.UTC);
    private final PlanLedger ledger = new PlanLedger();
    private final ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), clock);

    /** How many plans the test opened: the ledger refuses a second open plan of the same name. */
    private int plans;

    private PlanId planWithChecks(int checks, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < checks; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("plan " + (++plans), "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /** Sprint 28p with the deliverables given, its plan approved. */
    private Sprint sprint(String... deliverables) {
        Sprint sprint = record.addSprint("28p");
        sprint.holdDeliverables(List.of(deliverables));
        ApprovedPlan.heldBy(sprint, planFolder);
        return sprint;
    }

    /** A stage that serves {@code deliverable} with one plan of {@code checks} checks, {@code passed} of them passed, hung under it. */
    private void stage(Sprint sprint, String id, String deliverable, String checkpoint, int checks, int passed) {
        sprint.addStage(id, "", "stage " + id, "from the plan", checkpoint, false, "");
        assertTrue(sprint.placeStage(id, null, deliverable, null).applied());
        assertTrue(record.attach(planWithChecks(checks, passed), sprint.name(), id));
    }

    private JsonNode snapshotOf28p() {
        for (JsonNode sprint : ProjectSnapshot.of(record).get("sprints")) {
            if ("28p".equals(sprint.get("name").asText())) {
                return sprint;
            }
        }
        throw new AssertionError("sprint 28p is not in the snapshot");
    }

    /** The row of the deliverable {@code name} in the snapshot. */
    private JsonNode deliverableRow(String name) {
        for (JsonNode row : snapshotOf28p().get("progress")) {
            if ("deliverable".equals(row.get("row").asText()) && name.equals(row.get("name").asText())) {
                return row;
            }
        }
        throw new AssertionError("no row of the deliverable " + name + " in " + snapshotOf28p().get("progress"));
    }

    private List<CommandEntry> stepsChanged() {
        return record.history().stream().filter(entry -> entry.name().equals("steps_changed")).toList();
    }

    @Test
    @DisplayName("(1) a plan of 3 checks entered under a stage of deliverable D gives D and the whole changedBy 3, the clock's instant and \"3 added on <date>\"")
    void aPlanEnteredUnderAStageIsNotedOnItsRowAndTheWhole() {
        Sprint sprint = sprint("D");
        stage(sprint, "S1", "D", "", 3, 2);
        record.run(Channel.HOST);

        JsonNode row = deliverableRow("D");
        JsonNode whole = snapshotOf28p().get("whole");

        assertAll(
            () -> assertEquals(3, row.get("changedBy").asInt(), row.toString()),
            () -> assertEquals(T0.toString(), row.get("changedAt").asText(), row.toString()),
            () -> assertEquals("2 of 3 steps; 3 added on 2026-12-20", row.get("said").asText(), row.toString()),
            () -> assertEquals(3, whole.get("changedBy").asInt(), whole.toString()),
            () -> assertEquals(T0.toString(), whole.get("changedAt").asText(), whole.toString()),
            () -> assertEquals("2 of 3 steps; 3 added on 2026-12-20", whole.get("said").asText(), whole.toString()));
    }

    @Test
    @DisplayName("(2) the stage that holds the 3 checks removed gives D and the whole total 0, changedBy -3 and \"3 taken away on <date>\"")
    void aRemovedStageIsNotedAsTakenAway() {
        Sprint sprint = sprint("D");
        stage(sprint, "S1", "D", "", 3, 2);
        clock.moveTo(T1);

        assertTrue(sprint.removeStage(Channel.HOST, "S1").applied());

        JsonNode row = deliverableRow("D");
        JsonNode whole = snapshotOf28p().get("whole");
        assertAll(
            () -> assertEquals(0, row.get("total").asInt(), row.toString()),
            () -> assertEquals(-3, row.get("changedBy").asInt(), row.toString()),
            () -> assertEquals(T1.toString(), row.get("changedAt").asText(), row.toString()),
            () -> assertEquals("no steps yet; 3 taken away on 2026-12-21", row.get("said").asText(), row.toString()),
            () -> assertEquals(-3, whole.get("changedBy").asInt(), whole.toString()),
            () -> assertEquals(T1.toString(), whole.get("changedAt").asText(), whole.toString()),
            () -> assertEquals("no steps yet; 3 taken away on 2026-12-21", whole.get("said").asText(), whole.toString()));
    }

    @Test
    @DisplayName("(3) a stage moved between two deliverable rows leaves the whole's changedBy and changedAt as they were, and each row changes by the stage's steps")
    void aStageMovedBetweenRowsLeavesTheWhole() {
        Sprint sprint = sprint("D", "E");
        stage(sprint, "S1", "D", "", 3, 2);
        clock.moveTo(T1);

        assertTrue(sprint.placeStage("S1", null, "E", null).applied());

        JsonNode from = deliverableRow("D");
        JsonNode to = deliverableRow("E");
        JsonNode whole = snapshotOf28p().get("whole");
        assertAll(
            () -> assertEquals(-3, from.get("changedBy").asInt(), from.toString()),
            () -> assertEquals(T1.toString(), from.get("changedAt").asText(), from.toString()),
            () -> assertEquals("no steps yet; 3 taken away on 2026-12-21", from.get("said").asText(), from.toString()),
            () -> assertEquals(3, to.get("changedBy").asInt(), to.toString()),
            () -> assertEquals(T1.toString(), to.get("changedAt").asText(), to.toString()),
            () -> assertEquals("2 of 3 steps; 3 added on 2026-12-21", to.get("said").asText(), to.toString()),
            () -> assertEquals(3, whole.get("changedBy").asInt(), whole.toString()),
            () -> assertEquals(T0.toString(), whole.get("changedAt").asText(), whole.toString()),
            () -> assertEquals("2 of 3 steps; 3 added on 2026-12-20", whole.get("said").asText(), whole.toString()));
    }

    @Test
    @DisplayName("(4) after 201 further commands that change no total, the row's said still names the change although the history dropped its entry")
    void saidStillNamesTheChangeWhenTheHistoryIsTrimmed() {
        Sprint sprint = sprint("D");
        stage(sprint, "S1", "D", "", 3, 2);
        assertFalse(stepsChanged().isEmpty(), "the change is in the history first");
        clock.moveTo(T2);

        for (int command = 0; command < 201; command++) {
            assertTrue(record.run(Channel.HOST).applied());
        }

        JsonNode row = deliverableRow("D");
        assertAll(
            () -> assertEquals(200, record.history().size()),
            () -> assertTrue(stepsChanged().isEmpty(), "the history dropped the entry"),
            () -> assertEquals("2 of 3 steps; 3 added on 2026-12-20", row.get("said").asText(), row.toString()),
            () -> assertEquals(T0.toString(), row.get("changedAt").asText(), row.toString()),
            () -> assertEquals(3, row.get("changedBy").asInt(), row.toString()));
    }

    @Test
    @DisplayName("(5) one steps_changed entry per changed row in the save that noticed it, channel engine, with sprint, row, from and to; a save that changes no total adds none")
    void oneEntryPerChangedRow() {
        Sprint sprint = sprint("D");
        stage(sprint, "S1", "D", "", 3, 2);

        List<CommandEntry> noted = stepsChanged();
        assertEquals(2, noted.size(), noted.toString());
        CommandEntry first = noted.get(0);
        CommandEntry last = noted.get(1);
        assertAll(
            () -> assertEquals("engine", first.channel()),
            () -> assertEquals("", first.hash()),
            () -> assertEquals(T0, first.at()),
            () -> assertEquals("28p", first.arguments().get("sprint").asText()),
            () -> assertEquals("deliverable:D", first.arguments().get("row").asText()),
            () -> assertEquals(0, first.arguments().get("from").asInt()),
            () -> assertEquals(3, first.arguments().get("to").asInt()),
            () -> assertEquals("engine", last.channel()),
            () -> assertEquals("28p", last.arguments().get("sprint").asText()),
            () -> assertEquals("whole", last.arguments().get("row").asText(), "the whole comes last"),
            () -> assertEquals(0, last.arguments().get("from").asInt()),
            () -> assertEquals(3, last.arguments().get("to").asInt()));

        record.run(Channel.HOST);
        record.run(Channel.HOST);

        assertEquals(2, stepsChanged().size(), "saves that change no total add no entry");
    }

    @Test
    @DisplayName("(6) a row seen for the first time with total 0 shows changedAt and changedBy as JSON null and the plain said")
    void aRowFirstSeenWithNoStepsHasNothingToSay() {
        Sprint sprint = sprint("D", "E");
        stage(sprint, "S1", "D", "", 3, 2);
        record.run(Channel.HOST);

        JsonNode empty = deliverableRow("E");

        assertAll(
            () -> assertTrue(empty.has("changedAt") && empty.get("changedAt").isNull(), empty.toString()),
            () -> assertTrue(empty.has("changedBy") && empty.get("changedBy").isNull(), empty.toString()),
            () -> assertEquals("no steps yet", empty.get("said").asText(), empty.toString()),
            () -> assertEquals(2, stepsChanged().size(), "D and the whole only, E has no change"));
    }

    @Test
    @DisplayName("(7) noting a total reads no checkpoint heads: a stage with a checkpoint whose plans all passed is saved with a heads reader that fails inside the noting, and counts the checkpoint as a step")
    void notingReadsNoHeads() {
        record.readHeadsWith(repositories -> {
            boolean noting = StackWalker.getInstance().walk(frames -> frames.anyMatch(frame -> frame.getMethodName().equals("noteTotals")));
            if (noting) {
                throw new AssertionError("noting the totals asked the heads reader for " + repositories);
            }
            return "";
        });
        Sprint sprint = sprint("D");
        stage(sprint, "S1", "D", "C1", 3, 3);

        SprintProgress.Kept kept = sprint.totals().get("deliverable:D");

        assertNotNull(kept, "the row of D is kept");
        assertAll(
            () -> assertEquals(4, kept.total(), "the three checks and the checkpoint"),
            () -> assertEquals(3, kept.by(), "the checkpoint was noted as one step when the stage was placed, the plan's three checks after"),
            () -> assertEquals(T0, kept.changedAt()));
    }

    @Test
    @DisplayName("(8) the date is the day in the zone of the record's clock")
    void theDateIsInTheZoneOfTheClock() {
        Moving auckland = new Moving(Instant.parse("2026-12-20T20:00:00Z"), ZoneId.of("Pacific/Auckland"));
        PlanLedger own = new PlanLedger();
        ProjectRecord there = new ProjectRecord(own, own.getPlanRecordFile(), auckland);
        Sprint sprint = there.addSprint("28p");
        sprint.holdDeliverables(List.of("D"));
        ApprovedPlan.heldBy(sprint, planFolder);
        sprint.addStage("S1", "", "stage S1", "from the plan", "", false, "");
        sprint.placeStage("S1", null, "D", null);
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < 3; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        there.attach(own.openSprint("plan", "", chain), "28p", "S1");

        JsonNode row = null;
        for (JsonNode shown : ProjectSnapshot.of(there).get("sprints")) {
            if ("28p".equals(shown.get("name").asText())) {
                row = shown.get("progress").get(0);
            }
        }

        assertNotNull(row);
        assertEquals("0 of 3 steps; 3 added on 2026-12-21", row.get("said").asText(), row.toString());
    }
}
