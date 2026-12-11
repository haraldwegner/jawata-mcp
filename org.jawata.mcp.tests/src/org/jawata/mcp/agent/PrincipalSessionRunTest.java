package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.jawata.mcp.learn.Run;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The run of the chat (sprint 28i, 1.5 (b1)): the session holds the chat's current run, started by the host command and owned by the
 * session's id.
 */
class PrincipalSessionRunTest {

    @Test
    @DisplayName("a new session has no run")
    void aNewSessionHasNoRun() {
        PrincipalSession session = new PrincipalSession("run-a", "/w", false);

        assertNull(session.run());
    }

    @Test
    @DisplayName("startRun returns a run owned by the session id, and run() returns that same object")
    void startRunReturnsARunOwnedByTheSession() {
        PrincipalSession session = new PrincipalSession("run-b", "/w", false);

        Run started = session.startRun();

        assertAll(
            () -> assertEquals("run-b", started.ownerChatId()),
            () -> assertSame(started, session.run()));
    }

    @Test
    @DisplayName("a second startRun replaces the run with a fresh, unpaused one; a pause on the first does not carry over")
    void aSecondStartRunReplacesTheRun() {
        PrincipalSession session = new PrincipalSession("run-c", "/w", false);
        Run first = session.startRun();
        first.pause();

        Run second = session.startRun();

        assertAll(
            () -> assertNotSame(first, second),
            () -> assertSame(second, session.run()),
            () -> assertFalse(second.paused(), "the pause of the first run carried over"),
            () -> assertEquals("run-c", second.ownerChatId()));
    }

    @Test
    @DisplayName("endRun clears the run")
    void endRunClearsTheRun() {
        PrincipalSession session = new PrincipalSession("run-d", "/w", false);
        session.startRun();

        session.endRun();

        assertNull(session.run());
    }

    @Test
    @DisplayName("the run the session holds is the same object across three reads")
    void theRunIsTheSameObjectAcrossReads() {
        PrincipalSession session = new PrincipalSession("run-e", "/w", false);
        Run started = session.startRun();

        Run one = session.run();
        Run two = session.run();
        Run three = session.run();

        assertAll(
            () -> assertSame(started, one),
            () -> assertSame(one, two),
            () -> assertSame(two, three));
    }
}
