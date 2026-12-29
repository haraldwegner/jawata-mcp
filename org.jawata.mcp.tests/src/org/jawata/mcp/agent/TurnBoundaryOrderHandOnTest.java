package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.learn.Order;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The engine hands his waiting order to main at the turn boundary, the one place that decides what an idle chat is told next (28i R1.1 B2
 * cut, step E6, D25): when a turn has ended the oldest order that was not handed on is handed on, in the order's own words, and the mode adds
 * its sentence. An order he withdrew is never handed on. An order to release he gave with "Release…" is open at once, as his typed word
 * opens it, and is told to main by the same hand-on; one he typed needs none, his message carries it.
 */
class TurnBoundaryOrderHandOnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private static PrincipalSession inSingle(String id) {
        return new PrincipalSession(id, "/w", false);
    }

    private static PrincipalSession inTeam(String id) {
        PrincipalSession session = new PrincipalSession(id, "/w", false);
        session.setMode(Channel.HOST, Mode.TEAM);
        return session;
    }

    /** A boundary over the record with no step of any plan pending. */
    private static TurnBoundary idleOver(ProjectRecord record) {
        return new TurnBoundary(session -> List.of(), new AttemptLedger(), session -> false, session -> Optional.empty(), () -> record);
    }

    private static ObjectNode order(String kind, String subject) {
        return JSON.createObjectNode().put("kind", kind).put("subject", subject);
    }

    @Test
    @DisplayName("when a turn has ended, his waiting order is handed on: main is told the order's number and words, in Single to work it itself, and the order is in work")
    void aWaitingOrderIsHandedOnWhenATurnHasEnded() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        TurnBoundary boundary = idleOver(record);
        PrincipalSession session = inSingle("hand-1");

        String standsBefore = boundary.openingOf(session).standing().name();
        Order.State afterTheLook = record.orders().get(0).state();
        TurnBoundary.Verdict verdict = boundary.atTurnEnd(session);
        TurnBoundary.Verdict next = boundary.atTurnEnd(session);

        assertAll(
            () -> assertEquals("ORDER", standsBefore, "an idle chat is told next: his order"),
            () -> assertEquals(Order.State.WAITING, afterTheLook, "looking hands nothing on"),
            () -> assertEquals("HAND_ON", verdict.kind().name(), verdict.text()),
            () -> assertTrue(verdict.text().startsWith("[jawata] order o1, given by him in the Jawata Sprint Dashboard:"), verdict.text()),
            () -> assertTrue(verdict.text().contains(record.orders().get(0).words()), verdict.text()),
            () -> assertTrue(verdict.text().endsWith("The mode is Single: work this yourself, and hire only reviewers."), verdict.text()),
            () -> assertEquals(Order.State.OPEN, record.orders().get(0).state()),
            () -> assertEquals(TurnBoundary.Kind.FORWARD, next.kind(), "it is handed on once"));
    }

    @Test
    @DisplayName("in Team the sentence tells main to give the order to a project manager and names the order's number")
    void inTeamMainIsToldToHireAProjectManagerWithTheOrdersNumber() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("STARTUP_DOCUMENT", ""));

        TurnBoundary.Verdict verdict = idleOver(record).atTurnEnd(inTeam("hand-2"));

        assertAll(
            () -> assertEquals("HAND_ON", verdict.kind().name(), verdict.text()),
            () -> assertTrue(verdict.text().endsWith("The mode is Team: give this to your project manager, hiring one with order o1 named in its brief."),
                verdict.text()));
    }

    @Test
    @DisplayName("an order he withdrew while it waited is never handed on")
    void aWithdrawnOrderIsNeverHandedOn() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        record.command(Channel.HOST, "withdraw_order", JSON.createObjectNode().put("order", "o1"));
        TurnBoundary boundary = idleOver(record);
        PrincipalSession session = inSingle("hand-3");

        String stands = boundary.openingOf(session).standing().name();
        TurnBoundary.Verdict verdict = boundary.atTurnEnd(session);

        assertAll(
            () -> assertFalse("ORDER".equals(stands), "no order stands for an idle chat"),
            () -> assertEquals(TurnBoundary.Kind.FORWARD, verdict.kind(), verdict.text()),
            () -> assertEquals(Order.State.ENDED, record.orders().get(0).state()),
            () -> assertNull(record.orders().get(0).handedAt(), "it was never handed on"));
    }

    @Test
    @DisplayName("one order for work is in work at a time: while the first is in work a turn's end hands nothing on, and once its agent said it is done the next is handed on (28i-R11pm-8)")
    void oneOrderForWorkIsInWorkAtATime() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("STARTUP_DOCUMENT", ""));
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        TurnBoundary boundary = idleOver(record);
        PrincipalSession session = inSingle("hand-7");

        TurnBoundary.Verdict first = boundary.atTurnEnd(session);
        TurnBoundary.Verdict whileTheFirstIsInWork = boundary.atTurnEnd(session);
        String standsMeanwhile = boundary.openingOf(session).standing().name();
        Order.State secondMeanwhile = record.orders().get(1).state();
        boolean done = record.orderDone("o1").applied();
        TurnBoundary.Verdict afterItIsDone = boundary.atTurnEnd(session);

        assertAll(
            () -> assertTrue(first.text().startsWith("[jawata] order o1,"), first.text()),
            () -> assertEquals(TurnBoundary.Kind.FORWARD, whileTheFirstIsInWork.kind(), "the second order was put before main while the first was in work: "
                + whileTheFirstIsInWork.text()),
            () -> assertFalse("ORDER".equals(standsMeanwhile), "no order stands for the chat while one is in work"),
            () -> assertEquals(Order.State.WAITING, secondMeanwhile),
            () -> assertTrue(done, "the CONTROL: the first order's agent said it is done"),
            () -> assertTrue(afterItIsDone.text().startsWith("[jawata] order o2,"), afterItIsDone.kind() + " " + afterItIsDone.text()));
    }

    @Test
    @DisplayName("an order to release he gives with Release… is not held behind work in progress: main is told it at the next turn's end, as his typed word is not held either; a second order for work still waits")
    void aReleaseFromThePageIsNotHeldBehindWorkInProgress() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("STARTUP_DOCUMENT", ""));
        TurnBoundary boundary = idleOver(record);
        PrincipalSession session = inSingle("hand-8");
        TurnBoundary.Verdict work = boundary.atTurnEnd(session);
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        record.command(Channel.HOST, "give_order", order("RELEASE", "v4.6.42"));

        TurnBoundary.Verdict release = boundary.atTurnEnd(session);
        TurnBoundary.Verdict afterIt = boundary.atTurnEnd(session);

        assertAll(
            () -> assertTrue(work.text().startsWith("[jawata] order o1,"), "the CONTROL: the first order for work is in work: " + work.text()),
            () -> assertEquals("[jawata] order o3, given by him with Release… in the Jawata Sprint Dashboard:\nrelease v4.6.42", release.text()),
            () -> assertEquals(TurnBoundary.Kind.FORWARD, afterIt.kind(), "the second order for work was handed on while the first is in work: " + afterIt.text()),
            () -> assertEquals(Order.State.WAITING, record.orders().get(1).state()));
    }

    @Test
    @DisplayName("an order in work that he withdraws is ended with its reason and lets the next one through: the way out of an order nobody works any more (28i-R11pm-11)")
    void withdrawingAnOrderInWorkLetsTheNextThrough() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        TurnBoundary boundary = idleOver(record);
        PrincipalSession session = inSingle("hand-9");
        boundary.atTurnEnd(session);
        record.command(Channel.HOST, "give_order", order("STARTUP_DOCUMENT", ""));
        TurnBoundary.Verdict held = boundary.atTurnEnd(session);

        boolean withdrawn = record.command(Channel.HOST, "withdraw_order", JSON.createObjectNode().put("order", "o1")).path("ok").asBoolean();
        TurnBoundary.Verdict next = boundary.atTurnEnd(session);
        String doneAfterwards = record.orderDone("o1").reason();

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.FORWARD, held.kind(), "the CONTROL: the second order waits behind the first"),
            () -> assertTrue(withdrawn, "he could not withdraw the order in work"),
            () -> assertEquals(Order.State.ENDED, record.orders().get(0).state()),
            () -> assertEquals("withdrawn by him while it was in work", record.orders().get(0).reason()),
            () -> assertTrue(next.text().startsWith("[jawata] order o2,"), next.kind() + " " + next.text()),
            () -> assertEquals("order o1 is ended: order_done ends an order that is in work", doneAfterwards, "its agent cannot call a withdrawn order done"));
    }

    @Test
    @DisplayName("his order comes before the run's own step: the turn's end hands the order on first, and the next end resumes the step")
    void hisOrderComesBeforeTheRunsOwnStep() {
        ProjectRecord record = ResumableRunFixture.oneStage(scratch, true);
        record.command(Channel.HOST, "give_order", order("STARTUP_DOCUMENT", ""));
        TurnBoundary boundary = new TurnBoundary(session -> List.of(new StepLedger.Pending("plan-1", 0, "compile_workspace")), new AttemptLedger(),
            session -> false, session -> Optional.empty(), () -> record);
        PrincipalSession session = ResumableRunFixture.startRun(inSingle("hand-4"));

        TurnBoundary.Verdict first = boundary.atTurnEnd(session);
        TurnBoundary.Verdict second = boundary.atTurnEnd(session);

        assertAll(
            () -> assertEquals("HAND_ON", first.kind().name(), first.text()),
            () -> assertEquals(TurnBoundary.Kind.RESUME, second.kind(), second.text()));
    }

    @Test
    @DisplayName("Release… given as an order opens the order to release at once, as his typed word does, and the hand-on tells main the release word; a typed word needs no hand-on")
    void releaseGivenAsAnOrderIsToldToMainByTheHandOn() {
        ProjectRecord fromThePage = ProjectRecord.inMemory();
        ProjectRecord typed = ProjectRecord.inMemory();
        fromThePage.command(Channel.HOST, "give_order", order("RELEASE", "v4.6.42"));
        typed.openReleaseOrder(Channel.HOST, "v4.6.42", ReleaseOrder.How.TYPED_WORD, Instant.parse("2026-12-16T08:00:00Z"));
        ReleaseOrder.State openedAtOnce = fromThePage.releaseOrder().orElseThrow().state();

        TurnBoundary.Verdict verdict = idleOver(fromThePage).atTurnEnd(inTeam("hand-5"));
        TurnBoundary.Verdict again = idleOver(fromThePage).atTurnEnd(inTeam("hand-5"));
        TurnBoundary.Verdict ofTheTypedWord = idleOver(typed).atTurnEnd(inTeam("hand-6"));

        assertAll(
            () -> assertEquals(ReleaseOrder.State.OPEN, openedAtOnce, "open at once, before any hand-on"),
            () -> assertEquals("HAND_ON", verdict.kind().name(), verdict.text()),
            () -> assertEquals("[jawata] order o1, given by him with Release… in the Jawata Sprint Dashboard:\nrelease v4.6.42", verdict.text()),
            () -> assertNotNull(fromThePage.orders().get(0).handedAt()),
            () -> assertEquals(ReleaseOrder.State.OPEN, fromThePage.releaseOrder().orElseThrow().state(), "the hand-on changes nothing of the release order"),
            () -> assertEquals(TurnBoundary.Kind.FORWARD, again.kind(), "it is told once"),
            () -> assertEquals(TurnBoundary.Kind.FORWARD, ofTheTypedWord.kind(), "his typed word reached main as his message"),
            () -> assertEquals(typed.releaseOrder(), fromThePage.releaseOrder().map(order -> new ReleaseOrder(order.sprint(), order.stage(),
                order.releaseStage(), Instant.parse("2026-12-16T08:00:00Z"), ReleaseOrder.How.TYPED_WORD, order.state())),
                "but for how and when it was given, the order to release is the one his typed word opens"));
    }
}
