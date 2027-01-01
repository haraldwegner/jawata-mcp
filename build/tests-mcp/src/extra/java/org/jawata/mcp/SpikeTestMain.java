package org.jawata.mcp;

import org.junit.jupiter.engine.JupiterTestEngine;
import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 22d — the in-framework test runner (tycho-surefire's essence, ~60 lines we
 * own): lives in the org.jawata.mcp.tests FRAGMENT, so it and every test class
 * load through the real host bundle classloaders with the platform running.
 * Invoked reflectively by the boot module's {@code -runTests} mode with the
 * explicit test-class list (the boot side enumerates the fragment jars).
 */
public final class SpikeTestMain {

    /** Returns the failed+error count; prints a machine-readable summary line. */
    public static int run(String[] classNames) {
        // Refuse any real agent program before a test can start one; the test side only, see RealAgentProcessGate.
        RealAgentProcessGate.install();
        final long t0 = System.currentTimeMillis();
        final AtomicInteger done = new AtomicInteger();
        final long[] lastEvent = { System.currentTimeMillis() };
        final String[] currentClass = { "(class loading)" };
        startWatchdog(lastEvent, currentClass);

        // CI-hang root cause (run 3, 2026-07-12): Class.forName(cn) RUNS STATIC
        // INITIALIZERS — one of them blocked GitHub-side for 40+ min, before any
        // progress line and before the watchdog existed. Therefore: (a) the
        // watchdog is armed FIRST (above), (b) classes load NON-initializing
        // here — static init runs later, inside the class's own execution slot,
        // where the progress line + watchdog can name it.
        ClassLoader loader = SpikeTestMain.class.getClassLoader();
        List<DiscoverySelector> selectors = new ArrayList<>();
        List<String> unloadable = new ArrayList<>();
        int loaded = 0;
        for (String cn : classNames) {
            try {
                currentClass[0] = "(loading) " + cn;
                selectors.add(DiscoverySelectors.selectClass(load(cn, loader)));
                lastEvent[0] = System.currentTimeMillis();
                if (++loaded % 10 == 0 || loaded == 1) {
                    System.out.printf("loaded %d/%d test classes (%ds)%n", loaded,
                        classNames.length, (System.currentTimeMillis() - t0) / 1000);
                    System.out.flush();
                }
            } catch (Throwable t) {
                unloadable.add(cn + " (" + t + ")");
            }
        }
        System.out.printf("class loading complete: %d/%d (%ds)%n", loaded,
            classNames.length, (System.currentTimeMillis() - t0) / 1000);
        System.out.flush();

        LauncherConfig config = LauncherConfig.builder()
            .enableTestEngineAutoRegistration(false)
            .addTestEngines(new JupiterTestEngine())
            .build();
        Launcher launcher = LauncherFactory.create(config);
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
            .selectors(selectors).build();
        SummaryGeneratingListener listener = new SummaryGeneratingListener();
        // Progress listener: one line per test CLASS, flushed immediately — a CI run
        // must never be silent between discovery and summary (2026-07-12 lesson,
        // learned three blind waits deep).
        final int totalClasses = selectors.size();
        final SharedRegistryCheck registry = new SharedRegistryCheck();
        TestExecutionListener progress = new TestExecutionListener() {
            private boolean isClass(TestIdentifier id) {
                return "class".equals(id.getUniqueIdObject().getLastSegment().getType());
            }
            @Override
            public void executionStarted(TestIdentifier id) {
                lastEvent[0] = System.currentTimeMillis();
                if (isClass(id)) {
                    currentClass[0] = id.getDisplayName();
                    System.out.printf("[%3d/%d %5ds] %s%n", done.get() + 1, totalClasses,
                        (System.currentTimeMillis() - t0) / 1000, id.getDisplayName());
                    System.out.flush();
                    // every class starts from an empty shared hire registry (SharedRegistryCheck)
                    registry.atClassStart(id.getDisplayName());
                }
            }
            @Override
            public void executionFinished(TestIdentifier id, TestExecutionResult result) {
                lastEvent[0] = System.currentTimeMillis();
                // Sprint 28 (v3.6.3): report an ABORTED TEST WITH ITS REASON.
                //
                // An aborted method leaves its class SUCCESSFUL, and the class-level branch
                // below is the only thing that printed anything — so an abort moved the
                // summary's `aborted=` count and said nothing about which test or why. The
                // summary's printFailuresTo covers failures only, so the reason was lost
                // entirely. A test that stops asserting and reports only a number is the
                // same shape as a failed lookup returned as an ordinary empty result: the
                // line reads fine and the claim went unverified.
                if (!isClass(id) && result.getStatus() == TestExecutionResult.Status.ABORTED) {
                    System.out.printf("        ~~ ABORTED %s: %s%n", id.getDisplayName(),
                        result.getThrowable().map(Throwable::getMessage).orElse("(no reason given)"));
                    System.out.flush();
                }
                // mcp#54 — A CONTAINER ABORT IS A COVERAGE LOSS AND IT WAS INVISIBLE TWICE
                // OVER. A @BeforeAll calling assumeTrue(false) leaves its class's tests
                // DISCOVERED — so they sit in `total` — and lands them in no bucket, while
                // JUnit records the abort in containersAborted, which the summary line below
                // did not carry. And the class branch printed it under `^^`, where the abort
                // budget greps `~~ ABORTED`, so the gate that exists to notice a skip joining
                // the run could not see this kind at all. Same prefix now, so one gate covers
                // both kinds.
                if (isClass(id) && result.getStatus() == TestExecutionResult.Status.ABORTED) {
                    System.out.printf("        ~~ ABORTED %s: %s%n", id.getDisplayName(),
                        result.getThrowable().map(Throwable::getMessage).orElse("(no reason given)"));
                    System.out.flush();
                }
                // 2026-10-18 — A FAILED TEST IS PRINTED WHEN IT FAILS, not 30 minutes later. Its class
                // ends successfully as a container, so nothing above or below printed it; the only
                // trace was the summary's printFailuresTo after the whole suite. A job whose failing
                // class ran at 3.5 minutes then said nothing for the other 30. The `~~ FAILED`
                // prefix is deliberate: the abort budget reads `~~ ABORTED`, so a failure is never
                // counted as a skip.
                if (!isClass(id) && result.getStatus() == TestExecutionResult.Status.FAILED) {
                    System.out.println(TestRunLines.failed(id.getUniqueId(),
                        result.getThrowable().orElse(null)));
                    System.out.flush();
                }
                if (isClass(id)) {
                    // the class that leaves something in the shared hire registry is named here, and it is cleared
                    registry.atClassEnd(id.getDisplayName());
                    lastEvent[0] = System.currentTimeMillis();
                    done.incrementAndGet();
                    if (result.getStatus() != TestExecutionResult.Status.SUCCESSFUL) {
                        System.out.printf("        ^^ %s: %s%n", result.getStatus(),
                            result.getThrowable().map(Throwable::toString).orElse(""));
                        System.out.flush();
                    }
                }
            }
            // C2f F12: a skipped test prints its name and reason on one line, so the suite log
            // says which tests were skipped (build/skipped-names.sh reads these lines).
            @Override
            public void executionSkipped(TestIdentifier id, String reason) {
                lastEvent[0] = System.currentTimeMillis();
                if (!isClass(id)) {
                    System.out.println(TestRunLines.skipped(id.getUniqueId(), reason));
                    System.out.flush();
                }
            }
        };
        launcher.execute(request, listener, progress);
        TestExecutionSummary s = listener.getSummary();
        PrintWriter out = new PrintWriter(System.out, true);
        s.printFailuresTo(out, 5);
        if (!unloadable.isEmpty()) {
            out.println("UNLOADABLE test classes (" + unloadable.size() + "):");
            unloadable.forEach(u -> out.println("  " + u));
        }
        // mcp#54: containersAborted is carried because the verdict gate's own error text
        // already names it as the thing it cannot see — "JUnit counts that in
        // containersAborted, which the summary line does not carry, so its tests stay in
        // total and reach no bucket". A gate that documents its blind spot and is given no
        // way to look is a gate that reports a FALSE failure on the exact case it warns
        // about.
        //
        // It is NOT added into the verdict identity, and that restraint is the point: the
        // units differ. One aborted CONTAINER costs however many TESTS that class declared,
        // so PASS+FAIL+ABORT+SKIP+containersAborted == total holds only when every aborted
        // class had exactly one test. Adding it would repeat, in the other direction, the
        // unloadable-vs-total unit error this gate's own header records.
        // mcp#51 — containersFailed is the OTHER half, and it is the one that could ship a
        // green suite over a broken class. An @AfterAll that THROWS blows up after every test
        // in the class has already run and reported, so the counts BALANCE: the verdict gate
        // is satisfied, testsFailed is zero, and the only trace is a `^^ FAILED` line in a
        // shard log nobody greps. @BeforeAll is the loud case and was closed; @AfterAll is
        // the quiet one and was not.
        out.printf("SPIKE-TESTS total=%d succeeded=%d failed=%d aborted=%d skipped=%d"
                + " unloadable=%d containersAborted=%d containersFailed=%d%n",
            s.getTestsFoundCount(), s.getTestsSucceededCount(), s.getTestsFailedCount(),
            s.getTestsAbortedCount(), s.getTestsSkippedCount(), unloadable.size(),
            s.getContainersAbortedCount(), s.getContainersFailedCount());
        // mcp#51: a FAILED CONTAINER is a failure. Without it in this sum a single-class or
        // targeted run exits 0 while a class's teardown threw — which is how the case stayed
        // invisible: nothing that reads an exit status could see it, and the sharded runner
        // reads these summaries rather than this code.
        // A class that left something in the shared hire registry fails the run, named by its own line, so the class it would
        // have broken next is not blamed in its place (SharedRegistryCheck).
        if (registry.leaks() > 0) {
            out.println("LEFT BEHIND in the shared hire registry (" + registry.leaks() + "):");
            registry.lines().forEach(line -> out.println("  " + line));
        }
        return (int) Math.min(
            s.getTestsFailedCount() + unloadable.size() + s.getContainersFailedCount() + registry.leaks(), 250);
    }

    /**
     * Loads a test class through the bundle that holds it, without running its static initializers.
     *
     * <p>This runner lives in the engine's test fragment, so its own loader sees the packages the engine
     * imports and exports. A test that sits in another bundle's test fragment (the resident's) is not in that
     * set unless its package is exported, and a package is exported for production, never for a test. So the
     * runner asks its own loader first and then every resolved bundle's, and takes the first that has the
     * class.</p>
     */
    private static Class<?> load(String className, ClassLoader own) throws ClassNotFoundException {
        try {
            return Class.forName(className, false, own);
        } catch (ClassNotFoundException notHere) {
            org.osgi.framework.Bundle self = org.osgi.framework.FrameworkUtil.getBundle(SpikeTestMain.class);
            if (self != null && self.getBundleContext() != null) {
                for (org.osgi.framework.Bundle other : self.getBundleContext().getBundles()) {
                    if (other.getState() < org.osgi.framework.Bundle.RESOLVED) {
                        continue;
                    }
                    try {
                        return other.loadClass(className);
                    } catch (ClassNotFoundException next) {
                        // not this bundle's: try the next
                    }
                }
            }
            throw notHere;
        }
    }

    /**
     * 45 minutes. See {@link #startWatchdog} for why it is not five.
     *
     * <p>The floor is DERIVED rather than chosen: this backstop must sit above the
     * deepest per-test backstop in the suite, or it pre-empts it and replaces a
     * precise failure with a halted shard. Two tie at 1800 s —
     * {@code QualityBaselineTest}, whose one test drives three family sweeps each
     * carrying {@code Sweeps.DEADLINE_MILLIS} of 600 s, and
     * {@code RebuildKeepsWhatNoFileCanRestoreTest}, whose declared {@code @Timeout}
     * is 1800 s. Both are 1800 s of legitimate SILENCE, since no test event is
     * emitted while one test runs. 45 minutes clears that with headroom; nothing in
     * this suite comes near it.</p>
     */
    private static final long DEFAULT_STALL_MILLIS = 45 * 60 * 1000L;

    /**
     * How long a shard may emit NOTHING before it is declared hung.
     * {@code -Djawata.suite.stallSeconds=<n>} overrides it; an unreadable or
     * non-positive value keeps the default rather than disabling the backstop.
     */
    private static long stallMillis() {
        String raw = System.getProperty("jawata.suite.stallSeconds");
        if (raw == null) {
            return DEFAULT_STALL_MILLIS;
        }
        try {
            long secs = Long.parseLong(raw.trim());
            return secs > 0 ? secs * 1000L : DEFAULT_STALL_MILLIS;
        } catch (NumberFormatException e) {
            return DEFAULT_STALL_MILLIS;
        }
    }

    /**
     * Stall backstop (2026-07-12, after two blind CI runs — GitHub DISCARDS a
     * cancelled step's log, so the runner must self-diagnose): no event for
     * {@link #stallMillis()} → print the stuck location + a full thread dump and
     * halt with 124. Armed BEFORE class loading — run 3 proved the pre-execution
     * window is where hangs hide.
     *
     * <p><b>It is a BACKSTOP, and it was priced as a latency budget (2026-09-12).</b>
     * At five minutes it sat close enough to real work that a legitimately slow class
     * tripped it under shard contention, and the shard was HALTED mid-run. What the
     * run then printed is the dangerous part: {@code failed=0} over half the tests,
     * which reads green. Seen twice that day — once reporting 1484 of ~3030 tests,
     * once 2269 — and the only thing that gave it away was the total, not the status.
     *
     * <p>The two instruments are priced by different rules, and that is the whole
     * correction. A budget must sit NEAR the work, or it detects no slowness; a
     * backstop only has to beat INFINITY, so it sits far above the worst legitimate
     * run. Priced like a budget, a backstop inherits the budget's false alarms
     * without its calibration — it fires on any machine slower or busier than the
     * author's, a different class each time.
     *
     * <p>So detecting "this test took too long" is no longer this thread's job. A
     * test that needs a budget declares its own {@code @Timeout}: that names the
     * test, fails only that test, and leaves the rest of the shard's results
     * standing. This halts everything and names nothing, which is why it now fires
     * only where the alternative is waiting forever.
     */
    private static void startWatchdog(long[] lastEvent, String[] currentClass) {
        final long stall = stallMillis();
        Thread watchdog = new Thread(() -> {
            while (true) {
                try { Thread.sleep(30_000); } catch (InterruptedException e) { return; }
                long idle = System.currentTimeMillis() - lastEvent[0];
                if (idle > stall) {
                    System.out.printf("%n=== STALL: no event for %ds (backstop %ds)"
                            + " — stuck in %s ===%n",
                        idle / 1000, stall / 1000, currentClass[0]);
                    Thread.getAllStackTraces().forEach((t, st) -> {
                        System.out.println("--- thread: " + t.getName() + " (" + t.getState() + ")");
                        for (StackTraceElement e : st) System.out.println("    at " + e);
                    });
                    System.out.flush();
                    Runtime.getRuntime().halt(124);
                }
            }
        }, "spike-test-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private SpikeTestMain() {}
}
