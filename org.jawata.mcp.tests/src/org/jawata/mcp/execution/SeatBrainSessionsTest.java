package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 28h z203: which earlier brain session a later hire of a seat continues. */
class SeatBrainSessionsTest {

    @Test
    @DisplayName("2f S6 Q2: the observer's session is remembered per issuer and seat and recalled; another seat or issuer recalls nothing, and a later remember replaces it")
    void aRememberedSessionIsRecalledPerIssuerAndSeat() {
        SeatBrainSessions sessions = new SeatBrainSessions(() -> 0L);
        sessions.remember("q2-chat", "observer", "observer-session", "Ines");

        Optional<String> recalled = sessions.recall("q2-chat", "observer");
        sessions.remember("q2-chat", "observer", "observer-session-2", "Ines");

        assertAll(
            () -> assertEquals(Optional.of("observer-session"), recalled, "a remembered session was not recalled"),
            () -> assertEquals(Optional.empty(), sessions.recall("q2-chat", "developer"), "another seat recalled the observer's session"),
            () -> assertEquals(Optional.empty(), sessions.recall("q2-other", "observer"), "another issuer recalled the observer's session"),
            () -> assertEquals(Optional.of("observer-session-2"), sessions.recall("q2-chat", "observer"), "a later remember did not replace the session"));
    }
}
