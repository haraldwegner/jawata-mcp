package org.jawata.resident.project;

import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.jawata.resident.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.core.LoadedProject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 12.1's own behaviours: the storm bound, source-entry preservation
 * under re-apply, wipe eviction, and the watcher-vs-MCP race.
 */
class WorkspaceResolveBehaviourTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /**
     * R2/R10 — THE STORM BOUND, a fixture-derived CONSTANT (audit N1: a bound
     * derived from the run it checks is circular).
     *
     * <p>The fixture: the reexport chain loaded WORST-CASE order (a, b, c —
     * every dependent before its provider). Derivation, written down so the
     * number cannot drift silently:</p>
     * <ul>
     *   <li>3 initial classpath sets, one per {@code configureJavaProject};</li>
     *   <li>add(a): re-resolve changes nothing (b, c absent) — 0;</li>
     *   <li>add(b): a gains its wire to b — 1 retro-wire;</li>
     *   <li>add(c): b gains c, and a gains c through b's reexport — 2.</li>
     * </ul>
     * <p>= 3 + 3 = <b>6</b> classpath-changing workspace operations, ceiling.</p>
     */
    @Test
    @DisplayName("a worst-case-order load performs at most the derived 6 classpath sets")
    void resolveStormStaysBounded() throws Exception {
        // 4.6.31 CI on macOS counted 7: the listener is JVM-wide, and the projects earlier test classes left in the shared test workspace
        // (tag-simple-gradle, plain-eclipse, ...) can change their classpath while this load runs. The bound below is derived from THESE
        // three projects, so only their deltas are counted; each delta is kept with the project it belongs to and filtered after the load.
        java.util.Queue<String> classpathChangedIn = new java.util.concurrent.ConcurrentLinkedQueue<>();
        org.eclipse.jdt.core.IElementChangedListener listener = event ->
            collectClasspathChanges(event.getDelta(), classpathChangedIn);
        org.eclipse.jdt.core.JavaCore.addElementChangedListener(listener);
        java.util.Set<String> loaded = new java.util.HashSet<>();
        try {
            JdtServiceImpl service = helper.loadWorkspaceCopy(
                "pde-reexport-a", "pde-reexport-b", "pde-reexport-c");
            LoadedProject a = byFixture(service, "pde-reexport-a");
            assertEquals(2, projectEntries(a.javaProject()).size(),
                "the worst-case order still wires the full closure");
            for (String fixture : List.of("pde-reexport-a", "pde-reexport-b", "pde-reexport-c")) {
                loaded.add(byFixture(service, fixture).javaProject().getElementName());
            }
        } finally {
            org.eclipse.jdt.core.JavaCore.removeElementChangedListener(listener);
        }
        AtomicInteger classpathChanges = new AtomicInteger(
            (int) classpathChangedIn.stream().filter(loaded::contains).count());
        // THE DERIVED BOUND (audit N1 — a constant from the fixture's own
        // shape, never from the run): 3 initial classpath sets, one per
        // configureJavaProject; then add(a) rewires nothing (b, c absent),
        // add(b) rewires a (1), add(c) rewires b and a (2). = 6.
        assertTrue(classpathChanges.get() <= 6,
            "classpath-change deltas during a 3-project worst-case load: "
                + classpathChanges.get() + " > the derived 6 — the re-resolve "
                + "is storming (R2/R10)");
    }

    /** Each classpath-change delta in the tree, as the name of the Java project it belongs to (empty for one with none). */
    private static void collectClasspathChanges(org.eclipse.jdt.core.IJavaElementDelta delta,
            java.util.Queue<String> projects) {
        if (delta == null) {
            return;
        }
        if ((delta.getFlags() & (org.eclipse.jdt.core.IJavaElementDelta.F_CLASSPATH_CHANGED
                | org.eclipse.jdt.core.IJavaElementDelta.F_RESOLVED_CLASSPATH_CHANGED)) != 0) {
            IJavaProject owner = delta.getElement() == null ? null : delta.getElement().getJavaProject();
            projects.add(owner == null ? "" : owner.getElementName());
        }
        for (org.eclipse.jdt.core.IJavaElementDelta child : delta.getAffectedChildren()) {
            collectClasspathChanges(child, projects);
        }
    }

    /** R3 — a re-resolve must never touch source entries (linked folders are delete+create). */
    @Test
    @DisplayName("re-resolve replaces ONLY wire entries; source entries survive verbatim")
    void reapplyPreservesSourceEntries() throws Exception {
        JdtServiceImpl service = helper.loadWorkspaceCopy("pde-bundle-a");
        LoadedProject a = byFixture(service, "pde-bundle-a");
        List<IClasspathEntry> sourcesBefore = sourceEntries(a.javaProject());
        assertTrue(!sourcesBefore.isEmpty(), "the fixture has a source root");

        // Trigger a re-resolve that CHANGES a's wiring (b appears).
        service.addProject(helper.copyFixture("pde-bundle-b"));

        LoadedProject after = service.getProject(a.projectKey()).orElseThrow();
        assertEquals(1, projectEntries(after.javaProject()).size(), "the wire changed");
        List<IClasspathEntry> sourcesAfter = sourceEntries(after.javaProject());
        assertEquals(sourcesBefore.size(), sourcesAfter.size(), "same source-entry count");
        for (int i = 0; i < sourcesBefore.size(); i++) {
            assertEquals(sourcesBefore.get(i), sourcesAfter.get(i),
                "source entry " + i + " is THE ENTRY from before, full equality — a "
                    + "path-only check passes a delete+recreate of identical linked "
                    + "folders, which is exactly R3's churn (C12.1 audit)");
        }
    }

    /**
     * Audit B2 — `loadProject` is the WIPE path: it must evict the whole
     * inventory, or the next resolve wires against deleted projects.
     */
    @Test
    @DisplayName("a wipe-and-reload evicts the inventory — nothing wires to a deleted project")
    void wipeReloadEvictsInventory() throws Exception {
        JdtServiceImpl service = helper.loadWorkspaceCopy("pde-bundle-b", "pde-bundle-a");
        LoadedProject aBefore = byFixture(service, "pde-bundle-a");
        assertEquals(1, projectEntries(aBefore.javaProject()).size(), "precondition: wired");

        // The wipe: load ONE project; every earlier project is deleted.
        service.loadProject(helper.copyFixture("pde-lib-container"));

        // Now add a dependent of the DELETED b. Stale inventory facts would
        // wire it to a dead IProject; the honest outcome is an unresolved row.
        LoadedProject a2 = service.addProject(helper.copyFixtureAs("pde-bundle-a", "a-second"));
        assertEquals(0, projectEntries(a2.javaProject()).size(),
            "b was wiped; nothing may wire to its dead project");
        assertTrue(a2.unresolved().stream()
                .anyMatch(u -> u.name().contains("org.jawata.fixture.b")),
            "and the miss is an honest row: " + a2.unresolved());

        // The half a dangling-lookup guard cannot cover (C12.1 audit): re-add
        // the SAME symbolic name from a NEW directory. A stale inventory entry
        // for the wiped b can nondeterministically win keyBySymbolicName and
        // leave the dependent wired to the dead project instead of this one.
        LoadedProject b2 = service.addProject(helper.copyFixtureAs("pde-bundle-b", "b-second"));
        LoadedProject a3 = service.getProject(a2.projectKey()).orElseThrow();
        List<IClasspathEntry> prj = projectEntries(a3.javaProject());
        assertEquals(1, prj.size(), "the dependent wires to the RE-ADDED provider: " + prj);
        assertEquals(b2.javaProject().getPath(), prj.get(0).getPath(),
            "and to the NEW b's project, not a stale ghost: " + prj);
    }

    /**
     * C12.1 audit B1 — the {@code jawata.wire} restart-persistence pin, and it
     * names the implementation's choice: a restarted resident STARTS FRESH.
     * Project names carry a per-session id, so a new service never adopts a
     * prior session's IProject or its persisted wire entries; its own resolve
     * builds the wiring from scratch, independent of anything the old session
     * wrote to disk.
     */
    @Test
    @DisplayName("a restarted service starts FRESH — wire entries rebuilt, never inherited")
    void restartStartsFreshNeverInheritsWireEntries() throws Exception {
        JdtServiceImpl first = helper.loadWorkspaceCopy("pde-bundle-a", "pde-bundle-b");
        LoadedProject a1 = byFixture(first, "pde-bundle-a");
        assertEquals(1, projectEntries(a1.javaProject()).size(), "session 1 wired");
        Path aDir = a1.projectRoot();
        Path bDir = byFixture(first, "pde-bundle-b").projectRoot();
        // NO dispose — a real restart leaves the old session's projects and
        // their persisted .classpath (wire entries included) behind on disk.

        JdtServiceImpl second = new JdtServiceImpl();
        try {
            second.loadProject(aDir);
            LoadedProject a2 = second.addProject(bDir) != null
                ? byFixture(second, "pde-bundle-a") : null;
            List<IClasspathEntry> wire = projectEntries(a2.javaProject());
            assertEquals(1, wire.size(),
                "session 2 resolves the same workspace correctly on its own: " + wire);
            assertTrue(wire.get(0).getPath().toString().contains("pde-bundle-b"),
                "wired to session 2's OWN b project — persisted session-1 entries were "
                    + "not adopted, not doubled: " + wire);
        } finally {
            second.dispose();
        }
    }

    /**
     * R1/R23 — the watcher thread and MCP request threads used to mutate the
     * workspace with NOTHING serializing them. Bounded race: two threads add
     * different projects concurrently; the lock must serialize them into a
     * consistent end state with no JavaModelException.
     */
    @Test
    @DisplayName("concurrent adds from two threads serialize under the resolve lock")
    void concurrentAddsSerialize() throws Exception {
        JdtServiceImpl service = helper.loadWorkspaceCopy("pde-bundle-b");
        Path a = helper.copyFixture("pde-bundle-a");
        Path cycleA = helper.copyFixture("pde-cycle-a");
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable r1 = () -> {
            try {
                start.await();
                service.addProject(a);
            } catch (Throwable t) {
                failure.set(t);
            }
        };
        Runnable r2 = () -> {
            try {
                start.await();
                service.addProject(cycleA);
            } catch (Throwable t) {
                failure.set(t);
            }
        };
        Thread t1 = new Thread(r1, "race-add-1");
        Thread t2 = new Thread(r2, "race-add-2");
        t1.start();
        t2.start();
        start.countDown();
        t1.join(120_000);
        t2.join(120_000);
        assertNull(failure.get(), "no torn state, no duplicate-entry JavaModelException: "
            + failure.get());
        assertEquals(3, service.allProjects().size());
        LoadedProject aLoaded = byFixture(service, "pde-bundle-a");
        assertEquals(1, projectEntries(aLoaded.javaProject()).size(),
            "the interleaving must not lose a's wire to b");
    }

    // ------------------------------------------------------------------

    private static LoadedProject byFixture(JdtServiceImpl service, String fixtureName) {
        for (LoadedProject p : service.allProjects()) {
            if (p.projectRoot().getFileName().toString().equals(fixtureName)) {
                return p;
            }
        }
        throw new AssertionError("fixture '" + fixtureName + "' not loaded");
    }

    private static List<IClasspathEntry> sourceEntries(IJavaProject jp) throws Exception {
        List<IClasspathEntry> out = new ArrayList<>();
        for (IClasspathEntry e : jp.getRawClasspath()) {
            if (e.getEntryKind() == IClasspathEntry.CPE_SOURCE) {
                out.add(e);
            }
        }
        return out;
    }

    private static List<IClasspathEntry> projectEntries(IJavaProject jp) throws Exception {
        List<IClasspathEntry> out = new ArrayList<>();
        for (IClasspathEntry e : jp.getRawClasspath()) {
            if (e.getEntryKind() == IClasspathEntry.CPE_PROJECT) {
                out.add(e);
            }
        }
        return out;
    }

    private static List<String> entryPaths(List<IClasspathEntry> entries) {
        return entries.stream().map(e -> e.getPath().toString()).toList();
    }
}
