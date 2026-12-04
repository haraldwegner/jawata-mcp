package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.DescribedUnits.Unit;
import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191 part 3: the described-units reads wait on the store's monitor and on the database, like
 * every other read of the store. A store that stops answering must not hang the caller and must
 * not answer an empty or unfiltered result: the read throws the store-not-answering error. An SQL
 * failure keeps its answer and is counted.
 */
class DescribedUnitsReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    private H2ExperienceStore store;

    @BeforeEach
    void setUp() throws Exception {
        store = H2ExperienceStore.openMemory();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191 part 3: a describedPerBundle read that waits on a held store monitor throws after 10 seconds")
    void describedPerBundleOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            DescribedUnits units = new DescribedUnits(() -> store);
            assertStoreDoesNotAnswer(() -> units.describedPerBundle());
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191 part 3: an outstanding read that waits on a held store monitor throws and does not return the candidates")
    void outstandingOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdTheMonitor(holding, release);
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            DescribedUnits units = new DescribedUnits(() -> store);
            List<Unit> candidates = List.of(Unit.of("stuck/Held.java", "held", "A"));
            assertStoreDoesNotAnswer(() -> units.outstanding(candidates, 5));
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191 part 3: on a healthy store the described units are counted per bundle")
    void aHealthyStoreCountsDescribedUnitsPerBundle() {
        DescribedUnits units = new DescribedUnits(() -> store);
        units.done("A/One.java", DescribedUnits.hash("one"), "A");
        units.done("A/Two.java", DescribedUnits.hash("two"), "A");
        units.done("B/Three.java", DescribedUnits.hash("three"), "B");

        Map<String, Long> perBundle = units.describedPerBundle();
        assertEquals(2L, perBundle.get("A"), () -> "bundle A has two described units: " + perBundle);
        assertEquals(1L, perBundle.get("B"), () -> "bundle B has one described unit: " + perBundle);
    }

    @Test
    @DisplayName("28h z191 part 3: on a healthy store outstanding keeps a unit with no row and one whose hash changed, in the caller's order, and drops one described at the same hash")
    void aHealthyStoreAnswersOutstandingInTheCallersOrder() {
        DescribedUnits units = new DescribedUnits(() -> store);
        units.done("kept.java", DescribedUnits.hash("kept"), "A");
        units.done("edited.java", DescribedUnits.hash("old text"), "A");

        Unit fresh = Unit.of("fresh.java", "new", "A");
        Unit edited = Unit.of("edited.java", "new text", "A");
        Unit kept = Unit.of("kept.java", "kept", "A");

        List<Unit> out = units.outstanding(List.of(fresh, edited, kept), 5);
        assertEquals(List.of(fresh, edited), out,
            () -> "the unit with no row and the unit whose hash changed, in the caller's order: " + out);
    }

    @Test
    @DisplayName("28h z191 part 3: a described_unit read that fails with an SQL error keeps its answers and counts the drops")
    void anSqlFailureKeepsTodaysAnswersAndCountsTheDrops() throws Exception {
        DescribedUnits units = new DescribedUnits(() -> store);
        try (Statement s = store.sharedConnection().createStatement()) {
            s.execute("DROP TABLE described_unit");
        }

        List<Unit> candidates = List.of(Unit.of("a.java", "a", "A"), Unit.of("b.java", "b", "A"));
        assertEquals(candidates, units.outstanding(candidates, 5),
            "an SQL failure answers the candidates unfiltered, as before");
        assertEquals(Map.of(), units.describedPerBundle(),
            "an SQL failure answers an empty map, as before");
        assertEquals(2L, units.failedWrites(), "each dropped read is counted");
    }

    @Test
    @DisplayName("28h z191 part 3: the content hash is the lowercase SHA-256 hex digest of the text, empty for null, and has the shape the closing verb accepts")
    void theHashIsTheLowercaseSha256HexDigest() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DescribedUnits.hash("abc"));
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            DescribedUnits.hash(""));
        assertEquals("", DescribedUnits.hash(null));
        assertTrue(DescribedUnits.hasHashShape(DescribedUnits.hash("abc")),
            "a hash this class produced has the shape it accepts");
    }

    @Test
    @DisplayName("28h z191 part 3: on a healthy store done answers true for a good write and false for a blank unit")
    void doneAnswersTrueForAGoodWriteAndFalseForABlankUnit() {
        DescribedUnits units = new DescribedUnits(() -> store);
        assertEquals(true, units.done("good/Unit.java", DescribedUnits.hash("good"), "A"),
            "a good write is reported as written");
        assertEquals(false, units.done(" ", DescribedUnits.hash("blank"), "A"),
            "a blank unit is refused and reported as not written");
        assertEquals(Map.of("A", 1L), units.describedPerBundle(), "only the good write is held");
    }

    @Test
    @DisplayName("28h z191 part 3: a limit of zero or less answers an empty list before any read, on a store its owner closed")
    void aLimitOfZeroOrLessAnswersEmptyWithoutReadingAClosedStore() {
        H2ExperienceStore closed = store;
        closed.close();
        store = null;
        DescribedUnits units = new DescribedUnits(() -> closed);
        List<Unit> candidates = List.of(Unit.of("a.java", "a", "A"), Unit.of("b.java", "b", "A"));

        assertEquals(List.of(), units.outstanding(candidates, 0), "a limit of zero reads nothing");
        assertEquals(List.of(), units.outstanding(candidates, -1), "a negative limit reads nothing");
        assertEquals(0L, units.failedWrites(), "nothing was read, so no drop");
    }

    @Test
    @DisplayName("28h z191 part 3: with a limit of two, three undescribed candidates answer exactly the first two in the caller's order")
    void aLimitOfTwoAnswersExactlyTheFirstTwoOfThreeCandidates() {
        DescribedUnits units = new DescribedUnits(() -> store);
        Unit first = Unit.of("one.java", "one", "A");
        Unit second = Unit.of("two.java", "two", "A");
        Unit third = Unit.of("three.java", "three", "A");

        List<Unit> out = units.outstanding(List.of(first, second, third), 2);
        assertEquals(List.of(first, second), out,
            () -> "exactly the first two, in the caller's order: " + out);
    }

    @Test
    @DisplayName("28h z191 part 3: the hash shape is exactly 64 characters of 0-9 and a-f: null and a wrong length are refused, the ends of both ranges are accepted")
    void theHashShapeNeedsExactlySixtyFourHexCharacters() {
        assertEquals(false, DescribedUnits.hasHashShape(null), "null is not a hash");
        assertEquals(false, DescribedUnits.hasHashShape("a".repeat(63)), "63 characters are too few");
        assertEquals(false, DescribedUnits.hasHashShape("a".repeat(65)), "65 characters are too many");
        for (char edge : new char[] {'0', '9', 'a', 'f'}) {
            assertEquals(true, DescribedUnits.hasHashShape(String.valueOf(edge).repeat(64)),
                "64 characters of '" + edge + "' are a hash");
        }
    }

    @Test
    @DisplayName("28h z191 part 3: a 64-character string with one character outside 0-9 and a-f is refused wherever that character sits, first or last, next to each range's edge")
    void aSingleNonHexCharacterIsRefusedAtEitherEnd() {
        for (char bad : new char[] {'g', ':', '/', '`', 'G', 'A'}) {
            String last = "0".repeat(63) + bad;
            String first = bad + "0".repeat(63);
            assertEquals(false, DescribedUnits.hasHashShape(last),
                "'" + bad + "' as the last character is not hex: " + last);
            assertEquals(false, DescribedUnits.hasHashShape(first),
                "'" + bad + "' as the first character is not hex: " + first);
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
        Thread reader = new Thread(task, "described-units-reader");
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
