package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191: reading a learner's state waits on the store's monitor and on the database. A store
 * that stops answering must not hold the reader for ever: the read answers an error that says the
 * store did not answer, not an empty result that reads as "nothing recorded".
 */
class LearnerStateReadIsBoundedTest {

    private H2ExperienceStore store;
    private LearnerEventStore events;

    @BeforeEach
    void setUp() throws Exception {
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: a state read that waits on a held store monitor throws after 10 seconds")
    void aStateReadOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            synchronized (store) {
                holding.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "store-monitor-holder");
        holder.setDaemon(true);
        holder.start();
        FutureTask<Optional<String>> read = new FutureTask<>(() -> events.loadState("learner-a"));
        Thread reader = new Thread(read, "state-reader");
        reader.setDaemon(true);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            long started = System.nanoTime();
            reader.start();
            try {
                read.get(14, TimeUnit.SECONDS);
                fail("the read answered although the store's monitor was held");
            } catch (ExecutionException e) {
                long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
                assertTrue(e.getCause() instanceof StoreNotAnsweringException,
                    "the read throws the store-not-answering error, was " + e.getCause());
                assertEquals("the store did not answer within 10 seconds", e.getCause().getMessage());
                assertTrue(seconds >= 9 && seconds <= 14,
                    "after about 10 seconds, was " + seconds + "s");
            } catch (TimeoutException e) {
                fail("the read was still waiting after 14 seconds: nothing bounds it");
            }
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191: a state read on a healthy store still returns the saved state")
    void aStateReadOnAHealthyStoreReturnsTheSavedState() {
        events.saveState("learner-a", "{\"w\":1}");
        assertEquals(Optional.of("{\"w\":1}"), events.loadState("learner-a"));
        assertEquals(Optional.empty(), events.loadState("learner-never-saved"));
    }
}
