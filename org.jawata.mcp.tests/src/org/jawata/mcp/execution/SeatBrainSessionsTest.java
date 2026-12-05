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
    @DisplayName("28h z203: a pm continues its session within the hour and starts fresh after an hour idle; another seat still continues")
    void aPmStartsFreshAfterAnHourIdle() {
        AtomicLong now = new AtomicLong();
        SeatBrainSessions sessions = new SeatBrainSessions(now::get);
        sessions.remember("z203-chat", "pm", "pm-session", "");
        sessions.remember("z203-chat", "developer", "dev-session", "");

        now.set(TimeUnit.MINUTES.toMillis(59));
        Optional<String> withinTheHour = sessions.recall("z203-chat", "pm");
        now.set(TimeUnit.MINUTES.toMillis(60));
        Optional<String> afterTheHour = sessions.recall("z203-chat", "pm");
        Optional<String> developer = sessions.recall("z203-chat", "developer");
        sessions.remember("z203-chat", "pm", "pm-second-session", "");
        now.set(TimeUnit.MINUTES.toMillis(90));
        Optional<String> rememberedAgain = sessions.recall("z203-chat", "pm");

        assertAll(
            () -> assertEquals(Optional.of("pm-session"), withinTheHour, "the pm did not continue its session within the hour"),
            () -> assertEquals(Optional.empty(), afterTheHour, "the pm continued a session idle for an hour"),
            () -> assertEquals(Optional.of("dev-session"), developer, "the control: another seat lost its session"),
            () -> assertEquals(Optional.of("pm-second-session"), rememberedAgain, "the hour is not counted from the last answer"));
    }

    @Test
    @DisplayName("28h-bugfixes H12: a hire that reached its seat's compaction size leaves no session to continue, also when it was cut and did not end cleanly; one under the size is continued")
    void aSessionPastItsSizeIsNotContinued() {
        SeatBrainSessions sessions = new SeatBrainSessions(() -> 0L);
        sessions.remember("h12-chat", "pm", "pm-545k-session", "Ines");
        sessions.remember("h12-chat", "developer", "dev-session", "Marek");

        sessions.afterAHire("h12-chat", "pm", Optional.of("pm-545k-session"), "Ines", false, true);
        sessions.afterAHire("h12-chat", "developer", Optional.of("dev-session-2"), "Marek", true, false);

        assertAll(
            () -> assertEquals(Optional.empty(), sessions.recall("h12-chat", "pm"), "a session cut past its size is continued by the next hire"),
            () -> assertEquals(Optional.empty(), sessions.nameOf("h12-chat", "pm"), "the next hire is shown under the name of the agent it replaces"),
            () -> assertEquals(Optional.of("dev-session-2"), sessions.recall("h12-chat", "developer"), "CONTROL: a clean run under its size is not continued"));
    }

    @Test
    @DisplayName("28h-bugfixes H15: a handover is kept per principal and seat and given once; an empty report leaves none")
    void aHandoverIsGivenOnce() {
        SeatBrainSessions sessions = new SeatBrainSessions(() -> 0L);
        sessions.handOver("h15-chat", "pm", "  half done: steps 1 to 3 passed  ");
        sessions.handOver("h15-chat", "developer", " ");

        assertAll(
            () -> assertEquals(Optional.empty(), sessions.takeHandover("h15-chat", "chief-engineer"), "another seat was handed the pm's report"),
            () -> assertEquals(Optional.of("half done: steps 1 to 3 passed"), sessions.takeHandover("h15-chat", "pm")),
            () -> assertEquals(Optional.empty(), sessions.takeHandover("h15-chat", "pm"), "the handover was given twice"),
            () -> assertEquals(Optional.empty(), sessions.takeHandover("h15-chat", "developer"), "an empty report was kept as a handover"));
    }
}
