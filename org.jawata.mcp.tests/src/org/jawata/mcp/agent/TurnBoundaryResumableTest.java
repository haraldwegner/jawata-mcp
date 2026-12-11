package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
