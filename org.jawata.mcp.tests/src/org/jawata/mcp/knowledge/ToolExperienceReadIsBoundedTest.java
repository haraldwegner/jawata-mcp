package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.jawata.mcp.learn.ToolExperience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191: reading the tool experience waits on the store's monitor and on the database. A store
 * that stops answering must not hold the tool call for ever: the read answers an error that says
 * the store did not answer, not an empty list that reads as "no precedent".
 */
class ToolExperienceReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    private H2ExperienceStore store;
    private ToolExperienceStore experience;

    @BeforeEach
    void setUp() throws Exception {
        store = H2ExperienceStore.openMemory();
        experience = new ToolExperienceStore(store);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: a recentMatching read that waits on a held store monitor throws after 10 seconds")
    void recentMatchingOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            assertStoreDoesNotAnswer(() -> experience.recentMatching("anything", 5));
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191: a byIds read that waits on a held store monitor throws after 10 seconds")
    void byIdsOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            assertStoreDoesNotAnswer(() -> experience.byIds(List.of("1")));
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191: on a healthy store a captured row is still found by its term and by its id")
    void aCapturedRowIsFoundOnAHealthyStore() throws Exception {
        experience.append(new ToolExperience("session-1",
            "find the references of a method", "find_references", "ok", "{}"));

        List<ToolExperience> hits = experience.recentMatching("references", 5);
        assertEquals(1, hits.size(), "one captured row matches the term");
        assertEquals("find_references", hits.get(0).tool());

        List<ToolExperience> byId = experience.byIds(List.of(newestId()));
        assertEquals(1, byId.size(), "the row is found by its id");
        assertEquals("find_references", byId.get(0).tool());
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
        Thread reader = new Thread(task, "tool-experience-reader");
        reader.setDaemon(true);
        long started = System.nanoTime();
        reader.start();
        try {
            task.get(14, TimeUnit.SECONDS);
            fail("the read answered although the store's monitor was held");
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

    private String newestId() throws Exception {
        try (PreparedStatement ps = store.sharedConnection()
                .prepareStatement("SELECT MAX(id) FROM tool_experience");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next(), "the table answers a maximum id");
            return String.valueOf(rs.getLong(1));
        }
    }
}
