package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes H24, his decision 2026-12-05 (reuse): a lead's hires continue their seat's earlier session as main's do. Measured: the
 * continuation was kept under the hirer's own id, and a lead hired again gets a new plan id each time, so on 2026-12-04 the pm's chief
 * engineers and developers came new every time. Keyed by the chain from the principal down to the lead, a pm hired again finds the
 * sessions its predecessor's hires left.
 */
class ALeadsHiresContinueUnderItsChainTest {

    /** Runs {@code body} while a hire of {@code seat} with this plan id, issued by {@code leadId}, is registered on a thread of its own. */
    private static <T> T whileRegistered(String seat, String planId, String leadId, java.util.function.Supplier<T> body) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread hire = new Thread(() -> {
            try (HireRegistry.Registration running = HireRegistry.shared().begin(seat, "h24 " + planId, "", leadId, Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                registered.countDown();
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        }, "h24-" + planId);
        hire.start();
        try {
            assertTrue(registered.await(10, TimeUnit.SECONDS), "the stand-in hire did not register");
            return body.get();
        } finally {
            release.countDown();
            hire.join(10_000);
        }
    }

    @Test
    void aLeadHiredAgainKeysItsHiresAsItsPredecessorDid() throws Exception {
        String main = "h24-main-" + System.nanoTime();
        String firstPm = whileRegistered("pm", "plan-h24-pm-1", main, () -> HireRegistry.shared().continuationKey("plan-h24-pm-1"));
        String secondPm = whileRegistered("pm", "plan-h24-pm-2", main, () -> HireRegistry.shared().continuationKey("plan-h24-pm-2"));
        String chiefEngineer = whileRegistered("pm", "plan-h24-pm-3", main,
            () -> {
                try {
                    return whileRegistered("chief-engineer", "plan-h24-ce", "plan-h24-pm-3",
                        () -> HireRegistry.shared().continuationKey("plan-h24-ce"));
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });

        String nobodysHire = whileRegistered("chief-engineer", "plan-h24-orphan", "", () -> HireRegistry.shared().continuationKey("plan-h24-orphan"));

        assertAll(
            () -> assertEquals("plan-h24-orphan", nobodysHire, "CONTROL: a hire nobody issued shares a key with every other such hire"),
            () -> assertEquals(main + ">pm", firstPm, "a pm's hires are not kept under its chain"),
            () -> assertEquals(firstPm, secondPm, "a pm hired again keys its hires apart from its predecessor's, so they never continue"),
            () -> assertEquals(main + ">pm>chief-engineer", chiefEngineer, "a chief engineer's hires are not kept under its chain"),
            () -> assertEquals(main, HireRegistry.shared().continuationKey(main), "CONTROL: a principal's own key changed"));
    }
}
