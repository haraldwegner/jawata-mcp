package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ExperienceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191 part 3: the usage-ledger reads reach the store through its supplier and through a pooled
 * read connection. A store that stops answering must not hang the caller and must not answer an
 * empty list that reads as "nothing to delete" or "nothing unanswered": the read throws the
 * store-not-answering error. A store that is simply absent keeps its own IllegalStateException.
 */
class UsageLedgerReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    private H2ExperienceStore store;
    private ExperienceTool tool;
    private ObjectMapper json;

    @BeforeEach
    void setUp() throws Exception {
        store = H2ExperienceStore.open(null);
        tool = new ExperienceTool(() -> null, store);
        json = new ObjectMapper();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191 part 3: a deletionList read whose store supplier does not answer throws after 10 seconds")
    void deletionListOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        UsageLedger ledger = new UsageLedger(stallingSupplier(release));
        try {
            assertStoreDoesNotAnswer(() -> ledger.deletionList(1, 5));
        } finally {
            release.countDown();
        }
    }

    @Test
    @DisplayName("28h z191 part 3: a writingBacklog read whose store supplier does not answer throws after 10 seconds")
    void writingBacklogOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        UsageLedger ledger = new UsageLedger(stallingSupplier(release));
        try {
            assertStoreDoesNotAnswer(() -> ledger.writingBacklog(1, 5));
        } finally {
            release.countDown();
        }
    }

    @Test
    @DisplayName("28h z191 part 3: a conformance read whose store supplier does not answer throws after 10 seconds")
    void conformanceOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        UsageLedger ledger = new UsageLedger(stallingSupplier(release));
        try {
            assertStoreDoesNotAnswer(() -> ledger.conformance());
        } finally {
            release.countDown();
        }
    }

    @Test
    @DisplayName("28h z191 part 3: on a healthy store an entry shown and never chosen is in the deletion list, and a chosen one is not")
    void aHealthyStoreListsShownNeverChosenEntriesForDeletion() {
        UsageLedger ledger = new UsageLedger(() -> store);
        String shownNeverChosen = recordLesson("A quokka files its expenses only on the first Monday.");
        String chosen = recordLesson("A wombat reconciles its ledger only on a Thursday.");

        ledger.nominated("q-shown", "symbol", "when does a quokka file", List.of(shownNeverChosen), null);
        ledger.nominated("q-chosen", "symbol", "when does a wombat reconcile", List.of(chosen), null);
        ledger.decided("q-chosen", List.of(chosen));

        List<Map<String, Object>> deletion = ledger.deletionList(1, 5);
        assertTrue(deletion.stream().anyMatch(r -> shownNeverChosen.equals(r.get("id"))
                && ((Number) r.get("shown")).longValue() == 1L
                && ((Number) r.get("chosen")).longValue() == 0L
                && r.get("lane") != null),
            () -> "the shown-never-chosen entry must be in the deletion list with its id, shown count and lane: " + deletion);
        assertTrue(deletion.stream().noneMatch(r -> chosen.equals(r.get("id"))),
            () -> "an entry that was chosen is not a deletion candidate: " + deletion);
    }

    @Test
    @DisplayName("28h z191 part 3: on a healthy store an unanswered question is in the writing backlog and conformance counts observed and derived nominations")
    void aHealthyStoreListsUnansweredQuestionsAndCountsConformance() {
        UsageLedger ledger = new UsageLedger(() -> store);
        assertNull(ledger.conformance().get("percentObserved"),
            "with nothing nominated the percentage is absent, not 100");

        ledger.nominated("q-open", "symbol", "a question nobody answered", List.of(), null);
        List<Map<String, Object>> backlog = ledger.writingBacklog(1, 5);
        assertTrue(backlog.stream().anyMatch(r -> "a question nobody answered".equals(r.get("question"))
                && ((Number) r.get("timesUnanswered")).longValue() == 1L),
            () -> "the unanswered question must be in the writing backlog with timesUnanswered: " + backlog);

        String kept = recordLesson("A kangaroo rebalances its tables only in March.");
        ledger.nominated("q-answered", "symbol", "when does a kangaroo rebalance", List.of(kept), null);
        ledger.decided("q-answered", List.of(kept));

        Map<String, Object> c = ledger.conformance();
        assertEquals(2L, ((Number) c.get("nominations")).longValue(), () -> "nominations: " + c);
        assertEquals(1L, ((Number) c.get("observed")).longValue(), () -> "observed: " + c);
        assertEquals(1L, ((Number) c.get("derived")).longValue(), () -> "derived: " + c);
        assertEquals(50.0, ((Number) c.get("percentObserved")).doubleValue(), () -> "percentObserved: " + c);
    }

    @Test
    @DisplayName("28h z191 part 3: with no store behind the resident each of the three reads keeps its own IllegalStateException, not the not-answering error")
    void anAbsentStoreKeepsItsOwnError() {
        UsageLedger none = new UsageLedger(() -> null);
        for (Callable<Object> read : List.<Callable<Object>>of(
                () -> none.deletionList(1, 5),
                () -> none.writingBacklog(1, 5),
                () -> none.conformance())) {
            IllegalStateException e = assertThrows(IllegalStateException.class, () -> read.call());
            assertTrue(e.getMessage().contains("no H2 store behind this resident"),
                () -> "the absent-store message must be kept: " + e.getMessage());
        }
    }

    @Test
    @DisplayName("28h z191 part 3: a question whose decision named a chosen entry leaves the writing backlog, and one whose decision named none stays in it as unanswered once")
    void aDecisionThatChoseAnEntryClosesTheBacklogRowAndOneThatChoseNoneDoesNot() {
        UsageLedger ledger = new UsageLedger(() -> store);
        String kept = recordLesson("A numbat re-indexes its burrows only at dusk.");

        ledger.nominated("q-closed", "symbol", "a question with a chosen entry", List.of(kept), null);
        ledger.decided("q-closed", List.of(kept));
        ledger.nominated("q-none", "symbol", "a question with no chosen entry", List.of(kept), null);
        ledger.decided("q-none", List.of());

        List<Map<String, Object>> backlog = ledger.writingBacklog(1, 10);
        assertEquals(null, rowWith(backlog, "question", "a question with a chosen entry"),
            () -> "a question that got a chosen entry is not demand without supply: " + backlog);
        Map<String, Object> open = rowWith(backlog, "question", "a question with no chosen entry");
        assertTrue(open != null, () -> "a question whose decision chose nothing is still unanswered: " + backlog);
        assertEquals(1L, ((Number) open.get("timesUnanswered")).longValue());
    }

    @Test
    @DisplayName("28h z191 part 3: in the writing backlog a question with no recorded surface reads unrecorded and one with a surface keeps it")
    void theBacklogNamesAMissingSurfaceAsUnrecordedAndKeepsARecordedOne() {
        UsageLedger ledger = new UsageLedger(() -> store);
        ledger.nominated("q-no-surface", "symbol", "asked from nowhere", List.of(), null);
        ledger.nominated("q-surface", "symbol", "asked from the nominate verb", List.of(), "nominate");

        List<Map<String, Object>> backlog = ledger.writingBacklog(1, 10);
        Map<String, Object> none = rowWith(backlog, "question", "asked from nowhere");
        Map<String, Object> named = rowWith(backlog, "question", "asked from the nominate verb");
        assertTrue(none != null && named != null, () -> "both questions are in the backlog: " + backlog);
        assertEquals(UsageLedger.UNRECORDED, none.get("surface"));
        assertEquals("nominate", named.get("surface"));
    }

    @Test
    @DisplayName("28h z191 part 3: in the deletion list an entry whose lane is NULL reads unrecorded and one with a lane keeps it")
    void theDeletionListNamesAMissingLaneAsUnrecordedAndKeepsARecordedOne() throws Exception {
        UsageLedger ledger = new UsageLedger(() -> store);
        String laneless = recordLesson("A bilby sorts its mail only before noon.");
        String laned = recordLesson("A quoll stacks its crates only on Fridays.");
        try (java.sql.PreparedStatement ps = store.sharedConnection().prepareStatement(
                "UPDATE experience_entry SET lane = NULL WHERE id = ?")) {
            ps.setString(1, laneless);
            assertEquals(1, ps.executeUpdate(), "the lane column accepts NULL and one row was changed");
        }
        String realLane;
        try (java.sql.PreparedStatement ps = store.sharedConnection().prepareStatement(
                "SELECT lane FROM experience_entry WHERE id = ?")) {
            ps.setString(1, laned);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next(), "the lesson row exists");
                realLane = rs.getString(1);
            }
        }
        assertTrue(realLane != null, "a recorded lesson carries a lane");

        ledger.nominated("q-laneless", "symbol", "when does a bilby sort", List.of(laneless), null);
        ledger.nominated("q-laned", "symbol", "when does a quoll stack", List.of(laned), null);

        List<Map<String, Object>> deletion = ledger.deletionList(1, 10);
        Map<String, Object> a = rowWith(deletion, "id", laneless);
        Map<String, Object> b = rowWith(deletion, "id", laned);
        assertTrue(a != null && b != null, () -> "both entries are in the deletion list: " + deletion);
        assertEquals(UsageLedger.UNRECORDED, a.get("lane"));
        assertEquals(realLane, b.get("lane"));
    }

    @Test
    @DisplayName("28h z191 part 3: a stored question keeps its first 4096 characters: exactly 4096 whole, 5000 cut, a short one unchanged")
    void aStoredQuestionIsCutAtFourThousandNinetySixCharacters() {
        UsageLedger ledger = new UsageLedger(() -> store);
        String exact = "e".repeat(4096);
        String longOne = "ab".repeat(2500);
        String shortOne = "a short question";
        for (String question : List.of(exact, longOne, shortOne)) {
            ledger.nominated("q-1-" + question.length(), "symbol", question, List.of(), null);
            ledger.nominated("q-2-" + question.length(), "symbol", question, List.of(), null);
        }

        List<Map<String, Object>> backlog = ledger.writingBacklog(2, 10);
        assertTrue(rowWith(backlog, "question", exact) != null, "exactly 4096 characters are stored whole");
        assertTrue(rowWith(backlog, "question", longOne.substring(0, 4096)) != null,
            "5000 characters are stored as their first 4096");
        assertEquals(null, rowWith(backlog, "question", longOne), "the 5000-character form is not stored");
        assertTrue(rowWith(backlog, "question", shortOne) != null, "a short question is stored unchanged");
        assertEquals(3, backlog.size(), () -> "three distinct questions: " + backlog.size());
    }

    /** The first row whose {@code key} equals {@code value}, or null. */
    private static Map<String, Object> rowWith(List<Map<String, Object>> rows, String key, Object value) {
        for (Map<String, Object> row : rows) {
            if (value.equals(row.get(key))) {
                return row;
            }
        }
        return null;
    }

    private String recordLesson(String summary) {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "record");
        a.put("type", "lesson");
        a.put("summary", summary);
        a.put("situation", "when the usage ledger test records a row");
        a.put("verdict", "worked");
        ToolResponse r = tool.execute(a);
        assertTrue(r.isSuccess(), () -> "the lesson must be recordable: " + r.getError());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) r.getData();
        return data.get("id").toString();
    }

    private static java.util.function.Supplier<H2ExperienceStore> stallingSupplier(CountDownLatch release) {
        return () -> {
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        };
    }

    private void assertStoreDoesNotAnswer(Callable<Object> read) throws Exception {
        FutureTask<Object> task = new FutureTask<>(read);
        Thread reader = new Thread(task, "usage-ledger-reader");
        reader.setDaemon(true);
        long started = System.nanoTime();
        reader.start();
        try {
            Object answer = task.get(14, TimeUnit.SECONDS);
            fail("the read answered although the store supplier did not answer: " + answer);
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
