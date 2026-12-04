package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h-bugfixes, finding 28hb-21: a hire's lead link is written in two steps, at {@code begin} from the caller key the engine saw and
 * later, only when the lead's brain reads its hire call's answer, corrected by {@code startedBy} to the lead's plan id. This pins that the first
 * step alone already finds the worker below its lead, so a lead with a working hire is not stopped as stalled when the second step never comes.
 */
class HireLeadLinkTest {

    /** A running hire on a thread of its own: it registers under a caller key, opens its plan, and waits until released. */
    private static final class Held {
        final Thread thread;
        final CountDownLatch registered = new CountDownLatch(1);
        final CountDownLatch act = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Boolean> interrupted = new AtomicReference<>(false);

        Held(String plan, boolean actsAfterTheWait, String callerKey) {
            thread = new Thread(() -> {
                HireRegistry hires = HireRegistry.shared();
                try (HireRegistry.Registration hire = hires.begin("developer", "28hb-21 lead link " + plan, "", callerKey, Optional.empty())) {
                    hires.planOpened(plan);
                    registered.countDown();
                    try {
                        if (actsAfterTheWait) {
                            act.await();
                            hires.noteToolCall("a call the hire made");
                        }
                        release.await();
                    } catch (InterruptedException stopped) {
                        interrupted.set(true);
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }
    }

    @Test
    @DisplayName("28hb-21: a worker begun under the key its lead's brain presents is found below the lead without startedBy, so the lead is not stopped while the worker acts")
    void workerBeginUnderLeadIsFoundBelowLeadWithoutStartedBy() throws Exception {
        String leadPlan = "plan-28hb21-lead";
        String leadBrainKey = "key-28hb21-lead-brain";
        Held lead = new Held(leadPlan, false, "");
        assertTrue(lead.registered.await(5, TimeUnit.SECONDS), "the lead did not register");
        // The engine learns which plan the lead's brain speaks for, the way it learns a chat's brain; startedBy is never called in this test.
        HireRegistry.shared().speaksFor(leadBrainKey, leadPlan);
        Held worker = new Held("plan-28hb21-worker", true, leadBrainKey);
        try {
            assertTrue(worker.registered.await(5, TimeUnit.SECONDS), "the lead's worker did not register");
            Thread.sleep(1_300);
            worker.act.countDown();
            Thread.sleep(200);

            List<String> stopped = HireRegistry.shared().stopStalled(1);

            assertAll(
                () -> assertEquals(List.of(), stopped, "a lead with a working hire below it was stopped as stalled: " + stopped),
                () -> assertFalse(lead.interrupted.get(), "the lead's thread was interrupted while its worker acted"),
                () -> assertTrue(lead.thread.isAlive(), "the lead is no longer running"),
                () -> assertFalse(worker.interrupted.get(), "CONTROL: the worker that had just made a call was stopped"));
        } finally {
            worker.release.countDown();
            lead.release.countDown();
            worker.thread.join(5_000);
            lead.thread.join(5_000);
        }
    }
}
