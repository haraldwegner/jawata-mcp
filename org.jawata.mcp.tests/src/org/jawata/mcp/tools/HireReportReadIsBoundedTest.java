package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.jawata.mcp.learn.LearnerEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191 part 3: a hire report reads the run's journal rows back by its plan id. A journal that
 * stops answering must not hold the report for ever, and must not read as an empty or an absent
 * journal: the read throws an error that says the store did not answer.
 */
class HireReportReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    private H2ExperienceStore store;
    private LearnerEventStore events;

    @BeforeEach
    void setUp() {
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
    }

    @AfterEach
    void tearDown() {
        if (store != null) {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: eventsOfSession on a held store monitor throws after 10 seconds, not an Optional")
    void eventsOfSessionOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            assertStoreDoesNotAnswer(() -> events.eventsOfSession("plan-x"));
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191: on a healthy store a plan's row is read back and an unknown plan reads as an empty list")
    void aHealthyStoreReadsTheRowsBack() {
        LearnerEvent run = new LearnerEvent("plan-A", LearnerEvent.KIND_HIRED_RUN, "claude-code",
            "{\"artifactId\":\"proposal-1\"}");
        events.append(run);

        assertEquals(Optional.of(List.of(run)), events.eventsOfSession("plan-A"));
        assertEquals(Optional.of(List.of()), events.eventsOfSession("plan-nobody"));
    }

    @Test
    @DisplayName("28h z191: the hire's journal report names a journal that did not answer, and never reads it as absent")
    void journalReportNamesAStuckJournal() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            FutureTask<java.util.Map<String, Object>> task =
                new FutureTask<>(() -> HireTool.journalReportFor(events, "plan-x"));
            Thread reader = new Thread(task, "journal-report-reader");
            reader.setDaemon(true);
            reader.start();
            java.util.Map<String, Object> report = task.get(14, TimeUnit.SECONDS);
            assertEquals("unknown", report.get("journal"));
            String notAnswering = String.valueOf(report.get("journalNotAnswering"));
            assertTrue(notAnswering.contains("this is not an absence"), "named as not an absence, was " + notAnswering);
            assertTrue(notAnswering.contains(NOT_ANSWERING), "names the store not answering, was " + notAnswering);
            assertTrue(!report.containsKey("journalRow"), "no row is claimed for a journal that was not read");
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191: the instruction score of a stalled journal says the journal was not read, not that it holds no row")
    void instructionScoreNamesAStuckJournal() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            FutureTask<java.util.Map<String, Object>> task = new FutureTask<>(() -> HireTool.instructionScore(
                events, "plan-x", null, null, List.of(), null, List.of(), false));
            Thread reader = new Thread(task, "instruction-score-reader");
            reader.setDaemon(true);
            reader.start();
            java.util.Map<String, Object> score = task.get(14, TimeUnit.SECONDS);
            assertEquals(false, score.get("computable"));
            String because = String.valueOf(score.get("because"));
            assertTrue(because.contains(NOT_ANSWERING), "names the store not answering, was " + because);
            assertTrue(!because.contains("holds no hired-run row"), "not read as an absent row, was " + because);
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191: on a healthy store the journal report names a plan's hired-run row as landed")
    void journalReportNamesALandedRow() {
        LearnerEvent run = new LearnerEvent("plan-A", LearnerEvent.KIND_HIRED_RUN, "claude-code",
            "{\"artifactId\":\"proposal-1\"}");
        events.append(run);

        java.util.Map<String, Object> report = HireTool.journalReportFor(events, "plan-A");
        assertEquals("landed", report.get("journal"));
        assertTrue(report.containsKey("journalRow"), "the landed row is shown");
        assertTrue(!report.containsKey("journalNotAnswering"), "a healthy read names no store that did not answer");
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
        Thread reader = new Thread(task, "journal-reader");
        reader.setDaemon(true);
        long started = System.nanoTime();
        reader.start();
        try {
            Object answered = task.get(14, TimeUnit.SECONDS);
            fail("the read answered although the store's monitor was held: " + answered);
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
