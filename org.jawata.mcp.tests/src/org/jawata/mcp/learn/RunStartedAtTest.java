package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 28i R1.1 E8: a run knows the instant it started, and again the instant it was resumed. */
class RunStartedAtTest {

    /** A clock the test sets by hand. */
    private static final class SettableClock extends Clock {
        private Instant now;

        SettableClock(Instant now) {
            this.now = now;
        }

        void setTo(Instant later) {
            now = later;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    @DisplayName("a new run reports the instant its clock gave when the run was made")
    void aNewRunReportsTheInstantItWasMade() {
        Instant made = Instant.parse("2026-12-12T09:00:00Z");

        Run run = new Run(new SettableClock(made));

        assertEquals(made, run.startedAt());
    }

    @Test
    @DisplayName("a run resumed later reports the later instant")
    void aRunResumedLaterReportsTheLaterInstant() {
        Instant made = Instant.parse("2026-12-12T09:00:00Z");
        Instant resumed = Instant.parse("2026-12-12T09:30:00Z");
        SettableClock clock = new SettableClock(made);
        Run run = new Run(clock);
        run.pause();

        clock.setTo(resumed);
        run.resume();

        assertEquals(resumed, run.startedAt());
    }
}
