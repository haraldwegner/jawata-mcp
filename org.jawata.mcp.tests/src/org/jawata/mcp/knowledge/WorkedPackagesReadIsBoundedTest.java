package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.jawata.mcp.tools.ExperienceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191 part 3: the worked-package read waits on the store's monitor and on the database, like
 * every other read of the store. A store that stops answering must not hang the caller and must
 * not answer an empty list that reads as "nothing still undescribed": the read throws the
 * store-not-answering error. Every other failure keeps answering an empty list and is counted.
 */
class WorkedPackagesReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    private H2ExperienceStore store;
    private ObjectMapper json;

    @BeforeEach
    void setUp() throws Exception {
        store = H2ExperienceStore.openMemory();
        json = new ObjectMapper();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191 part 3: a stillUndescribed read that waits on a held store monitor throws after 10 seconds")
    void stillUndescribedOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            WorkedPackages worked = new WorkedPackages(() -> store);
            assertStoreDoesNotAnswer(() -> worked.stillUndescribed(5));
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191 part 3: on a healthy store a worked package with no area is listed and one with an area is not")
    void aWorkedPackageWithoutAnAreaIsListedAndOneWithAnAreaIsNot() {
        WorkedPackages worked = new WorkedPackages(() -> store);
        worked.noted("org.example.untouched");
        worked.noted("org.example.described");
        recordArea("org.example.described", "This package holds the example types, and nothing else.");

        List<String> found = worked.stillUndescribed(10);
        assertTrue(found.contains("org.example.untouched"),
            () -> "a worked package with no area must be listed; got " + found);
        assertFalse(found.contains("org.example.described"),
            () -> "a worked package that has an area must not be listed; got " + found);
    }

    @Test
    @DisplayName("28h z191 part 3: a store closed by its owner still answers an empty list and counts the drop")
    void aClosedStoreStillAnswersAnEmptyListAndCountsTheDrop() {
        H2ExperienceStore closed = store;
        closed.close();
        store = null;
        WorkedPackages worked = new WorkedPackages(() -> closed);

        assertEquals(List.of(), worked.stillUndescribed(5),
            "a failure that is not a timeout answers an empty list, as before");
        assertEquals(1L, worked.failedWrites(), "the drop is counted");
    }

    @Test
    @DisplayName("28h z191 part 3: a limit of zero answers an empty list at once")
    void aLimitOfZeroAnswersAnEmptyListAtOnce() {
        WorkedPackages worked = new WorkedPackages(() -> store);
        assertTimeoutPreemptively(Duration.ofSeconds(2),
            () -> assertEquals(List.of(), worked.stillUndescribed(0)));
    }

    @Test
    @DisplayName("28h z191 part 3: a zero limit on a closed store answers an empty list and counts no drop, because the guard answers before any read")
    void aZeroLimitOnAClosedStoreReadsNothingAndCountsNoDrop() {
        H2ExperienceStore closed = store;
        closed.close();
        store = null;
        WorkedPackages worked = new WorkedPackages(() -> closed);

        assertEquals(List.of(), worked.stillUndescribed(0));
        assertEquals(0L, worked.failedWrites(), "the guard answered before any read, so no drop");
    }

    @Test
    @DisplayName("28h z191 part 3: a negative limit on a closed store answers an empty list and counts no drop")
    void aNegativeLimitOnAClosedStoreReadsNothingAndCountsNoDrop() {
        H2ExperienceStore closed = store;
        closed.close();
        store = null;
        WorkedPackages worked = new WorkedPackages(() -> closed);

        assertEquals(List.of(), worked.stillUndescribed(-1));
        assertEquals(0L, worked.failedWrites(), "the guard answered before any read, so no drop");
    }

    @Test
    @DisplayName("28h z191 part 3: on a healthy store a zero limit reads nothing and a limit of one reads the one worked package")
    void theLimitBoundaryIsZeroReadsNothingOneReadsOne() {
        WorkedPackages worked = new WorkedPackages(() -> store);
        worked.noted("org.example.boundary");

        assertEquals(List.of(), worked.stillUndescribed(0), "zero reads nothing");
        assertEquals(List.of("org.example.boundary"), worked.stillUndescribed(1),
            "one reads the one worked package");
    }

    private void recordArea(String pkg, String summary) {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "record");
        a.put("type", "area");
        a.put("summary", summary);
        a.putArray("packages").add(pkg);
        var r = new ExperienceTool(() -> null, store).execute(a);
        assertTrue(r.isSuccess(), "the area must be recordable: " + r.getError());
    }

    private Thread holdTheMonitor(CountDownLatch holding, CountDownLatch release) {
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
        return holder;
    }

    private void assertStoreDoesNotAnswer(Callable<Object> read) throws Exception {
        FutureTask<Object> task = new FutureTask<>(read);
        Thread reader = new Thread(task, "worked-package-reader");
        reader.setDaemon(true);
        long started = System.nanoTime();
        reader.start();
        try {
            Object answer = task.get(14, TimeUnit.SECONDS);
            fail("the read answered although the store's monitor was held: " + answer);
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
