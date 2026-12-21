package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Whether the run can go on (sprint 28i, 1.5 (b1)): the run is not paused, and some stage that is marked, lies at or before the first release
 * row without an order, and still has work. A stage has work when it is not finished, and a stage with no plans yet is not finished.
 */
class ProjectRecordResumableTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    /** A plan of {@code steps} checked steps entered into the ledger of the record, with {@code passed} of them passed. */
    private PlanId planOf(ProjectRecord record, String name, int steps, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        passSteps(record, plan, passed);
        return plan;
    }

    private void passSteps(ProjectRecord record, PlanId plan, int steps) {
        for (int step = 0; step < steps; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
    }

    private ProjectRecord record() {
        return ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
    }

    @Test
    @DisplayName("with no mark on any stage the run is not resumable, and neither is a null run or a record with no stage")
    void noResumptionOutsideTheMarks() {
        ProjectRecord empty = record();
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        sprint.addStage("2", "1", "Two", "from the plan", "", false, "");
        record.attach(planOf(record, "work one", 2, 0), "28j", "1");
        record.attach(planOf(record, "work two", 2, 1), "28j", "2");
        Run run = new Run();

        assertAll(
            () -> assertFalse(empty.whyTheRunStops(run).isEmpty(), "a record with no stage"),
            () -> assertFalse(record.whyTheRunStops(run).isEmpty(), "stages with work but no mark"),
            () -> assertFalse(record.whyTheRunStops(null).isEmpty(), "a null run"));
    }

    @Test
    @DisplayName("a null run is not resumable even with a marked stage that has work")
    void aNullRunIsNotResumable() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");
        record.attach(planOf(record, "work one", 2, 0), "28j", "1");

        assertFalse(record.whyTheRunStops(null).isEmpty());
    }

    @Test
    @DisplayName("two marked stages run in order after one run: finishing the first leaves the second, finishing both ends it")
    void twoMarkedStagesRunInOrder() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("A", "", "A", "from the plan", "", false, "");
        sprint.addStage("B", "A", "B", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "A");
        sprint.mark(Channel.HOST, "B");
        PlanId planA = planOf(record, "work A", 2, 0);
        PlanId planB = planOf(record, "work B", 2, 0);
        record.attach(planA, "28j", "A");
        record.attach(planB, "28j", "B");
        Run run = new Run();

        boolean both = record.whyTheRunStops(run).isEmpty();
        passSteps(record, planA, 2);
        boolean afterA = record.whyTheRunStops(run).isEmpty();
        passSteps(record, planB, 2);
        boolean afterB = record.whyTheRunStops(run).isEmpty();

        assertAll(
            () -> assertTrue(both, "both marked, both with work"),
            () -> assertTrue(afterA, "A finished, B still has work"),
            () -> assertFalse(afterB, "both finished"));
    }

    @Test
    @DisplayName("a stage marked during the run joins it: same record, same run object")
    void aStageMarkedDuringTheRunJoinsIt() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        record.attach(planOf(record, "work one", 2, 0), "28j", "1");
        Run run = new Run();

        boolean beforeTheMark = record.whyTheRunStops(run).isEmpty();
        sprint.mark(Channel.HOST, "1");
        boolean afterTheMark = record.whyTheRunStops(run).isEmpty();

        assertAll(
            () -> assertFalse(beforeTheMark, "nothing marked"),
            () -> assertTrue(afterTheMark, "marked during the run"));
    }

    @Test
    @DisplayName("a stage unmarked during the run ends the run after its current step")
    void anUnmarkedStageEndsTheRun() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("A", "", "A", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "A");
        record.attach(planOf(record, "work A", 2, 1), "28j", "A");
        Run run = new Run();

        boolean marked = record.whyTheRunStops(run).isEmpty();
        sprint.unmark(Channel.HOST, "A");
        boolean unmarked = record.whyTheRunStops(run).isEmpty();

        assertAll(
            () -> assertTrue(marked, "A marked with work"),
            () -> assertFalse(unmarked, "A unmarked"));
    }

    @Test
    @DisplayName("the run stops before a release row: a later marked stage counts only once the release of the finished stage before it is ordered")
    void theRunStopsBeforeAReleaseRow() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("S", "", "S", "from the plan", "", true, "the person sees the page");
        sprint.addStage("T", "S", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        record.attach(planOf(record, "work S", 2, 2), "28j", "S");
        record.attach(planOf(record, "work T", 2, 0), "28j", "T");
        Run run = new Run();

        boolean beforeTheOrder = record.whyTheRunStops(run).isEmpty();
        boolean ordered = record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied();
        boolean afterTheOrder = record.whyTheRunStops(run).isEmpty();

        assertAll(
            () -> assertFalse(beforeTheOrder, "S finished, unmarked, its release not ordered: T lies after the barrier"),
            () -> assertTrue(ordered, "the order was refused"),
            () -> assertFalse(afterTheOrder, "the order of S is only open, not used: the run stops at its release row (D7), T does not count"));
    }

    @Test
    @DisplayName("an ended release order bars the run at its release row again, and a new order for the same stage lifts the bar")
    void anEndedReleaseOrderBarsTheRunAtItsReleaseRowAgain() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        sprint.addStage("2", "1", "Two", "from the plan", "", true, "the person sees the page");
        sprint.addStage("3", "2", "Three", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");
        sprint.mark(Channel.HOST, "3");
        record.attach(planOf(record, "work one", 2, 2), "28j", "1");
        record.attach(planOf(record, "work three", 2, 0), "28j", "3");
        Run run = new Run();

        boolean beforeTheOrder = record.whyTheRunStops(run).isEmpty();
        boolean ordered = record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied();
        boolean pastTheRow = record.whyTheRunStops(run).isEmpty();
        boolean ended = record.endReleaseOrder("a red gate");
        boolean afterTheEnd = record.whyTheRunStops(run).isEmpty();
        boolean orderedAgain = record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied();
        boolean afterTheNewOrder = record.whyTheRunStops(run).isEmpty();

        assertAll(
            () -> assertFalse(beforeTheOrder, "stage 1 is finished and the release row of stage 2 has no order: stage 3 lies after the barrier"),
            () -> assertTrue(ordered, "his order was refused"),
            () -> assertFalse(pastTheRow, "the order of stage 2 is only open, not used: the run stops at its release row (D7), stage 3 does not count"),
            () -> assertTrue(ended, "the open order was not ended"),
            () -> assertFalse(afterTheEnd, "an ended order does not release stage 2: the run is barred at its row again"),
            () -> assertTrue(orderedAgain, "the new order for the same stage was refused"),
            () -> assertFalse(afterTheNewOrder, "the new order is again only open: the run still stops at the release row (D7)"));
    }

    @Test
    @DisplayName("the stage that gets the release and has no order counts itself when it is marked and has work")
    void theBarrierStageItselfCounts() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("S", "", "S", "from the plan", "", true, "the person sees the page");
        sprint.addStage("T", "S", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "S");
        record.attach(planOf(record, "work S", 2, 1), "28j", "S");
        record.attach(planOf(record, "work T", 2, 0), "28j", "T");

        assertTrue(record.whyTheRunStops(new Run()).isEmpty());
    }

    @Test
    @DisplayName("a paused run is not resumable even with marked work, and after resume it is")
    void aPausedRunIsNotResumable() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");
        record.attach(planOf(record, "work one", 2, 0), "28j", "1");
        Run run = new Run();

        run.pause();
        boolean paused = record.whyTheRunStops(run).isEmpty();
        run.resume();
        boolean resumed = record.whyTheRunStops(run).isEmpty();

        assertAll(
            () -> assertFalse(paused, "paused"),
            () -> assertTrue(resumed, "after resume"));
    }

    @Test
    @DisplayName("a marked stage with no plans yet has work")
    void aMarkedStageWithNoPlansHasWork() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        ApprovedPlan.heldBy(sprint, scratch);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");

        assertTrue(record.whyTheRunStops(new Run()).isEmpty());
    }
}
