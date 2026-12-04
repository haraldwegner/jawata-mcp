package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Instant;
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
 * 28h z191 part 3: the transcript lane's six reads wait on the store's monitor and on the database.
 * A store that stops answering must throw an error that says so, not come back as an empty list, a
 * count of -1 or an "unchecked" verdict that reads as "nothing was said".
 */
class TranscriptStoreReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    private static final String QUOTE = "the quarterly widget budget needs a second review";

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private String savedSwitch;

    @BeforeEach
    void setUp() {
        savedSwitch = System.getProperty(TranscriptStore.ENABLED_PROPERTY);
        System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        store = H2ExperienceStore.openMemory();
        lane = new TranscriptStore(store);
    }

    @AfterEach
    void tearDown() {
        if (savedSwitch == null) {
            System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        } else {
            System.setProperty(TranscriptStore.ENABLED_PROPERTY, savedSwitch);
        }
        store.close();
    }

    @Test
    @DisplayName("28h z191: search on a held store monitor throws after 10 seconds, not an empty Found")
    void searchOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallAndRead(() -> lane.search("anything", 5));
    }

    @Test
    @DisplayName("28h z191: findHisWords on a held store monitor throws after 10 seconds, not an unchecked verdict")
    void findHisWordsOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallAndRead(() -> lane.findHisWords("a quote of his words"));
    }

    @Test
    @DisplayName("28h z191: recent on a held store monitor throws after 10 seconds, not an empty Found")
    void recentOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallAndRead(() -> lane.recent(null, 5));
    }

    @Test
    @DisplayName("28h z191: sessions on a held store monitor throws after 10 seconds, not an empty list")
    void sessionsOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallAndRead(() -> lane.sessions(5));
    }

    @Test
    @DisplayName("28h z191: turnsOf on a held store monitor throws after 10 seconds, not an empty list")
    void turnsOfOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallAndRead(() -> lane.turnsOf("s1"));
    }

    @Test
    @DisplayName("28h z191: count on a held store monitor throws after 10 seconds, not -1")
    void countOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        stallAndRead(() -> lane.count());
    }

    @Test
    @DisplayName("28h z191: on a healthy store one stored turn is counted, listed, read back, found and checked as his")
    void aHealthyStoreAnswersEveryRead() {
        TranscriptStore.Appended appended = lane.append(new TranscriptStore.Turn("s1", "k1",
            Instant.parse("2026-10-17T10:00:00Z"), "claude-code", "turn",
            "Please note: " + QUOTE + ".", "Noted, I will schedule it.", List.of("Read plan.md ok")));
        assertEquals(TranscriptStore.Appended.STORED, appended);

        assertEquals(1L, lane.count());

        List<TranscriptStore.SessionRow> sessions = lane.sessions(5);
        assertEquals(1, sessions.size(), "sessions were " + sessions);
        assertEquals("s1", sessions.get(0).sessionId());

        List<TranscriptStore.TurnText> turns = lane.turnsOf("s1");
        assertEquals(1, turns.size(), "turns were " + turns);
        assertTrue(turns.get(0).his().get(0).contains(QUOTE), "his words were " + turns.get(0).his());

        TranscriptStore.Found recent = lane.recent(null, 5);
        assertEquals(1, recent.hits().size(), "recent was " + recent);

        TranscriptStore.Found found = lane.search("quarterly widget budget", 5);
        assertFalse(found.hits().isEmpty(), "search was " + found);
        assertEquals(1L, found.rowsSearched());

        TranscriptStore.Said said = lane.findHisWords(QUOTE);
        assertEquals(TranscriptStore.Verdict.FOUND, said.verdict(), "said was " + said);
    }

    @Test
    @DisplayName("28h z191: with the lane off the reads answer empty, as before, without reading the store")
    void aLaneThatIsOffAnswersEmptyReads() {
        System.setProperty(TranscriptStore.ENABLED_PROPERTY, "off");

        TranscriptStore.Found searched = lane.search("anything", 5);
        assertTrue(searched.hits().isEmpty(), "search was " + searched);
        assertEquals(0L, searched.rowsSearched());
        assertTrue(lane.sessions(5).isEmpty());
        assertTrue(lane.turnsOf("s1").isEmpty());
        assertEquals(TranscriptStore.Verdict.UNCHECKED,
            lane.findHisWords("a quote of his words").verdict());
    }

    /** Holds the store's monitor from another thread, then runs {@code read} against it. */
    private void stallAndRead(Callable<Object> read) throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            assertStoreDoesNotAnswer(read);
        } finally {
            release.countDown();
            holder.join(5_000);
        }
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
        Thread reader = new Thread(task, "transcript-reader");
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
