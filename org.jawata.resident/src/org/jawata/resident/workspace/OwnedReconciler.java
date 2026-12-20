package org.jawata.resident.workspace;

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IncrementalProjectBuilder;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;
import org.jawata.core.workspace.DiskSyncGuard;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.SyncReport;

/**
 * Sprint 21d (item B) — strict disk sync: run ONCE per tool call at the dispatch seam,
 * BEFORE the tool computes anything, so every answer — search, analysis, refactor
 * change computation, store pointer judgment — reflects the CURRENT working tree.
 *
 * <p>{@link DiskSyncGuard} detects what changed by evidence; this class reconciles it:
 * {@code refreshLocal} on ONLY the changed files (added/deleted files reconcile their
 * nearest existing ancestor container so brand-new package chains materialize), then
 * one build per affected project. A root seen for the first time gets one whole-project
 * reconcile — closing the blind window between model load and first guard pass.
 *
 * <p><b>No opt-out.</b> Correctness is not configurable; the unchanged-tree fast path
 * (scan finds nothing → zero reconcile work) is the only skip, earned per call.
 *
 * <p>Non-final so tests can inject failure (the dispatch layer's WARN-and-proceed
 * crash policy is itself under test).
 */
public class OwnedReconciler implements Reconciler {

    /**
     * Sprint 28k (E6): the headless host's rebuild — each named project refreshed from disk, then built (a clean build
     * first for {@link BuildKind#CLEAN_FULL}). The loaded projects' own handles are used, so a linked source folder is
     * refreshed as the project mounts it. A failing project does not stop the others; it is logged and left out of the
     * answer, as is a name this service does not hold (C1, architect F1). Synchronized with {@link #syncBeforeCall()}, so a
     * rebuild and a per-call sync never overlap a refresh and a build.
     */
    @Override
    public synchronized Set<String> rebuild(BuildScope scope, BuildKind kind, IProgressMonitor monitor) {
        Set<String> built = new LinkedHashSet<>();
        IJdtService s = service.get();
        if (s == null) {
            return built;
        }
        for (LoadedProject loaded : s.allProjects()) {
            IProject project = loaded.javaProject().getProject();
            if (!scope.projects().contains(project.getName())) {
                continue;
            }
            try {
                project.refreshLocal(IResource.DEPTH_INFINITE, monitor);
                if (kind == BuildKind.CLEAN_FULL) {
                    project.build(IncrementalProjectBuilder.CLEAN_BUILD, monitor);
                }
                project.build(kind == BuildKind.INCREMENTAL
                    ? IncrementalProjectBuilder.INCREMENTAL_BUILD : IncrementalProjectBuilder.FULL_BUILD, monitor);
                built.add(project.getName());
            } catch (CoreException e) {
                java.util.logging.Logger.getLogger(OwnedReconciler.class.getName())
                    .warning("rebuild failed on project '" + project.getName() + "': " + e.getMessage());
            }
        }
        return built;
    }

    /** Cap on paths carried in a report — a mass refresh is not a watchable delta. */
    public static final int MAX_REPORTED_PATHS = 50;

    /** Project names whose last build produced error markers (→ next build is FULL). */
    private final Set<String> lastRedProjects = new java.util.HashSet<>();

    private final Supplier<IJdtService> service;
    private final DiskSyncGuard guard = new DiskSyncGuard();

    public OwnedReconciler(Supplier<IJdtService> service) {
        this.service = service;
    }

    /**
     * Scan all loaded projects' roots and reconcile whatever external edits are found.
     * Synchronized: the MCP HTTP transport dispatches on a cached thread pool —
     * concurrent tool calls must not overlap refreshLocal/build or race the snapshot.
     */
    @Override
    public SyncReport syncBeforeCall() throws CoreException {
        // A caller that names no language names no source suffix, so no file is scanned: the suffixes come from the language
        // providers (28h D15), never from a list kept here.
        return syncBeforeCall(Set.of());
    }

    @Override
    public synchronized SyncReport syncBeforeCall(Set<String> sourceExtensions) throws CoreException {
        long t0 = System.nanoTime();
        IJdtService s = service.get();
        if (s == null) {
            return new SyncReport(true, 0, 0, 0, 0, System.nanoTime() - t0, false);
        }
        Collection<LoadedProject> projects = s.allProjects();
        if (projects.isEmpty()) {
            return new SyncReport(true, 0, 0, 0, 0, System.nanoTime() - t0, false);
        }

        Map<Path, LoadedProject> byRoot = new LinkedHashMap<>();
        for (LoadedProject lp : projects) {
            byRoot.put(lp.projectRoot().toAbsolutePath().normalize(), lp);
        }
        DiskSyncGuard.ScanResult scan = guard.scan(byRoot.keySet(), sourceExtensions);

        NullProgressMonitor monitor = new NullProgressMonitor();
        Set<IProject> toBuild = new LinkedHashSet<>();
        int refreshed = 0;
        java.util.List<String> refreshedPaths = new java.util.ArrayList<>();

        for (Path root : scan.newRoots()) {
            LoadedProject lp = byRoot.get(root);
            if (lp != null) {
                IProject prj = lp.javaProject().getProject();
                prj.refreshLocal(IResource.DEPTH_INFINITE, monitor);
                toBuild.add(prj);
            }
        }
        // A build file the scan saw is neither refreshed nor built: a build over the classpath already imported could not apply the edit.
        // Its project is re-imported once the loops are done, when it holds no unsaved buffer (a re-import discards open buffers); a
        // project that does hold one, or that cannot be found, has the file NAMED in the report (28h S14, item d) and the caller decides.
        java.util.List<String> changedBuildFiles = new java.util.ArrayList<>();
        java.util.List<Path> buildFiles = new java.util.ArrayList<>();
        java.util.List<Path> sourceAdded = new java.util.ArrayList<>();
        java.util.List<Path> sourceDeleted = new java.util.ArrayList<>();
        for (Path p : scan.changed()) {
            if (isBuildFile(p)) {
                buildFiles.add(p);
                continue;
            }
            int r = refreshExisting(byRoot, p, toBuild, monitor);
            refreshed += r;
            if (r > 0 && refreshedPaths.size() < MAX_REPORTED_PATHS) {
                refreshedPaths.add(p.toString());
            }
        }
        for (Path p : scan.deleted()) {
            if (isBuildFile(p)) {
                buildFiles.add(p);
                continue;
            }
            sourceDeleted.add(p);
            refreshed += refreshExisting(byRoot, p, toBuild, monitor);
        }
        for (Path p : scan.added()) {
            if (isBuildFile(p)) {
                buildFiles.add(p);
                continue;
            }
            sourceAdded.add(p);
            int r = refreshAdded(byRoot, p, toBuild, monitor);
            refreshed += r;
            if (r > 0 && refreshedPaths.size() < MAX_REPORTED_PATHS) {
                refreshedPaths.add(p.toString());
            }
        }
        // Structure changes (added/deleted files): the JAVA MODEL caches each source
        // root's package-fragment children, and this headless runtime does not
        // repopulate that cache from the resource delta alone (observed live: the
        // diagnostics model walk stayed at N files until an element lookup opened the
        // chain). Closing the source roots drops the stale cache; the model
        // repopulates lazily from the just-refreshed resources.
        if (!sourceAdded.isEmpty() || !sourceDeleted.isEmpty()) {
            Set<LoadedProject> structureChanged = new LinkedHashSet<>();
            for (Path p : sourceAdded) {
                LoadedProject lp = LoadedProject.owning(byRoot.values(), p);
                if (lp != null) {
                    structureChanged.add(lp);
                }
            }
            for (Path p : sourceDeleted) {
                LoadedProject lp = LoadedProject.owning(byRoot.values(), p);
                if (lp != null) {
                    structureChanged.add(lp);
                }
            }
            for (LoadedProject lp : structureChanged) {
                for (IPackageFragmentRoot root : lp.javaProject().getPackageFragmentRoots()) {
                    if (root.getKind() == IPackageFragmentRoot.K_SOURCE) {
                        root.close();
                    }
                }
            }
        }
        refreshed += reimportOrName(s, byRoot, buildFiles, toBuild, changedBuildFiles, refreshedPaths);
        boolean full = decideFullBuild(!sourceAdded.isEmpty() || !sourceDeleted.isEmpty(), toBuild);
        int buildKind = full ? IncrementalProjectBuilder.FULL_BUILD
                             : IncrementalProjectBuilder.INCREMENTAL_BUILD;
        for (IProject prj : toBuild) {
            prj.build(buildKind, monitor);
        }
        recordRedState(toBuild);
        return new SyncReport(false, scan.newRoots().size(), refreshed, toBuild.size(),
            scan.durationNanos(), System.nanoTime() - t0, full,
            java.util.List.copyOf(refreshedPaths), java.util.List.copyOf(changedBuildFiles));
    }

    /**
     * Whether a file the scan saw is a build file. A build file is told by its exact name in
     * {@link org.jawata.core.project.BuildSystem#BUILD_CONFIGURATION_FILES}, whatever suffix the language declared to make the scan see
     * it, so a source file whose name merely ends in a declared name is still a source file.
     */
    private static boolean isBuildFile(Path file) {
        Path name = file.getFileName();
        return name != null && org.jawata.core.project.BuildSystem.BUILD_CONFIGURATION_FILES.contains(name.toString());
    }

    /** A build file the caller is told about, by its absolute path (up to {@link #MAX_REPORTED_PATHS}). */
    private static void note(Path file, java.util.List<String> noted) {
        if (noted.size() < MAX_REPORTED_PATHS) {
            noted.add(file.toString());
        }
    }

    /**
     * The build files a pass saw: the project that owns one is re-imported, once, when it holds no unsaved buffer, and the file is then not
     * named (the caller has nothing left to decide); in every other case the file is named in {@code named} and nothing is done for it.
     *
     * @return how many projects were re-imported
     */
    private int reimportOrName(IJdtService s, Map<Path, LoadedProject> byRoot, java.util.List<Path> buildFiles,
            Set<IProject> toBuild, java.util.List<String> named, java.util.List<String> refreshedPaths) {
        Map<LoadedProject, java.util.List<Path>> byOwner = new LinkedHashMap<>();
        for (Path file : buildFiles) {
            LoadedProject owner = LoadedProject.owning(byRoot.values(), file);
            if (owner == null || holdsUnsavedBuffer(s, owner)) {
                note(file, named);
            } else {
                byOwner.computeIfAbsent(owner, k -> new java.util.ArrayList<>()).add(file);
            }
        }
        int reimported = 0;
        for (Map.Entry<LoadedProject, java.util.List<Path>> one : byOwner.entrySet()) {
            IProject handle = one.getKey().javaProject().getProject();
            if (reimport(s, one.getKey())) {
                toBuild.remove(handle);
                reimported++;
                if (refreshedPaths.size() < MAX_REPORTED_PATHS) {
                    refreshedPaths.add(one.getValue().get(0).toString());
                }
            } else {
                one.getValue().forEach(file -> note(file, named));
            }
        }
        return reimported;
    }

    /** Whether the project holds text an editor has not saved; when that cannot be told, it does (fail closed: name the file, do not re-import). */
    private static boolean holdsUnsavedBuffer(IJdtService s, LoadedProject project) {
        try {
            java.util.Optional<org.jawata.core.BufferStore> store = s.buffers();
            return store.isPresent() && store.get().holdsUnsavedBuffer(project.javaProject());
        } catch (Exception e) {
            java.util.logging.Logger.getLogger(OwnedReconciler.class.getName())
                .warning("could not tell whether project '" + project.projectKey() + "' holds an unsaved buffer, so it is not re-imported: " + e.getMessage());
            return true;
        }
    }

    /**
     * Removes the project and adds it again from its folder, under the same key and with the source folders its member declared, so a
     * changed build file is read again; the default project stays the default (see {@link JdtServiceImpl#reimportProject}). When the add
     * fails after the remove the project is gone from the workspace: that is logged with its path and answered false, so the caller
     * names the build file and is told.
     */
    private static boolean reimport(IJdtService s, LoadedProject project) {
        String key = project.projectKey();
        Path root = project.projectRoot();
        try {
            if (s instanceof JdtServiceImpl impl) {
                impl.reimportProject(key);
                return true;
            }
            if (!s.removeProject(key)) {
                return false;
            }
            s.addProject(root);
            return true;
        } catch (CoreException | RuntimeException e) {
            java.util.logging.Logger.getLogger(OwnedReconciler.class.getName())
                .warning("re-import of project '" + key + "' at " + root + " failed after its removal, so it is no longer loaded: " + e.getMessage());
            return false;
        }
    }

    /** Changed or deleted: refresh exactly the file handle (deletion drops it from the model). */
    private static int refreshExisting(Map<Path, LoadedProject> byRoot, Path file,
            Set<IProject> toBuild, NullProgressMonitor monitor) throws CoreException {
        LoadedProject lp = LoadedProject.owning(byRoot.values(), file);
        if (lp == null) {
            return 0;
        }
        IProject prj = lp.javaProject().getProject();
        IFile handle = fileHandle(prj, file);
        if (handle == null) {
            return 0;
        }
        handle.refreshLocal(IResource.DEPTH_ZERO, monitor);
        toBuild.add(prj);
        return 1;
    }

    /** Added: a brand-new package chain has no existing handle chain — reconcile the
     *  nearest ancestor container that EXISTS in the model (subtree-bounded). */
    private static int refreshAdded(Map<Path, LoadedProject> byRoot, Path file,
            Set<IProject> toBuild, NullProgressMonitor monitor) throws CoreException {
        LoadedProject lp = LoadedProject.owning(byRoot.values(), file);
        if (lp == null) {
            return 0;
        }
        IProject prj = lp.javaProject().getProject();
        IFile handle = fileHandle(prj, file);
        if (handle == null) {
            return 0;
        }
        IContainer c = handle.getParent();
        while (c != null && c.getType() != IResource.PROJECT && !c.exists()) {
            c = c.getParent();
        }
        (c != null ? c : prj).refreshLocal(IResource.DEPTH_INFINITE, monitor);
        toBuild.add(prj);
        return 1;
    }

    private static IFile fileHandle(IProject prj, Path abs) {
        // Resolve by LOCATION through the workspace root — jawata projects mount their
        // source dirs as LINKED folders (the project lives in the -data area, the
        // sources stay in the real checkout), so project-relative path math yields
        // garbage; findFilesForLocationURI searches linked resources too. Observed
        // live: without this, the targeted reconcile silently refreshed NOTHING.
        IFile[] mapped = prj.getWorkspace().getRoot().findFilesForLocationURI(abs.toUri());
        for (IFile f : mapped) {
            if (prj.equals(f.getProject())) {
                return f;
            }
        }
        return mapped.length > 0 ? mapped[0] : null;
    }

    /**
     * Sprint 22a P2-d — the build kind is decided per sync pass, not a constant.
     * {@code INCREMENTAL_BUILD} by default (fast — the common method-body edit); a
     * clean {@code FULL_BUILD} only when incremental is unsafe or unreliable:
     * <ul>
     *   <li>a source file (one whose suffix a language declared) was added or deleted — the type universe changed,
     *       and the incremental builder lags fresh additions in this headless
     *       runtime (the Sprint 21d finding: an added file produced no markers);</li>
     *   <li>the project's previous build was RED — recover from a possibly
     *       inconsistent incremental delta state (the "if something breaks, clean
     *       compile" rule).</li>
     * </ul>
     * A modify-only, green pass takes the fast incremental path. A changed build file ({@code pom.xml},
     * {@code build.gradle}, {@code .classpath}, {@code MANIFEST.MF}) is NOT a reason here: a build over the files already imported could
     * not apply such an edit, because the classpath comes from the importer (28k ledger C2b-16). The scan now SEES those four, since
     * Java declares them (28h S14, item d), and {@link #syncBeforeCall(Set)} never builds for them: a project that holds no unsaved
     * buffer is re-imported (R1.1 S9, {@code reimportOrName}) and the file is then not named; for a project that holds one the file is
     * named in the report and the caller is told to run {@code refresh_workspace}, so an import never discards an open buffer. (The remaining
     * refinement — escalating a modify whose DECLARATION surface changed, to catch
     * signature edits that silently stale consumers, {@code bugs.md #8} — needs a
     * per-file declaration-hash cache and is a deliberate follow-up, kept out of this
     * correctness hot path until it can be done + tested carefully.)
     */
    private boolean decideFullBuild(boolean sourceStructureChanged, Set<IProject> toBuild) {
        if (sourceStructureChanged) {
            return true;   // type universe changed; incremental lags fresh additions
        }
        for (IProject prj : toBuild) {
            if (lastRedProjects.contains(prj.getName())) {
                return true;   // recover from a previously-broken build
            }
        }
        return false;
    }

    /** After building, remember which projects are red so the next pass runs FULL. */
    private void recordRedState(Set<IProject> built) {
        for (IProject prj : built) {
            boolean red = false;
            try {
                for (org.eclipse.core.resources.IMarker m : prj.findMarkers(
                        org.eclipse.core.resources.IMarker.PROBLEM, true, IResource.DEPTH_INFINITE)) {
                    if (m.getAttribute(org.eclipse.core.resources.IMarker.SEVERITY, 0)
                            == org.eclipse.core.resources.IMarker.SEVERITY_ERROR) {
                        red = true;
                        break;
                    }
                }
            } catch (CoreException e) {
                // marker read failed — leave the prior red-state unchanged
            }
            if (red) {
                lastRedProjects.add(prj.getName());
            } else {
                lastRedProjects.remove(prj.getName());
            }
        }
    }
}
