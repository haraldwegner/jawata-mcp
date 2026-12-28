package org.jawata.spi.host;

import java.util.List;

/**
 * Per-call outcome of reconciling the workspace with the disk, for the dispatch log + the
 * workspace-scope benchmark. Sprint 26: {@code refreshedPaths} carries WHICH source files
 * changed (bounded by the reconciler that writes it) — the watch engine's delta.
 * Sprint 28k (E3): moved out of {@code StrictDiskSync} unchanged, so a host can report it.
 * Sprint 28h S14: {@code changedBuildFiles} names the build files (the absolute paths of a {@code pom.xml}, {@code build.gradle},
 * {@code .classpath} or {@code MANIFEST.MF}) that changed, appeared or went since the last call; they are named and never reconciled,
 * because re-importing a project is the caller's decision.
 */
public record SyncReport(boolean skipped, int newProjects, int refreshedFiles,
                         int builtProjects, long scanNanos, long totalNanos,
                         boolean fullBuild, List<String> refreshedPaths, List<String> changedBuildFiles) {
    /**
     * Builds a report with no refreshed paths and no changed build files, by delegating to the
     * canonical constructor with empty lists.
     *
     * @param skipped        whether the reconcile was skipped
     * @param newProjects    the number of projects that appeared
     * @param refreshedFiles the number of source files refreshed
     * @param builtProjects  the number of projects built
     * @param scanNanos      the time spent scanning, in nanoseconds
     * @param totalNanos     the total time, in nanoseconds
     * @param fullBuild      whether the reconcile was a full build
     */
    public SyncReport(boolean skipped, int newProjects, int refreshedFiles,
                      int builtProjects, long scanNanos, long totalNanos,
                      boolean fullBuild) {
        this(skipped, newProjects, refreshedFiles, builtProjects, scanNanos,
            totalNanos, fullBuild, List.of());
    }

    /**
     * Reports whether the reconcile changed anything, which is true when a new project appeared or
     * a source file was refreshed.
     *
     * @return true when {@code newProjects} or {@code refreshedFiles} is greater than zero
     */
    public boolean reconciled() {
        return newProjects > 0 || refreshedFiles > 0;
    }

    /**
     * Builds a report with the refreshed paths and no changed build files, by delegating to the
     * canonical constructor with an empty list of build files.
     *
     * @param skipped        whether the reconcile was skipped
     * @param newProjects    the number of projects that appeared
     * @param refreshedFiles the number of source files refreshed
     * @param builtProjects  the number of projects built
     * @param scanNanos      the time spent scanning, in nanoseconds
     * @param totalNanos     the total time, in nanoseconds
     * @param fullBuild      whether the reconcile was a full build
     * @param refreshedPaths the absolute paths of the source files that changed
     */
    public SyncReport(boolean skipped, int newProjects, int refreshedFiles, int builtProjects, long scanNanos, long totalNanos, boolean fullBuild, List<String> refreshedPaths) {
        this(skipped, newProjects, refreshedFiles, builtProjects, scanNanos, totalNanos, fullBuild, refreshedPaths, List.of());
    }
}
