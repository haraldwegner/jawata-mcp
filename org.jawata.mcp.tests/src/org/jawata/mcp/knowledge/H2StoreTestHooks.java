package org.jawata.mcp.knowledge;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Makes an {@link H2ExperienceStore} stop answering, for a test in another package (28h-bugfixes 2b_0 S2). The store's
 * {@code beforePoolOffer} seam, which holds every pooled read after its statement, is package-private in the host bundle; this
 * lives in its package, as the test fragment can, so an engine test can stall the store it hands the engine.
 */
public final class H2StoreTestHooks {

    private H2StoreTestHooks() {
    }

    /** Every pooled read of {@code store} waits for {@code release}, at most 20 seconds, before its connection goes back. */
    public static void holdPooledReads(H2ExperienceStore store, CountDownLatch release) {
        store.beforePoolOffer = () -> {
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    /** The store's reads go back to the pool at once again. */
    public static void answerAgain(H2ExperienceStore store) {
        store.beforePoolOffer = () -> { };
    }
}
