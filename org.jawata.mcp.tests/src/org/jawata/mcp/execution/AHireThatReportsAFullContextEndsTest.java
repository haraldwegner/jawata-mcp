package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28hb-343: a hire that reports a context equal to its replace-at limit and then stays quiet is ended by the
 * engine within 10 seconds, without any stall stop called by the test.
 */
class AHireThatReportsAFullContextEndsTest {

    /** The stop hook is polled for up to this long before the test fails. */
    private static final long ENDED_WITHIN_MILLIS = 10_000;

    @Test
    @DisplayName("a hire that reports exactly its replace-at limit and then goes quiet is ended by the engine within 10 s")
    void aHireThatReportedAFullContextAndWentQuietIsEnded() throws Exception {
        AtomicBoolean stopFlag = new AtomicBoolean();
        AtomicBoolean wasStopped = new AtomicBoolean();
        HireRegistry hires = HireRegistry.shared();

        Thread hire = new Thread(() -> {
            try (HireRegistry.Registration running = hires.begin("developer", "343 full context", "", "", Optional.empty())) {
                hires.planOpened("plan-343-full");
                running.replaceAt(1_000);
                hires.onStop(() -> stopFlag.set(true));
                hires.noteUsage(OptionalLong.of(1_000), OptionalDouble.empty());
                try {
                    Thread.sleep(12_000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                wasStopped.set(running.wasStopped());
            }
        });
        hire.start();

        long deadline = System.currentTimeMillis() + ENDED_WITHIN_MILLIS;
        while (!stopFlag.get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
        }

        try {
            assertTrue(stopFlag.get(),
                "a hire that reported exactly its limit and then went quiet was not ended within 10 s: "
                    + "HireRegistry#heldToItsLimit cuts only at the limit plus 25 percent");
            hire.join(2_000);
            assertTrue(wasStopped.get(), "the hire reports that it was stopped");
        } finally {
            if (hire.isAlive()) {
                hire.interrupt();
                hire.join(2_000);
            }
        }
    }
}
