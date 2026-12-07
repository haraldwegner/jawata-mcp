package org.jawata.mcp.tools.verification;

import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sprint 24 (D5/D16) — what a runtime session leaves on disk: stored with
 * provenance, listed, expired, and deleted on demand.
 *
 * <p>This closes a gap: the store was part of C7's exit criteria and was not built
 * there. It is built here, because Stage 11's replay captures and phase 3's
 * profiles both land in it.</p>
 */
class RuntimeArtifactStoreTest {

    @TempDir
    Path root;

    @Test
    @DisplayName("store → list → delete, and the manifest says where the artifact came from")
    @SuppressWarnings("unchecked")
    void storeListDelete() throws Exception {
        RuntimeArtifactStore store = new RuntimeArtifactStore(root);
        assertTrue(store.list().isEmpty(), "a fresh store holds nothing");

        String id = store.newArtifactId("replay");
        Path dir = store.createArtifactDir(id);
        Files.writeString(dir.resolve("capture.json"), "{\"violatedAt\": 7}");
        store.writeManifest(id, Map.of(
            "kind", "replay",
            "sessionId", "dbg-abc123",
            "target", "com.example.ReplayApp",
            "files", List.of("capture.json")));

        // LISTED, newest first.
        assertEquals(List.of(id), store.list());
        assertTrue(store.exists(id));

        // PROVENANCE — an artifact whose origin is unknown is evidence of nothing.
        Optional<Map<String, Object>> manifest = store.readManifest(id);
        assertTrue(manifest.isPresent());
        assertEquals("replay", manifest.get().get("kind"));
        assertEquals("dbg-abc123", manifest.get().get("sessionId"));
        assertEquals("com.example.ReplayApp", manifest.get().get("target"));
        assertEquals(id, manifest.get().get("artifactId"));
        assertNotNull(manifest.get().get("createdMillis"), "stamped when stored");
        assertNotNull(manifest.get().get("expiresMillis"), "and given an expiry");

        // SIZE — the caller can see what it is costing them.
        Map<String, Object> described = ((List<Map<String, Object>>) store.listing(0, 1).get("artifacts")).get(0);
        assertTrue(((Number) described.get("bytes")).longValue() > 0, "got: " + described);
        assertEquals(Boolean.FALSE, described.get("expired"));

        // EXPLICIT DELETE — these get large, so nothing disappears by itself except on expiry.
        assertTrue(store.delete(id));
        assertFalse(store.exists(id));
        assertTrue(store.list().isEmpty());
        assertFalse(Files.exists(dir), "the files are gone, not just the manifest");

        // Deleting what is not there is a false, not a crash.
        assertFalse(store.delete(id));
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0 S3 (28hb-111): hires that make their records at the same moment sweep the same expired record, and none of them fails")
    void recordsMadeAtOnceSweepTheSameExpiredOneAndNoneFails() throws Exception {
        // Every new artifact sweeps the expired ones first. When all hires were stopped at once, each made its record at the same moment,
        // so several sweeps deleted one expired record together, and the engine failed while it ran three of the hires with an
        // UncheckedIOException(NoSuchFileException) on that record's proposal.md or manifest.json.
        RuntimeArtifactStore store = new RuntimeArtifactStore(root);
        int makers = 6;
        List<String> failures = new java.util.concurrent.CopyOnWriteArrayList<>();
        for (int round = 0; round < 20; round++) {
            String expired = "proposal-" + (System.currentTimeMillis() - RuntimeArtifactStore.DEFAULT_TTL_MILLIS - 1000) + "-r" + round;
            Path dir = Files.createDirectories(root.resolve(expired));
            for (int file = 0; file < 300; file++) {
                Files.writeString(dir.resolve("part-" + file + ".md"), "a record of a week ago");
            }
            store.writeManifest(expired, Map.of("kind", "proposal", "expiresMillis", System.currentTimeMillis() - 1000));
            java.util.concurrent.CyclicBarrier together = new java.util.concurrent.CyclicBarrier(makers);
            List<Thread> threads = new java.util.ArrayList<>();
            for (int maker = 0; maker < makers; maker++) {
                Thread thread = new Thread(() -> {
                    try {
                        together.await(10, java.util.concurrent.TimeUnit.SECONDS);
                        store.createArtifactDir(store.newArtifactId("proposal"));
                    } catch (Exception | Error e) {
                        failures.add(e.toString());
                    }
                });
                thread.start();
                threads.add(thread);
            }
            for (Thread thread : threads) {
                thread.join(30_000);
            }
            assertFalse(Files.exists(dir), "round " + round + ": the expired record is still there");
        }
        assertTrue(failures.isEmpty(), "making a record failed while another sweep deleted the same expired one: " + failures);
    }

    @Test
    @DisplayName("Stage 11 (dogfood): the listing is a page, newest first, that says how many the store holds and whether more follow")
    @SuppressWarnings("unchecked")
    void theListingIsBoundedAndSaysSo() throws Exception {
        RuntimeArtifactStore store = new RuntimeArtifactStore(root);
        for (int i = 0; i < 30; i++) {
            String id = String.format("dump-%04d", i);
            store.createArtifactDir(id);
            store.writeManifest(id, Map.of("kind", "dump"));
        }

        Map<String, Object> first = store.listing(0, 1000);
        Map<String, Object> rest = store.listing(25, 10);
        Map<String, Object> beyond = store.listing(500, 10);

        assertEquals(30, first.get("count"), "the store holds 30, and the answer says so: " + first.get("count"));
        assertEquals(RuntimeArtifactStore.LISTING_MAX, first.get("returned"), "a limit above the maximum is clamped, not honoured");
        assertEquals(Boolean.TRUE, first.get("hasMore"));
        assertEquals("dump-0029", ((List<Map<String, Object>>) first.get("artifacts")).get(0).get("artifactId"), "newest first");
        assertEquals(5, rest.get("returned"));
        assertEquals(Boolean.FALSE, rest.get("hasMore"));
        assertEquals(0, beyond.get("returned"), "an offset past the end is an empty page, not an error");
        assertEquals(30, beyond.get("count"));
        assertEquals(RuntimeArtifactStore.LISTING_DEFAULT, store.listing(0, RuntimeArtifactStore.LISTING_DEFAULT).get("returned"));
    }

    @Test
    @DisplayName("4.4.17 gate: the newest artifact is on the first page whatever its kind sorts as — a heap dump made after twelve flight recordings is listed first")
    @SuppressWarnings("unchecked")
    void theNewestArtifactLeadsTheListingWhateverItsKind() throws Exception {
        RuntimeArtifactStore store = new RuntimeArtifactStore(root);
        long now = System.currentTimeMillis();
        for (int i = 0; i < 12; i++) {
            String id = "jfr-sample-" + (now - 100_000 + i) + "-aaaa000" + (i % 10);
            store.createArtifactDir(id);
            store.writeManifest(id, Map.of("kind", "jfr-sample"));
        }
        String dump = "heap-dump-" + now + "-bbbb0000";
        store.createArtifactDir(dump);
        store.writeManifest(dump, Map.of("kind", "heap-dump"));

        List<Map<String, Object>> firstPage = (List<Map<String, Object>>) store.listing(0, RuntimeArtifactStore.LISTING_DEFAULT).get("artifacts");

        assertEquals(dump, firstPage.get(0).get("artifactId"),
            "the newest artifact is first; by name it sorted after all twelve recordings and fell off the page: " + firstPage);
        assertEquals(dump, store.list().get(0));
    }

    @Test
    @DisplayName("an expired artifact is pruned; a live one is left alone")
    void expiryPrunesOnlyWhatIsPastIt() throws Exception {
        RuntimeArtifactStore store = new RuntimeArtifactStore(root);

        // Both directories first: creating an artifact now SWEEPS the store (that is the
        // T1.14 fix — housekeeping on ordinary use), so an already-expired artifact would
        // be pruned by the very act of creating the next one. Manifests are written after,
        // which is also the real order of events in a capture.
        String stale = store.newArtifactId("dump");
        store.createArtifactDir(stale);
        String live = store.newArtifactId("dump");
        store.createArtifactDir(live);

        store.writeManifest(stale, Map.of(
            "kind", "dump",
            "expiresMillis", System.currentTimeMillis() - 1_000));   // already past
        store.writeManifest(live, Map.of("kind", "dump"));           // default TTL

        assertTrue(store.isExpired(stale));
        assertFalse(store.isExpired(live));

        assertEquals(List.of(stale), store.pruneExpired());
        assertFalse(store.exists(stale));
        assertTrue(store.exists(live), "an artifact still in its window must survive a prune");
    }

    @Test
    @DisplayName("a half-written artifact — no manifest — is not an artifact")
    void unmanifestedDirectoriesAreNotListed() throws Exception {
        RuntimeArtifactStore store = new RuntimeArtifactStore(root);
        Files.createDirectories(root.resolve("dump-partial"));
        Files.writeString(root.resolve("dump-partial").resolve("heap.hprof"), "truncated");

        assertTrue(store.list().isEmpty(),
            "without a manifest we cannot say what it is or where it came from — "
                + "so we do not offer it as evidence");
    }

    @Test
    @DisplayName("THE PRUNER ACTUALLY RUNS: an expired artifact is gone by ordinary use of the store")
    @SuppressWarnings("unchecked")
    void expiryIsEnforcedByNormalUseNotJustAvailable() throws Exception {
        // Sprint-24 audit: pruneExpired() was correct code with NO production caller
        // anywhere — expiry was metadata that never deleted anything, while the `artifacts`
        // steering told the operator "expired ones are pruned". Week-old multi-GB heap dumps
        // sat forever, and the operator, told pruning happened, never deleted them by hand.
        RuntimeArtifactStore store = new RuntimeArtifactStore(root);

        String stale = store.newArtifactId("dump");
        store.createArtifactDir(stale);
        store.writeManifest(stale, Map.of(
            "kind", "dump", "expiresMillis", System.currentTimeMillis() - 1_000));
        String live = store.newArtifactId("dump");
        store.createArtifactDir(live);
        store.writeManifest(live, Map.of("kind", "dump"));

        // listing() is exactly what profile/debug(action=artifacts) calls. Simply
        // LOOKING at the store must honour the expiry it advertises.
        List<Map<String, Object>> described = (List<Map<String, Object>>) store.listing(0, RuntimeArtifactStore.LISTING_MAX).get("artifacts");

        assertEquals(1, described.size(), "the expired artifact must be gone: " + described);
        assertEquals(live, described.get(0).get("artifactId"));
        assertFalse(store.exists(stale), "and gone from disk, not merely hidden");
        assertTrue(store.exists(live), "while one still inside its window is untouched");
    }

    @Test
    @DisplayName("an ABANDONED capture is not leaked forever — invisible to list() is not invisible to the sweeper")
    void anAbandonedCaptureIsSweptEventually() throws Exception {
        // Sprint-24 audit: a capture that failed part-way (jcmd dies at the heap dump, say)
        // left a dir with NO manifest. list() ignores it — correctly, it is not evidence —
        // so it could never be listed, never be deleted by id (the caller never learns the
        // id), and never be pruned by expiry (expiry lives in the manifest it does not
        // have). A multi-GB heap.hprof could sit there until the disk filled.
        RuntimeArtifactStore store = new RuntimeArtifactStore(root);

        Path abandoned = root.resolve("incident-abandoned");
        Files.createDirectories(abandoned);
        Files.writeString(abandoned.resolve("heap.hprof"), "a very large truncated dump");
        Files.setLastModifiedTime(abandoned,
            java.nio.file.attribute.FileTime.fromMillis(
                System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(2)));

        Path inFlight = root.resolve("incident-in-flight");
        Files.createDirectories(inFlight);   // a capture happening RIGHT NOW

        List<String> swept = store.sweep();

        assertTrue(swept.contains("incident-abandoned"), "the abandoned capture is swept: " + swept);
        assertFalse(Files.exists(abandoned), "and its files are actually gone");
        assertTrue(Files.exists(inFlight),
            "but a capture still in progress is NEVER touched — the grace period exists "
                + "precisely so a sweep cannot delete a bundle being written right now");
    }
}
