package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191 part 3: the quality ledger's reads wait on the store's one shared connection. A store
 * that stops answering must throw, not come back as an empty map or as zero counts.
 *
 * <p>The ledger reads through {@code sharedConnection()}, which does not synchronize, so the
 * stuck case holds that connection from inside a statement.</p>
 */
public class QualityLedgerReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    /** Counted down from inside the statement, once the shared connection is busy. */
    private static volatile CountDownLatch connectionHeld;

    /** Released by the test so the statement, and the connection, can finish. */
    private static volatile CountDownLatch connectionRelease;

    @Test
    @DisplayName("28h z191: counters on a store whose shared connection is held throws after 10 seconds, not a map")
    void countersOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            QualityLedger ledger = new QualityLedger(store);
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = holdTheSharedConnection(store, holding, release);
            try {
                assertTrue(holding.await(5, TimeUnit.SECONDS),
                    "the shared connection is held inside a statement");
                assertStoreDoesNotAnswer(ledger::counters);
            } finally {
                release.countDown();
                holder.join(5_000);
                connectionHeld = null;
                connectionRelease = null;
            }
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: statsBlock on a store whose shared connection is held throws after 10 seconds, not a block")
    void statsBlockOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            QualityLedger ledger = new QualityLedger(store);
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = holdTheSharedConnection(store, holding, release);
            try {
                assertTrue(holding.await(5, TimeUnit.SECONDS),
                    "the shared connection is held inside a statement");
                assertStoreDoesNotAnswer(ledger::statsBlock);
            } finally {
                release.countDown();
                holder.join(5_000);
                connectionHeld = null;
                connectionRelease = null;
            }
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: on a healthy store a fired surface is counted once and the stats block carries its keys")
    void aHealthyStoreAnswersTheCounterAndTheBlock() {
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            QualityLedger ledger = new QualityLedger(store);
            assertTrue(ledger.counters().isEmpty(), "a fresh ledger answers an empty map");

            ledger.fired(QualityLedger.SURFACE_PRIMER);

            assertEquals(Long.valueOf(1L),
                ledger.counters().get("fired." + QualityLedger.SURFACE_PRIMER),
                "the fired surface is counted once, counters were " + ledger.counters());
            Map<String, Object> block = ledger.statsBlock();
            assertTrue(block.containsKey("total_counters"), "block was " + block);
            assertTrue(block.containsKey("how_to_read"), "block was " + block);
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: over a closed store counters fails as it did before, with the closed-store error and not the store-not-answering error")
    void aClosedStoreFailsWithTheClosedStoreErrorUnchanged() {
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        QualityLedger ledger = new QualityLedger(store);
        store.close();

        RuntimeException thrown = null;
        try {
            Object answered = ledger.counters();
            fail("counters answered over a closed store: " + answered);
        } catch (RuntimeException e) {
            thrown = e;
        }

        assertFalse(thrown instanceof StoreNotAnsweringException,
            "a closed store is not a store that did not answer, was " + thrown);
        assertTrue(thrown instanceof IllegalStateException, "was " + thrown);
        assertTrue(thrown.getMessage().contains("CLOSED by its owner"), thrown.getMessage());
    }

    /**
     * H2 runs this while the statement still holds the connection's session, so another thread's
     * statement on that same connection waits.
     */
    public static int holdTheSharedConnection() {
        CountDownLatch held = connectionHeld;
        if (held != null) {
            held.countDown();
        }
        CountDownLatch release = connectionRelease;
        if (release != null) {
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return 0;
    }

    private static Thread holdTheSharedConnection(H2ExperienceStore store, CountDownLatch holding,
            CountDownLatch release) throws Exception {
        connectionHeld = holding;
        connectionRelease = release;
        try (java.sql.Statement s = store.sharedConnection().createStatement()) {
            s.execute("CREATE ALIAS IF NOT EXISTS HOLD_CONNECTION FOR \""
                + QualityLedgerReadIsBoundedTest.class.getName() + ".holdTheSharedConnection\"");
        }
        Thread holder = new Thread(() -> {
            try (java.sql.Statement s = store.sharedConnection().createStatement()) {
                s.execute("CALL HOLD_CONNECTION()");
            } catch (Exception e) {
                holding.countDown();
            }
        }, "shared-connection-holder");
        holder.setDaemon(true);
        holder.start();
        return holder;
    }

    private static void assertStoreDoesNotAnswer(Callable<Object> read) throws Exception {
        FutureTask<Object> task = new FutureTask<>(read);
        Thread reader = new Thread(task, "quality-ledger-reader");
        reader.setDaemon(true);
        long started = System.nanoTime();
        reader.start();
        try {
            Object answered = task.get(14, TimeUnit.SECONDS);
            fail("the read answered although the shared connection was held: " + answered);
        } catch (ExecutionException e) {
            long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
            assertTrue(e.getCause() instanceof StoreNotAnsweringException,
                "the read throws the store-not-answering error, was " + e.getCause());
            assertEquals(NOT_ANSWERING, e.getCause().getMessage());
            assertTrue(seconds >= 9 && seconds <= 14,
                "after about 10 seconds, was " + seconds + "s");
        } catch (TimeoutException e) {
            fail("the read was still waiting after 14 seconds: nothing bounds it");
        }
    }
}
