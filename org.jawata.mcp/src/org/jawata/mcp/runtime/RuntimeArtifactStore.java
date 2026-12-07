package org.jawata.mcp.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 24 (D5/D16) — what a runtime session leaves behind: replay captures,
 * heap dumps, flight recordings, incident bundles. Mirrors Sprint 23's
 * {@code CoverageStore}, generalized over the kind of artifact.
 *
 * <p>Two properties are the point. <b>Provenance</b>: every artifact carries a
 * manifest saying what produced it, from which session, against which target,
 * and when — an artifact whose origin is unknown is evidence of nothing.
 * <b>Expiry and explicit delete</b>: heap dumps are gigabytes; a store that only
 * grows is a disk-full incident with a delay fuse.</p>
 */
public final class RuntimeArtifactStore {

    private static final Logger log = LoggerFactory.getLogger(RuntimeArtifactStore.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    public static final String MANIFEST_FILE = "manifest.json";

    /** A week: long enough to finish an investigation, short enough not to fill a disk. */
    public static final long DEFAULT_TTL_MILLIS = 7L * 24 * 60 * 60 * 1000;

    /**
     * How long a manifest-less directory is left alone before it counts as an ABANDONED
     * capture. A bundle being written right now has no manifest either (it is written last,
     * so that a half-written bundle is never mistaken for evidence) — this window is what
     * keeps the sweeper from deleting a capture out from under itself.
     */
    public static final long ORPHAN_GRACE_MILLIS = 60L * 60 * 1000;

    private final Path root;

    /**
     * @param root the folder the host keeps debug and profile artifacts in ({@code EngineDirectories#runtimeDir})
     */
    public RuntimeArtifactStore(Path root) {
        this.root = root;
    }

    /** {@code <kind>-<millis>-<rand>} — sorts newest-last by name, so listing reverses it. */
    public String newArtifactId(String kind) {
        return kind + "-" + System.currentTimeMillis() + "-"
            + UUID.randomUUID().toString().substring(0, 8);
    }

    public Path createArtifactDir(String artifactId) throws IOException {
        // Housekeep on the way in, not only when someone happens to look: a session that
        // stores artifacts for a week and never calls `artifacts` must still not fill a disk.
        // (Swept BEFORE the new dir exists, so this can never touch the artifact being made.)
        sweep();
        Path dir = root.resolve(artifactId);
        Files.createDirectories(dir);
        return dir;
    }

    /**
     * Store an artifact: its directory, its files (already written there by the
     * caller), and the manifest that says where it came from.
     *
     * <p>The manifest is stamped with {@code createdMillis} and {@code expiresMillis}
     * if the caller did not set them. Provenance the caller must supply — we will not
     * invent it.</p>
     */
    public void writeManifest(String artifactId, Map<String, Object> provenance) throws IOException {
        Map<String, Object> manifest = new LinkedHashMap<>(provenance);
        manifest.put("artifactId", artifactId);
        manifest.putIfAbsent("createdMillis", System.currentTimeMillis());
        manifest.putIfAbsent("expiresMillis",
            ((Number) manifest.get("createdMillis")).longValue() + DEFAULT_TTL_MILLIS);
        Path file = root.resolve(artifactId).resolve(MANIFEST_FILE);
        Files.createDirectories(file.getParent());
        JSON.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), manifest);
    }

    @SuppressWarnings("unchecked")
    public Optional<Map<String, Object>> readManifest(String artifactId) {
        Path file = root.resolve(artifactId).resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(JSON.readValue(file.toFile(), Map.class));
        } catch (IOException e) {
            log.warn("unreadable runtime manifest {}: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * When an id was made, read from its {@code <kind>-<millis>-<rand>} form; {@code Long.MIN_VALUE} for an id that does not
     * have that form, so it sorts as oldest and is then ordered by name. Ordering by name alone put every {@code jfr-sample}
     * ahead of every {@code heap-dump} whatever their ages, so the first page of a listing hid the newest artifact of a kind
     * that sorts earlier in the alphabet.
     */
    private static long madeAtMillis(String artifactId) {
        String[] parts = artifactId.split("-");
        if (parts.length < 3) {
            return Long.MIN_VALUE;
        }
        try {
            return Long.parseLong(parts[parts.length - 2]);
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
    }

    /** All artifact ids, newest first. Only manifested dirs count — a half-written one is not an artifact. */
    public List<String> list() {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> dirs = Files.list(root)) {
            // D5 (Sprint 28e): NOT isRegularFile, which folds "cannot determine" into
            // "no manifest" and so DROPPED an artifact whose directory could not be read
            // — making it invisible to every caller rather than merely unmeasurable.
            // manifestMissing answers three ways; only a CONFIRMED absence excludes.
            //
            // This is the half UnreadableArtifactIsReportedTest recorded as surviving:
            // its third case carried an assumeTrue saying list() drops the artifact so no
            // row exists to describe. That assumption is what this removes.
            return dirs.filter(Files::isDirectory)
                .filter(d -> manifestMissing(d) != Boolean.TRUE)
                .map(d -> d.getFileName().toString())
                .sorted(Comparator.<String>comparingLong(RuntimeArtifactStore::madeAtMillis)
                    .thenComparing(Comparator.<String>naturalOrder())
                    .reversed())
                .toList();
        } catch (IOException e) {
            log.warn("cannot list runtime store {}: {}", root, e.getMessage());
            return List.of();
        }
    }

    /** The default and the most a listing returns in one answer; a row is about 2.6 KB, so 25 stay under what a client takes. */
    public static final int LISTING_DEFAULT = 10;
    public static final int LISTING_MAX = 25;

    /**
     * One page of the artifact listing, newest first, for the tools that show it to a person or an agent. Stage 11 (dogfood): a
     * store holding a week of hired runs listed 1,972 artifacts, 4.97 MB, in one answer, which the client refused. The answer says
     * how many the store holds, which page this is and whether more follow, so a short page is never read as the whole.
     *
     * @param offset how many of the newest to skip
     * @param limit  how many to return, clamped to 1 to {@value #LISTING_MAX}
     * @return the page with {@code count} (all the store holds), {@code returned}, {@code offset}, {@code limit}, {@code hasMore}
     *     and {@code root}
     */
    public Map<String, Object> listing(int offset, int limit) {
        sweep();
        List<String> ids = list();
        int from = Math.min(Math.max(offset, 0), ids.size());
        int size = Math.min(Math.max(limit, 1), LISTING_MAX);
        int to = Math.min(from + size, ids.size());
        List<Map<String, Object>> page = new ArrayList<>();
        for (String id : ids.subList(from, to)) {
            page.add(describe(id));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("artifacts", page);
        data.put("count", ids.size());
        data.put("returned", page.size());
        data.put("offset", from);
        data.put("limit", size);
        data.put("hasMore", to < ids.size());
        data.put("root", root.toString());
        return data;
    }

    private Map<String, Object> describe(String id) {
        Map<String, Object> row = new LinkedHashMap<>(readManifest(id).orElse(Map.of()));
        // D5: the size travels as a number only when one was actually taken. A caller
        // deciding what to delete must not read "could not look" as "takes no space".
        java.util.OptionalLong bytes = sizeOf(id);
        if (bytes.isPresent()) {
            row.put("bytes", bytes.getAsLong());
        } else {
            row.put("bytesUnavailable", "the artifact directory could not be walked");
        }
        row.put("expired", isExpired(id));
        return row;
    }

    /**
     * Is this artifact here? {@code false} means a CONFIRMED absence.
     *
     * <p>D5 (Sprint 28e). This read {@code Files.isRegularFile}, the same fold {@code list()}
     * was just changed to stop making — so it answered "no such artifact" about one whose
     * directory merely could not be read. That mattered more than an ordinary instance:
     * {@link #delete(String)}'s own javadoc names THIS method as the way to tell an absent
     * artifact from one that survived, so the remedy routed through an unfixed copy of the
     * defect it was prescribed for. Found by the architect watch over this checkpoint.</p>
     */
    public boolean exists(String artifactId) {
        return manifestMissing(root.resolve(artifactId)) != Boolean.TRUE;
    }

    public boolean isExpired(String artifactId) {
        return readManifest(artifactId)
            .map(m -> m.get("expiresMillis"))
            .filter(Number.class::isInstance)
            .map(v -> ((Number) v).longValue() < System.currentTimeMillis())
            .orElse(false);
    }

    /**
     * On-disk size of an artifact, or EMPTY when the directory could not be walked.
     *
     * <p>D5 (Sprint 28e): this returned {@code 0} on failure — the same answer an EMPTY
     * artifact gives. A caller deciding what to delete could not tell "this takes no space"
     * from "I could not look", and both are well-formed numbers, which is why nothing ever
     * caught it. An absence reported as an emptiness, in a number rather than a message.</p>
     *
     * <p><b>This paragraph used to read</b> <i>"The per-file 0 inside the sum is a different
     * case and stays: a file that vanished mid-walk contributes nothing to a total, which is
     * true."</i> It was written when that was so, and the next commit made it false without
     * touching it — the per-file catch now throws, so the whole call answers EMPTY rather
     * than a total short by a file. A javadoc false about the code twelve lines beneath it,
     * created by the pass whose subject is that defect and found by the architect watch, not
     * by me. It is left visible rather than quietly replaced.</p>
     *
     * <p>What holds now: a file that cannot be sized — vanished mid-walk, or unreadable —
     * makes the TOTAL unknowable, and an unknowable total is reported as absent.</p>
     */
    public java.util.OptionalLong sizeOf(String artifactId) {
        Path dir = root.resolve(artifactId);
        if (!Files.isDirectory(dir)) {
            // Not a failure to read — there is genuinely nothing there.
            return java.util.OptionalLong.of(0);
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            return java.util.OptionalLong.of(walk.filter(Files::isRegularFile).mapToLong(p -> {
                try {
                    return Files.size(p);
                } catch (IOException e) {
                    // D5 (Sprint 28e): a file whose size cannot be READ must not contribute
                    // 0 to a total that is then returned as a real number. This catch is
                    // one line inside the method whose OUTER catch was changed for exactly
                    // this defect, and it survived the change — so the sum could still be
                    // short by a whole file while answering isPresent().
                    //
                    // Unchecked, so the outer catch below turns the whole call into "no
                    // size taken" rather than "the artifact is smaller than it is". A
                    // partial total is the answer with no honest reading.
                    throw new java.io.UncheckedIOException(e);
                }
            }).sum());
        } catch (IOException | java.io.UncheckedIOException e) {
            log.warn("cannot size runtime artifact {}: {}", dir, e.getMessage());
            return java.util.OptionalLong.empty();
        }
    }

    /**
     * Explicit delete. {@code true} means the artifact is GONE.
     *
     * <p>D5 (Sprint 28e) — this javadoc used to read <i>"false when there was nothing to
     * delete"</i>, and that was false about the code beneath it. {@code false} already had
     * three meanings: the artifact was absent, the tree could not be WALKED, or some file in
     * it could not be deleted ({@code ok = false}). Only the first is "nothing to delete";
     * the other two mean the artifact is STILL THERE, which is the opposite fact.</p>
     *
     * <p>So the contract is stated the way round that is true of every branch: {@code false}
     * means <b>not gone</b> — either it was never here, or it survived. A caller that must
     * tell those apart asks {@link #exists(String)} first; the reason a walk or a delete
     * failed is in the log. <b>The residual is named rather than hidden</b>: this method
     * still cannot tell a caller WHICH of the two it was in its own return, and closing that
     * changes a published return type on two stores — raised at C8, not done here.</p>
     */
    public boolean delete(String artifactId) {
        Path dir = root.resolve(artifactId);
        if (!Files.isDirectory(dir)) {
            return false;
        }
        // 28h-bugfixes 2b_0 S3 (28hb-111): another delete of the same artifact may be removing it at this moment. Every new artifact sweeps
        // the expired ones first, so hires that make their records together delete one expired record together, and a walk that met a file
        // the other delete had just removed threw UncheckedIOException(NoSuchFileException) out of here and failed the hire. A file or folder
        // that is already gone is what this delete wants; any other failure leaves the artifact there and the answer false.
        try {
            Files.walkFileTree(dir, new java.nio.file.SimpleFileVisitor<Path>() {
                @Override
                public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attributes) throws IOException {
                    Files.deleteIfExists(file);
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
                    if (failure instanceof java.nio.file.NoSuchFileException) {
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                    throw failure;
                }

                @Override
                public java.nio.file.FileVisitResult postVisitDirectory(Path folder, IOException failure) throws IOException {
                    if (failure != null && !(failure instanceof java.nio.file.NoSuchFileException)) {
                        throw failure;
                    }
                    Files.deleteIfExists(folder);
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
        } catch (java.nio.file.NoSuchFileException gone) {
            // the folder itself went while this delete started on it
        } catch (IOException e) {
            log.warn("cannot delete runtime artifact {}: {}", dir, e.getMessage());
        }
        return !Files.exists(dir);
    }

    /** Delete every artifact past its expiry; returns the ids actually removed. */
    public List<String> pruneExpired() {
        List<String> pruned = new ArrayList<>();
        for (String id : list()) {
            if (isExpired(id) && delete(id)) {
                pruned.add(id);
            }
        }
        return pruned;
    }

    /**
     * Is this directory's manifest MISSING — {@code TRUE} — genuinely present ({@code FALSE}),
     * or could we not tell ({@code null})?
     *
     * <p>Three answers rather than two, because the caller that decides what to DELETE must be
     * able to act on the third differently. {@code Files.isRegularFile} folds "cannot
     * determine" into "false", which is safe for a lister and destructive for a sweeper.</p>
     */
    private static Boolean manifestMissing(Path dir) {
        Path manifest = dir.resolve(MANIFEST_FILE);
        try {
            return !java.nio.file.Files.readAttributes(manifest,
                java.nio.file.attribute.BasicFileAttributes.class).isRegularFile();
        } catch (java.nio.file.NoSuchFileException e) {
            return Boolean.TRUE;    // genuinely absent — this IS an abandoned capture
        } catch (IOException e) {
            log.warn("cannot tell whether {} has a manifest ({}) — leaving it alone rather than"
                + " sweeping something that may be a real artifact", dir, e.getMessage());
            return null;            // unreadable — NOT evidence of absence
        }
    }

    /**
     * Delete ABANDONED captures: directories with no manifest, older than the grace period.
     *
     * <p>{@link #list} deliberately ignores an unmanifested directory — it is not evidence,
     * because nothing says what it is or where it came from. But that also made it
     * unreachable: it could never be listed, never deleted by id (the caller never learned
     * the id), and never expired (expiry lives in the manifest it does not have). A capture
     * that died part-way through — jcmd failing at the heap dump, say — left its files,
     * possibly gigabytes of them, on disk forever. Invisible is not the same as harmless.</p>
     *
     * <p>The grace period is what makes this safe: a capture in flight has no manifest
     * either, and must never be swept out from under itself.</p>
     */
    public List<String> pruneOrphans() {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        long cutoff = System.currentTimeMillis() - ORPHAN_GRACE_MILLIS;
        List<String> pruned = new ArrayList<>();
        List<Path> orphans = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(root)) {
            dirs.filter(Files::isDirectory)
                // D5 (Sprint 28e) — THIS DECIDES WHAT GETS DELETED, so it must not be a
                // question that answers "no" when it means "I could not tell".
                //
                // `Files.isRegularFile` returns false when the file is absent, is not a
                // regular file, OR it cannot be determined — its own javadoc says so. A
                // directory that became unreadable therefore read as HAVING NO MANIFEST,
                // which is this store's definition of an abandoned capture, and past the
                // grace period it was deleted. "I could not read your manifest" became "you
                // have no manifest" became "delete it": an absence reported as an emptiness,
                // ending in data loss rather than a wrong number.
                .filter(d -> manifestMissing(d) == Boolean.TRUE)
                .forEach(orphans::add);
        } catch (IOException e) {
            log.warn("cannot scan runtime store {} for abandoned captures: {}", root, e.getMessage());
            return List.of();
        }
        for (Path dir : orphans) {
            try {
                if (Files.getLastModifiedTime(dir).toMillis() < cutoff) {
                    String id = dir.getFileName().toString();
                    if (delete(id)) {
                        pruned.add(id);
                        log.info("swept an abandoned capture (no manifest, past the grace "
                            + "period): {}", id);
                    }
                }
            } catch (IOException e) {
                log.warn("cannot age {}: {}", dir, e.getMessage());
            }
        }
        return pruned;
    }

    /**
     * The store's housekeeping, run whenever the store is USED (a new artifact arrives, or
     * someone lists what is there). Expiry and abandoned-capture cleanup are promises this
     * store makes in its own tool descriptions; a promise nothing ever executes is a lie
     * with a delay fuse — see this class's own warning above, and the v2.13.0 audit that
     * found {@code pruneExpired()} with no caller in the entire codebase.
     *
     * @return every id removed, expired and abandoned alike
     */
    public List<String> sweep() {
        List<String> swept = new ArrayList<>(pruneExpired());
        swept.addAll(pruneOrphans());
        return swept;
    }

    public Path root() {
        return root;
    }
}
