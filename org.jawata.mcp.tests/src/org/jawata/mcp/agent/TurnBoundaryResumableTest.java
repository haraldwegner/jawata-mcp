package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A pending step is resumed only while the project record says the run can go on (sprint 28i, 1.5 (b2)): a run is started on the session,
 * it is not paused, and a marked stage up to the next unreleased release stage has work. The autonomy flag no longer decides.
 */
class TurnBoundaryResumableTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    /** A session the person has set to Team: Team alone does not resume, so a test that expects no resumption shows that the run decides. */
    private static PrincipalSession granted(String id) {
        PrincipalSession session = new PrincipalSession(id, "/w", false);
        session.setMode(Channel.HOST, org.jawata.mcp.execution.Mode.TEAM);
        return session;
    }

    private static PrincipalSession plain(String id) {
        return new PrincipalSession(id, "/w", false);
    }

    private static TurnBoundary boundary(Supplier<ProjectRecord> record) {
        StepLedger onePending = session -> List.of(new StepLedger.Pending("plan-1", 0, "compile_workspace"));
        return new TurnBoundary(onePending, new AttemptLedger(), session -> false, session -> Optional.empty(), record);
    }

    @Test
    @DisplayName("no run started on the session: a pending step is reported, even with a marked stage with work and the mode Team")
    void noRunIsNotResumed() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, true);

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(granted("res-1"));

        assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text());
    }

    @Test
    @DisplayName("a started run and a marked stage with work: the pending step is resumed, in the mode Single")
    void aStartedRunWithMarkedWorkIsResumed() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, true);
        PrincipalSession session = plain("res-2");
        session.startRun();

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(session);

        assertEquals(TurnBoundary.Kind.RESUME, verdict.kind(), verdict.text());
    }

    @Test
    @DisplayName("a started run and no marked stage: no resumption outside the marks")
    void noMarkIsNotResumed() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, false);
        PrincipalSession session = granted("res-3");
        session.startRun();

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(session);

        assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text());
    }

    @Test
    @DisplayName("a paused run with marked work is not resumed, and after resume it is")
    void aPausedRunIsNotResumed() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, true);
        PrincipalSession session = granted("res-4");
        TurnBoundary boundary = boundary(() -> record);
        session.startRun().pause();

        TurnBoundary.Verdict paused = boundary.atTurnEnd(session);
        session.run().resume();
        TurnBoundary.Verdict resumed = boundary.atTurnEnd(session);

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, paused.kind(), paused.text()),
            () -> assertEquals(TurnBoundary.Kind.RESUME, resumed.kind(), resumed.text()));
    }

    @Test
    @DisplayName("the Team mode alone does not resume: no run and no mark")
    void teamModeAloneDoesNotResume() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, false);
        PrincipalSession session = plain("res-5");
        session.setMode(Channel.HOST, org.jawata.mcp.execution.Mode.TEAM);

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(session);

        assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text());
    }

    @Test
    @DisplayName("a stage marked while the run is going joins it at the next end of turn")
    void aStageMarkedDuringTheRunJoinsIt() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, false);
        PrincipalSession session = plain("res-6");
        session.startRun();
        TurnBoundary boundary = boundary(() -> record);

        TurnBoundary.Verdict before = boundary.atTurnEnd(session);
        record.sprint("28j").orElseThrow().mark(Channel.HOST, "1");
        TurnBoundary.Verdict after = boundary.atTurnEnd(session);

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, before.kind(), before.text()),
            () -> assertEquals(TurnBoundary.Kind.RESUME, after.kind(), after.text()));
    }

    @Test
    @DisplayName("a marked stage after an unreleased release stage is not resumed: the run stops before the release row")
    void theRunStopsBeforeTheReleaseRow() {
        ProjectRecord record = ResumableRunFixture.emptyRecord(scratch);
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("S", "", "S", "from the plan", "", true, "the person sees the page");
        sprint.addStage("T", "S", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        org.jawata.mcp.learn.ApprovedPlan.heldBy(sprint, scratch);
        PlanId planS = ResumableRunFixture.planOf(record, "work S", 2);
        record.attach(planS, "28j", "S");
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(planS, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        record.attach(ResumableRunFixture.planOf(record, "work T", 2), "28j", "T");
        PrincipalSession session = granted("res-7");
        session.startRun();

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(session);

        assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text());
    }

    /** Sprint 28j: stage S gets a release, is finished and unmarked; stage T after it is marked and has work. */
    private ProjectRecord aReleaseBeforeMarkedWork() {
        ProjectRecord record = ResumableRunFixture.emptyRecord(scratch);
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("S", "", "S", "from the plan", "", true, "the person sees the page");
        sprint.addStage("T", "S", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        org.jawata.mcp.learn.ApprovedPlan.heldBy(sprint, scratch);
        PlanId planS = ResumableRunFixture.planOf(record, "work S", 2);
        record.attach(planS, "28j", "S");
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(planS, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        record.attach(ResumableRunFixture.planOf(record, "work T", 2), "28j", "T");
        return record;
    }

    private static final String NAMED = "The turn ended with step 0 of plan plan-1 (its gate is compile_workspace) still open. ";

    @Test
    @DisplayName("a run with no release order before a marked stage with work: the report says what waits for the person, not the mode")
    void aRunWithNoOrderReportsTheReleaseThatWaits() {
        ProjectRecord record = aReleaseBeforeMarkedWork();
        PrincipalSession session = plain("res-9");
        session.startRun();

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(session);

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text()),
            () -> assertEquals(NAMED + "The run does not go on by itself: 28j S waits for your release."
                + " Tell it to go on, or answer what waits for you.", verdict.text()),
            () -> assertFalse(verdict.text().contains("The mode is Single"), verdict.text()));
    }

    @Test
    @DisplayName("a run and a release used after the run began: the report says it waits for the person's Run or go on")
    void aReleasePublishedAfterTheRunBeganWaitsForTheRunOrGoOn() {
        ProjectRecord record = aReleaseBeforeMarkedWork();
        PrincipalSession session = plain("res-10");
        session.startRun();
        record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now());
        boolean used = record.useReleaseOrder();

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(session);

        assertAll(
            () -> assertTrue(used, "the order was not used"),
            () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text()),
            () -> assertEquals(NAMED + "The run does not go on by itself: 28j S is published; it waits for your Run or go on."
                + " Tell it to go on, or answer what waits for you.", verdict.text()));
    }

    @Test
    @DisplayName("a session with no run keeps the Single sentence, whatever the record says")
    void noRunKeepsTheSingleSentenceForASingleSession() {
        ProjectRecord record = aReleaseBeforeMarkedWork();

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(plain("res-11"));

        assertEquals(NAMED + "The mode is Single, so the agent does not go on by itself: tell it to go on, or switch the mode to Team.",
            verdict.text());
    }

    @Test
    @DisplayName("a Team session with no run is not told the mode is Single: it gets the record's reason in the with-run form")
    void noRunInTeamModeGivesTheRecordsReason() {
        ProjectRecord record = aReleaseBeforeMarkedWork();

        TurnBoundary.Verdict verdict = boundary(() -> record).atTurnEnd(granted("res-13"));

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text()),
            () -> assertEquals(NAMED + "The run does not go on by itself: no run is started. Tell it to go on, or answer what waits for you.",
                verdict.text()),
            () -> assertFalse(verdict.text().contains("The mode is Single"), verdict.text()));
    }

    @Test
    @DisplayName("a Team session with no run and no project record supplied: the reason is 'no project record', not the Single sentence")
    void noRunInTeamModeAndNoRecordGivesNoProjectRecord() {
        TurnBoundary.Verdict verdict = boundary(() -> null).atTurnEnd(granted("res-14"));

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text()),
            () -> assertEquals(NAMED + "The run does not go on by itself: no project record. Tell it to go on, or answer what waits for you.",
                verdict.text()),
            () -> assertFalse(verdict.text().contains("The mode is Single"), verdict.text()));
    }

    @Test
    @DisplayName("a session with a run keeps the with-run form in the mode Team as in the mode Single")
    void aRunKeepsTheWithRunFormInBothModes() {
        ProjectRecord record = aReleaseBeforeMarkedWork();
        PrincipalSession team = granted("res-15a");
        team.startRun();
        PrincipalSession single = plain("res-15b");
        single.startRun();
        String expected = NAMED + "The run does not go on by itself: 28j S waits for your release. Tell it to go on, or answer what waits for you.";

        TurnBoundary.Verdict inTeam = boundary(() -> record).atTurnEnd(team);
        TurnBoundary.Verdict inSingle = boundary(() -> record).atTurnEnd(single);

        assertAll(
            () -> assertEquals(expected, inTeam.text()),
            () -> assertEquals(expected, inSingle.text()));
    }

    @Test
    @DisplayName("a paused run reports that the run is paused, and a run with no project record that there is no record")
    void aPausedRunAndNoRecordGiveTheirOwnReason() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, true);
        PrincipalSession paused = plain("res-12a");
        paused.startRun().pause();
        PrincipalSession noRecord = plain("res-12b");
        noRecord.startRun();

        TurnBoundary.Verdict whenPaused = boundary(() -> record).atTurnEnd(paused);
        TurnBoundary.Verdict whenNoRecord = boundary(() -> null).atTurnEnd(noRecord);

        assertAll(
            () -> assertEquals(NAMED + "The run does not go on by itself: the run is paused. Tell it to go on, or answer what waits for you.",
                whenPaused.text()),
            () -> assertEquals(NAMED + "The run does not go on by itself: no project record. Tell it to go on, or answer what waits for you.",
                whenNoRecord.text()));
    }

    @Test
    @DisplayName("a boundary built with a null supplier, or a supplier answering null, does not resume even with a run and autonomy on")
    void noRecordIsNotResumed() {
        PrincipalSession nullSupplier = granted("res-8a");
        nullSupplier.startRun();
        PrincipalSession nullAnswer = granted("res-8b");
        nullAnswer.startRun();

        TurnBoundary.Verdict withNullSupplier = boundary(null).atTurnEnd(nullSupplier);
        TurnBoundary.Verdict withNullAnswer = boundary(() -> null).atTurnEnd(nullAnswer);

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, withNullSupplier.kind(), withNullSupplier.text()),
            () -> assertEquals(TurnBoundary.Kind.REPORT, withNullAnswer.kind(), withNullAnswer.text()));
    }

    @Test
    @DisplayName("a hire of the session's own runs: the pending step is forwarded, and no report saying no run is started is written")
    void aHireOfTheSessionsOwnRunsForwardsWithoutAReport() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, false);
        StepLedger onePending = session -> List.of(new StepLedger.Pending("plan-1", 0, "compile_workspace"));
        TurnBoundary hireRuns = new TurnBoundary(onePending, new AttemptLedger(), session -> true, session -> Optional.empty(), () -> record);

        TurnBoundary.Verdict verdict = hireRuns.atTurnEnd(granted("res-16t"));

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.FORWARD, verdict.kind(), verdict.text()),
            () -> assertFalse(verdict.text().contains("no run is started"), verdict.text()));
    }

    @Test
    @DisplayName("a report for a plan is written once: the next end of turn for the same plan is forwarded, and another plan reports again")
    void aReportForAPlanIsWrittenOnce() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, false);
        java.util.concurrent.atomic.AtomicReference<String> plan = new java.util.concurrent.atomic.AtomicReference<>("plan-1");
        StepLedger steps = session -> List.of(new StepLedger.Pending(plan.get(), 0, "compile_workspace"));
        TurnBoundary boundary = new TurnBoundary(steps, new AttemptLedger(), session -> false, session -> Optional.empty(), () -> record);
        PrincipalSession session = granted("res-17t");

        TurnBoundary.Verdict first = boundary.atTurnEnd(session);
        TurnBoundary.Verdict second = boundary.atTurnEnd(session);
        plan.set("plan-2");
        TurnBoundary.Verdict other = boundary.atTurnEnd(session);

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, first.kind(), first.text()),
            () -> assertEquals(TurnBoundary.Kind.FORWARD, second.kind(), second.text()),
            () -> assertEquals(TurnBoundary.Kind.REPORT, other.kind(), other.text()));
    }

    @Test
    @DisplayName("fix-turnline round 2 (t1): with autonomy off a plan whose hire runs still gets the Single report, with its wording")
    void autonomyOffKeepsTheSingleReportWhileAHireRuns() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, true);
        StepLedger onePending = session -> List.of(new StepLedger.Pending("plan-1", 0, "compile_workspace"));
        TurnBoundary boundary = new TurnBoundary(onePending, new AttemptLedger(), session -> true, session -> Optional.empty(), () -> record);

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(plain("res-t1"));

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text()),
            () -> assertTrue(verdict.text().contains("still open"), verdict.text()),
            () -> assertTrue(verdict.text().contains("The mode is Single"), verdict.text()));
    }

    @Test
    @DisplayName("fix-turnline round 2 (t2): with autonomy off the same stopped plan is reported again at the next end of turn, not forwarded")
    void autonomyOffReportsTheSamePlanAgain() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, true);
        StepLedger onePending = session -> List.of(new StepLedger.Pending("plan-1", 0, "compile_workspace"));
        TurnBoundary boundary = new TurnBoundary(onePending, new AttemptLedger(), session -> false, session -> Optional.empty(), () -> record);
        PrincipalSession session = plain("res-t2");

        TurnBoundary.Verdict first = boundary.atTurnEnd(session);
        TurnBoundary.Verdict second = boundary.atTurnEnd(session);

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, first.kind(), first.text()),
            () -> assertEquals(TurnBoundary.Kind.REPORT, second.kind(), second.text()));
    }
}
