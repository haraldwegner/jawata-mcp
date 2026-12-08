package org.jawata.mcp.execution;

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which hire wrote which file (28h z120). A hire's changed files are what changed in the tree while it ran, which holds the work of every
 * hire that ran beside it; what a hire wrote itself is what its tool calls and its brain's own editor named, and a commit for one hire reads
 * this to leave another's files out. A write a brain made through its own shell is seen by neither and is recorded for nobody.
 */
public final class WrittenFiles {

    private static final WrittenFiles SHARED = new WrittenFiles();

    /** The store hires record into and a commit reads. */
    public static WrittenFiles shared() {
        return SHARED;
    }

    private final Map<String, Set<String>> byPlan = new ConcurrentHashMap<>();

    /** Keeps these paths as written by the hire of this plan. */
    public void record(String planId, Collection<String> paths) {
        if (planId == null || planId.isBlank()) {
            return;
        }
        for (String path : paths) {
            if (path != null && !path.isBlank()) {
                byPlan.computeIfAbsent(planId, id -> ConcurrentHashMap.newKeySet()).add(path.replace('\\', '/'));
            }
        }
    }

    /** A copy of the paths recorded as written by the hire of this plan; empty for a null, blank or unknown plan id. */
    public Set<String> writtenBy(String planId) {
        if (planId == null || planId.isBlank()) {
            return Set.of();
        }
        Set<String> written = byPlan.get(planId);
        return written == null ? Set.of() : Set.copyOf(written);
    }

    /** The plans recorded as writing this file of the repository at {@code top}; none when no hire is recorded for it. */
    public Set<String> writersOf(Path top, String changed) {
        Path file = top.resolve(changed).normalize();
        String relative = changed.replace('\\', '/');
        Set<String> writers = new LinkedHashSet<>();
        byPlan.forEach((plan, paths) -> {
            if (paths.stream().anyMatch(written -> names(written, file, relative))) {
                writers.add(plan);
            }
        });
        return writers;
    }

    /**
     * The files the hire of this plan wrote that the census of {@code top} cannot see (28h-bugfixes 1a, M4a): rooted paths outside it, and
     * relative ones that name no file of it. A write a shell made is recorded by nobody and is not among them.
     */
    public java.util.List<String> outside(String planId, Path top, Collection<String> inTree) {
        Path root = OwnWrites.placeOf(top.toString());
        java.util.List<String> outside = new java.util.ArrayList<>();
        for (String written : byPlan.getOrDefault(planId, Set.of())) {
            boolean elsewhere = Path.of(written).getRoot() != null ? !OwnWrites.placeOf(written).startsWith(root)
                : !java.nio.file.Files.exists(top.resolve(written)) && inTree.stream().noneMatch(changed -> names(written, top.resolve(changed), changed));
            if (elsewhere) {
                outside.add(written);
            }
        }
        java.util.Collections.sort(outside);
        return outside;
    }

    /** A rooted path names the one file it is; a relative one, which a tool gives from its project's folder, names a file it ends. */
    private static boolean names(String written, Path file, String relative) {
        // both sides by their real place: git names a file through no link and no short folder name, and a writer may use either. Rooted
        // rather than absolute, so a path from the root with no drive letter also names one file on Windows (28h z120).
        if (Path.of(written).getRoot() != null) {
            return OwnWrites.placeOf(written).equals(OwnWrites.placeOf(file.toString()));
        }
        return relative.equals(written) || relative.endsWith("/" + written);
    }

    /** Drops the record that the hire of this plan wrote the file {@code changed} of {@code top}, absolute or relative; a null or blank plan id does nothing. */
    public void forget(String planId, Path top, String changed) {
        if (planId == null || planId.isBlank()) {
            return;
        }
        Set<String> paths = byPlan.get(planId);
        if (paths == null) {
            return;
        }
        Path file = top.resolve(changed).normalize();
        String relative = changed.replace('\\', '/');
        paths.removeIf(written -> names(written, file, relative));
        if (paths.isEmpty()) {
            byPlan.remove(planId, paths);
        }
    }
}
