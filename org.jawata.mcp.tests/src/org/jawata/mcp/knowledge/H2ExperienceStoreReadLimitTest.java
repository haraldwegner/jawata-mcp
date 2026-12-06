package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.concurrent.Callable;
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
 * 28h-bugfixes 2b-A: the store reads {@code all}, {@code query}, {@code exportEntries},
 * {@code listEntries}, {@code listEntriesHere}, {@code anchoredAt}, {@code rowMarks} and
 * {@code appliedSampleCount} answer within {@link StoreReadLimit#SECONDS} or throw the
 * store-not-answering error. The stall is a store whose shared connection was invalidated and
 * whose next open waits on a latch ({@code afterOpen}), so the read can neither borrow a pooled
 * connection nor open a new one.
 */
class H2ExperienceStoreReadLimitTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    private H2ExperienceStore store;
    private CountDownLatch release;

    @BeforeEach
    void setUp() throws Exception {
        store = H2ExperienceStore.openMemory();
        release = new CountDownLatch(1);
    }

    @AfterEach
    void tearDown() throws Exception {
        release.countDown();
        if (store != null) {
            store.afterOpen = () -> { };
            store.close();
        }
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: all() on a store that does not answer throws after 10 seconds")
    void allOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallTheStore();
        assertStoreDoesNotAnswer(() -> store.all());
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: query() on a store that does not answer throws after 10 seconds")
    void queryOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallTheStore();
        RecallQuery cue = new RecallQuery("com.example.Alpha#run", null, null, null, null,
            LaneScope.everyLane());
        assertStoreDoesNotAnswer(() -> store.query(cue));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: exportEntries() on a store that does not answer throws after 10 seconds")
    void exportEntriesOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallTheStore();
        assertStoreDoesNotAnswer(() -> store.exportEntries(null, null));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: listEntries() on a store that does not answer throws after 10 seconds")
    void listEntriesOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallTheStore();
        assertStoreDoesNotAnswer(() -> store.listEntries("failure_mode", null, null, null, 10));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: listEntriesHere() on a store that does not answer throws after 10 seconds")
    void listEntriesHereOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallTheStore();
        assertStoreDoesNotAnswer(() -> store.listEntriesHere("failure_mode", 10));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: anchoredAt() on a store that does not answer throws after 10 seconds")
    void anchoredAtOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallTheStore();
        assertStoreDoesNotAnswer(() -> store.anchoredAt("area", ExperienceStore.Anchor.PACKAGE,
            List.of("com.example.alpha")));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: rowMarks() on a store that does not answer throws, not null, after 10 seconds")
    void rowMarksOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallTheStore();
        assertStoreDoesNotAnswer(() -> store.rowMarks());
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: appliedSampleCount() on a store that does not answer throws after 10 seconds")
    void appliedSampleCountOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallTheStore();
        assertStoreDoesNotAnswer(() -> store.appliedSampleCount("some-pattern"));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-A: rowMarks() still answers null when the read fails for another reason")
    void rowMarksStillAnswersNullWhenTheReadFailsOtherwise() throws Exception {
        store.close();
        assertNull(store.rowMarks(), "a closed store is a failure that is not the limit: the answer stays null");
    }

    /** The next connection the store needs cannot be borrowed and cannot be opened until the latch opens. */
    private void stallTheStore() {
        store.invalidateSharedConnection();
        store.afterOpen = () -> {
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    private void assertStoreDoesNotAnswer(Callable<Object> read) throws Exception {
        FutureTask<Object> task = new FutureTask<>(read);
        Thread reader = new Thread(task, "h2-store-reader");
        reader.setDaemon(true);
        long started = System.nanoTime();
        reader.start();
        try {
            Object answer = task.get(14, TimeUnit.SECONDS);
            fail("the read answered " + answer + " although the store did not answer");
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
