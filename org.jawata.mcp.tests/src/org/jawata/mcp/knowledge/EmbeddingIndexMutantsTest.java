package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.learn.ToolExperience;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/**
 * The EmbeddingIndex mutants that survived the 2026-12-04 gate. Each test names the
 * survivor line and mutator it kills. A missing embedder skips the test.
 */
public class EmbeddingIndexMutantsTest {

    @Test
    @DisplayName("EmbeddingIndex:116 NegateConditionalsMutator, EmbeddingIndex:111 NegateConditionalsMutator: forStore of an H2 store returns an index when the embedder is available")
    void forStoreOfAnH2StoreReturnsAnIndexWhenTheEmbedderIsAvailable() {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — forStore's available arm did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            assertNotNull(EmbeddingIndex.forStore(store),
                "an H2 store carries an index when the embedder is available");
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("EmbeddingIndex:111 NegateConditionalsMutator: forStore of a store that is not an H2 store returns null, and a recovering wrapper of an H2 store returns an index")
    void forStoreOfAStoreThatIsNotAnH2StoreReturnsNull() {
        assertNull(EmbeddingIndex.forStore(new UnreadableStore()),
            "a store that is not an H2 store carries no index");

        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the recovering wrapper's index did NOT run: " + svc.unavailableReason());
        int running = recoveryThreads();
        RecoveringExperienceStore recovering = new RecoveringExperienceStore(
            "mutant probe", () -> { throw new IllegalStateException("left closed"); }, 60_000L);
        try {
            assertTrue(recovering.currentDelegate() instanceof H2ExperienceStore,
                "the delegate the index unwraps is an H2 store");
            assertNotNull(EmbeddingIndex.forStore(recovering),
                "a recovering store whose delegate is an H2 store carries an index");
        } finally {
            recovering.close();
        }
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
        while (recoveryThreads() > running && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertEquals(running, recoveryThreads(), "the recovery thread is not left running");
    }

    /** Threads the recovering store's constructor starts. close() interrupts them. */
    private static int recoveryThreads() {
        int n = 0;
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if ("jawata-store-recovery".equals(thread.getName()) && thread.isAlive()) {
                n++;
            }
        }
        return n;
    }

    @Test
    @DisplayName("EmbeddingIndex:136 EmptyObjectReturnValsMutator: nearestEntries returns the one embedded entry's id")
    void nearestEntriesReturnsTheEmbeddedEntrysId() {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — nearestEntries did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            String summary = "the embedding index returns this stored entry by cosine";
            String id = putEntry(store, summary);
            new EmbeddingIndex(store, svc).drain();
            List<EmbeddingIndex.Hit> hits = new EmbeddingIndex(store, svc)
                .nearestEntries(summary, 12, Double.NEGATIVE_INFINITY);
            assertEquals(List.of(id), hits.stream().map(EmbeddingIndex.Hit::id).toList(),
                "the embedded entry's id, not an empty list");
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("EmbeddingIndex:197 ConditionalsBoundaryMutator: a hit whose score equals the floor is still returned")
    void aScoreEqualToTheFloorIsStillReturned() {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the floor comparison did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            String kept = "the floor keeps a hit whose score is exactly the floor";
            String keptId = putEntry(store, kept);
            putEntry(store, "qqqq xxxx zzzz unrelated marble quarry");
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            index.drain();
            EmbeddingIndex.Hit hit = index.nearestEntries(kept, 12, Double.NEGATIVE_INFINITY)
                .stream().filter(h -> h.id().equals(keptId)).findFirst().orElseThrow();
            List<String> atFloor = index.nearestEntries(kept, 12, hit.score()).stream()
                .map(EmbeddingIndex.Hit::id).toList();
            assertTrue(atFloor.contains(keptId),
                "a score equal to the floor is kept, score " + hit.score());
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("EmbeddingIndex:201 VoidMethodCallMutator: nearestEntries returns the best score first, and k of 1 is the best hit")
    void hitsComeBackBestScoreFirst() throws Exception {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the score ordering did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            String worseText = "qqqq xxxx zzzz unrelated marble quarry";
            String bestText = "the best match is the entry whose text is this cue";
            String worseId = putEntry(store, worseText);
            String bestId = putEntry(store, bestText);
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            index.drain();
            try (PreparedStatement ps = store.sharedConnection()
                    .prepareStatement("UPDATE experience_entry SET id = ? WHERE id = ?")) {
                ps.setString(1, "0-worse");
                ps.setString(2, worseId);
                assertEquals(1, ps.executeUpdate(), "the worse row's id");
                ps.setString(1, "1-best");
                ps.setString(2, bestId);
                assertEquals(1, ps.executeUpdate(), "the best row's id");
            }
            assertEquals(List.of("0-worse", "1-best"), idsInScanOrder(store),
                "the scan reads the worse match first");
            List<EmbeddingIndex.Hit> hits = index.nearestEntries(bestText, 12, Double.NEGATIVE_INFINITY);
            assertEquals(List.of("1-best", "0-worse"),
                hits.stream().map(EmbeddingIndex.Hit::id).toList(),
                "best score first");
            assertTrue(hits.get(0).score() > hits.get(1).score(),
                "the scores descend, were " + hits);
            assertEquals("1-best",
                index.nearestEntries(bestText, 1, Double.NEGATIVE_INFINITY).get(0).id(),
                "k of 1 is the best hit");
        } finally {
            store.close();
        }
    }

    /** The order {@code vectorsOf} reads: no ORDER BY. */
    private static List<String> idsInScanOrder(H2ExperienceStore store) throws Exception {
        List<String> ids = new ArrayList<>();
        try (PreparedStatement ps = store.sharedConnection().prepareStatement(
                "SELECT id FROM experience_entry WHERE embedding IS NOT NULL"
                    + " AND status NOT IN ('rejected', 'superseded')");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                ids.add(rs.getString(1));
            }
        }
        return ids;
    }

    @Test
    @DisplayName("EmbeddingIndex:717 VoidMethodCallMutator, EmbeddingIndex:719 NegateConditionalsMutator: embeddedCount is the current-identity rows, and an empty store is 0")
    void embeddedCountIsTheCurrentIdentityRows() {
        EmbeddingService svc = EmbeddingService.shared();
        H2ExperienceStore empty = H2ExperienceStore.openMemory();
        try {
            assertEquals(0L, new EmbeddingIndex(empty, svc).embeddedCount("experience_entry"),
                "an empty store is 0, not -1");
        } finally {
            empty.close();
        }
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the counts of embedded rows did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            putEntry(store, "one embedded entry about the count");
            putEntry(store, "a second embedded entry about the count");
            new ToolExperienceStore(store).append(new ToolExperience(
                "s1", "extract com.foo.Bar#baz method", "extract", "reverted", "{}"));
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            index.drain();
            assertEquals(2L, index.embeddedCount("experience_entry"), "two entries");
            assertEquals(1L, index.embeddedCount("tool_experience"), "one tool row");
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("EmbeddingIndex:659 NegateConditionalsMutator: with symptoms on, plain-identity entry rows count as 0 and tool rows still count")
    void plainIdentityEntriesCountAsZeroWhenSymptomsAreOn() {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the symptoms identity did NOT run: " + svc.unavailableReason());
        String key = SettingKeys.EMBED_SYMPTOMS.name();
        String previous = System.getProperty(key);
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            putEntry(store, "an entry embedded under the plain identity");
            putEntry(store, "a second entry embedded under the plain identity");
            new ToolExperienceStore(store).append(new ToolExperience(
                "s1", "extract com.foo.Bar#baz method", "extract", "reverted", "{}"));
            new EmbeddingIndex(store, svc).drain();
            System.setProperty(key, "true");
            assertTrue(SettingKeys.EMBED_SYMPTOMS.flag(), "the symptoms arm is on");
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            assertEquals(0L, index.embeddedCount("experience_entry"),
                "plain-identity entry rows are not the symptoms identity");
            assertEquals(1L, index.embeddedCount("tool_experience"),
                "tool rows keep the plain identity");
        } finally {
            if (previous == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, previous);
            }
            store.close();
        }
    }

    @Test
    @DisplayName("EmbeddingIndex:660 NegateConditionalsMutator: with the symptoms setting off, two embedded entries count as 2")
    void embeddedEntriesCountWhenSymptomsAreOff() {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the plain identity count did NOT run: " + svc.unavailableReason());
        String key = SettingKeys.EMBED_SYMPTOMS.name();
        String previous = System.getProperty(key);
        System.clearProperty(key);
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            assertTrue(!SettingKeys.EMBED_SYMPTOMS.flag(), "the symptoms arm is off");
            putEntry(store, "an entry embedded with the symptoms setting off");
            putEntry(store, "a second entry embedded with the symptoms setting off");
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            index.drain();
            assertEquals(2L, index.embeddedCount("experience_entry"),
                "two entries under the plain identity, not 0");
        } finally {
            if (previous == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, previous);
            }
            store.close();
        }
    }

    @Test
    @DisplayName("EmbeddingIndex:601 NegateConditionalsMutator, 604 NegateConditionalsMutator (both), 607 NegateConditionalsMutator (both), 648 NegateConditionalsMutator: a change behind the index that moves neither stamp, count nor identity is not re-read")
    void theVectorsAreNotReReadWhileTheKeyHolds() throws Exception {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the vectors cache did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            String textX = "the cached vectors still hold this entry";
            String idX = putEntry(store, textX);
            String idOther = putEntry(store, "qqqq xxxx zzzz unrelated marble quarry");
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            index.drain();
            List<String> first = idsOf(index.nearestEntries(textX, 12, Double.NEGATIVE_INFINITY));
            assertTrue(first.contains(idX) && first.contains(idOther),
                "both entries answer before the change, were " + first);
            String stampBefore = store.changeStamp();
            long embeddedBefore = index.embeddedCount("experience_entry");

            try (PreparedStatement ps = store.sharedConnection().prepareStatement(
                    "UPDATE experience_entry SET status = 'rejected' WHERE id = ?")) {
                ps.setString(1, idX);
                assertEquals(1, ps.executeUpdate(), "the raw update reached entry X");
            }
            assertEquals(stampBefore, store.changeStamp(),
                "a raw update leaves updated_at, so the change stamp does not move");
            assertEquals(embeddedBefore, index.embeddedCount("experience_entry"),
                "the embedded count does not move");

            List<String> second = idsOf(index.nearestEntries(textX, 12, Double.NEGATIVE_INFINITY));
            assertTrue(second.contains(idX),
                "while entries and vectors are unchanged the cached vectors answer, were " + second);
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("EmbeddingIndex:601 NegateConditionalsMutator, 604 NegateConditionalsMutator (both), 607 NegateConditionalsMutator (both), 648 NegateConditionalsMutator: a change through the store's own API is read at the next call")
    void theVectorsAreReReadWhenTheStoreChanges() {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the vectors re-read did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            String textX = "the rejected entry leaves the answer";
            String idX = putEntry(store, textX);
            String idOther = putEntry(store, "qqqq xxxx zzzz unrelated marble quarry");
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            index.drain();
            assertTrue(idsOf(index.nearestEntries(textX, 12, Double.NEGATIVE_INFINITY)).contains(idX),
                "entry X answers before it is rejected");

            String stampBefore = store.changeStamp();
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            do {
                assertTrue(store.setStatus(idX, "rejected"), "the status was set");
            } while (stampBefore.equals(store.changeStamp()) && System.nanoTime() < deadline);
            assertTrue(!stampBefore.equals(store.changeStamp()),
                "a write through the store moves the change stamp");
            List<String> afterReject = idsOf(index.nearestEntries(textX, 12, Double.NEGATIVE_INFINITY));
            assertTrue(!afterReject.contains(idX), "the rejected entry is gone, were " + afterReject);
            assertTrue(afterReject.contains(idOther), "the other entry stays, were " + afterReject);

            String idNew = putEntry(store, "a new entry written after the cache was filled");
            index.drain();
            List<String> afterPut = idsOf(index.nearestEntries(textX, 12, Double.NEGATIVE_INFINITY));
            assertTrue(afterPut.contains(idNew), "the new entry answers, were " + afterPut);
            assertTrue(!afterPut.contains(idX), "the rejected entry stays gone, were " + afterPut);
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("EmbeddingIndex:601 NegateConditionalsMutator: entry vectors and tool-experience vectors are never mixed, in either call order")
    void entryAndToolExperienceVectorsStaySeparate() throws Exception {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the table separation did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            String entryText = "the entry lane answers with the entry only";
            String entryId = putEntry(store, entryText);
            new ToolExperienceStore(store).append(new ToolExperience(
                "s1", "extract com.foo.Bar#baz method", "extract", "reverted", "{}"));
            String toolId;
            try (PreparedStatement ps = store.sharedConnection()
                    .prepareStatement("SELECT id FROM tool_experience");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next(), "the tool row is stored");
                toolId = rs.getString(1);
            }
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            index.drain();

            assertEquals(List.of(entryId),
                idsOf(index.nearestEntries(entryText, 12, Double.NEGATIVE_INFINITY)),
                "entries first: only the entry");
            assertEquals(List.of(toolId),
                idsOf(index.nearestToolExperience(entryText, 12, Double.NEGATIVE_INFINITY)),
                "then the tool row: only the tool row");
            assertEquals(List.of(toolId),
                idsOf(index.nearestToolExperience(entryText, 12, Double.NEGATIVE_INFINITY)),
                "tool rows first: only the tool row");
            assertEquals(List.of(entryId),
                idsOf(index.nearestEntries(entryText, 12, Double.NEGATIVE_INFINITY)),
                "then the entry: only the entry");
        } finally {
            store.close();
        }
    }

    private static List<String> idsOf(List<EmbeddingIndex.Hit> hits) {
        return hits.stream().map(EmbeddingIndex.Hit::id).toList();
    }

    private static String putEntry(H2ExperienceStore store, String summary) {
        return store.put(ExperienceEntry.candidate(
            SymbolFact.of("domain_fact", summary, Confidence.MEDIUM)
                .symbol("org.jawata.mcp.knowledge.EmbeddingIndex")
                .build()));
    }
}
