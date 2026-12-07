package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191 part 3: the experience store's pooled reads {@code count}, {@code get} and {@code stats}
 * wait on the database. A store that stops answering must not hold the tool call for ever: the read
 * answers an error that says the store did not answer, not a zero, an empty entry or an empty map.
 * The stall here is the store's {@code beforePoolOffer} seam, which holds every pooled read after
 * its statement and before its connection goes back to the pool.
 */
class H2ExperienceStoreReadIsBoundedTest {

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
            store.beforePoolOffer = () -> { };
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: a count read held by the pool throws after 10 seconds")
    void countOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        holdPooledReads();
        assertStoreDoesNotAnswer(() -> store.count());
    }

    @Test
    @DisplayName("28h z191: a get read held by the pool throws after 10 seconds")
    void getOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        holdPooledReads();
        assertStoreDoesNotAnswer(() -> store.get("any-id"));
    }

    @Test
    @DisplayName("28h z191: a stats read held by the pool throws after 10 seconds")
    void statsOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        holdPooledReads();
        assertStoreDoesNotAnswer(() -> store.stats());
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0 S2 (28hb-61): a byIds read held by the pool throws after 10 seconds, not an empty list")
    void byIdsOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        holdPooledReads();
        assertStoreDoesNotAnswer(() -> store.byIds(List.of("any-id")));
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0 S2 (28hb-61): an exportByIds read held by the pool throws after 10 seconds")
    void exportByIdsOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        holdPooledReads();
        assertStoreDoesNotAnswer(() -> store.exportByIds(List.of("any-id")));
    }

    @Test
    @DisplayName("2b_0, the architect's C2b finding 3: a byIds lookup the store fails is said as a failure, never as 'no such entry'")
    void byIdsOnAFailedStoreSaysSoAndAnswersNoEmptyList() {
        // amend_rule and retire_rule read an empty answer as "no entry with id X", so an agent recorded a second rule beside the one that existed
        String id = store.put(sampleEntry());
        store.close();
        try {
            List<StoredEntry> answered = store.byIds(List.of(id));
            fail("a lookup on a store that failed answered " + answered + ", which its callers read as 'the entry does not exist'");
        } catch (IllegalStateException failed) {
            assertTrue(failed.getMessage().contains("could not look entries up by id"), failed.getMessage());
        } finally {
            store = null;
        }
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0 S2 (28hb-61): on a healthy store byIds and exportByIds still answer")
    void byIdReadsAnswerOnAHealthyStore() {
        String id = store.put(sampleEntry());
        assertEquals(1, store.byIds(List.of(id, "no-such-id")).size(), "byIds finds the stored entry and skips the unknown id");
        assertEquals(1, store.exportByIds(List.of(id)).size(), "exportByIds exports the stored entry");
    }

    @Test
    @DisplayName("28h z191: on a healthy store count, get and stats still answer")
    void readsAnswerOnAHealthyStore() {
        String id = store.put(sampleEntry());
        assertNotNull(id);

        assertEquals(1L, store.count());
        assertTrue(store.get(id).isPresent(), "the stored entry is found by its id");
        Optional<?> unknown = store.get("no-such-id");
        assertFalse(unknown.isPresent(), "an unknown id answers an empty Optional");
        assertEquals(1L, store.stats().get("total"));
    }

    private void holdPooledReads() {
        store.beforePoolOffer = () -> {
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
            fail("the read answered " + answer + " although the pool held every read");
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

    private static ExperienceEntry sampleEntry() {
        SymbolFact fact = SymbolFact.of("failure_mode",
                "OSGi resolve NPE running Maven tests through run_tests", Confidence.HIGH)
            .scope(List.of("com.example.alpol"), List.of())
            .details("run_tests hits an OSGi NPE on plain-Maven projects; use filtered mvn instead")
            .build();
        return ExperienceEntry.of(fact)
            .scopeKind("package")
            .operation("run_tests")
            .build();
    }
}
