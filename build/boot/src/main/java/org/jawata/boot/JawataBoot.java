package org.jawata.boot;

import org.eclipse.core.runtime.adaptor.EclipseStarter;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Sprint 22d — the boot glue: programmatic Equinox startup over a
 * {@code bundles/} directory, replacing the Eclipse launcher + the
 * p2-generated {@code config.ini} (the jdt.ls production pattern).
 *
 * <p>Modes:</p>
 * <ul>
 *   <li><b>serve</b> (default): {@code java -jar org.jawata.boot.jar -data <ws> [app args]}
 *       — session-isolates the workspace exactly like the old JawataLauncher
 *       (UUID subdir, original path published as {@code jawata.workspace.root},
 *       cleanup on shutdown), then runs {@code org.jawata.mcp.application}.</li>
 *   <li><b>-runTests</b>: boots the framework without the application, installs
 *       the test fragments + JUnit bundles from {@code test-bundles/}, and runs
 *       the whole suite in-framework via {@code SpikeTestMain} (the
 *       tycho-surefire replacement we own). Exit code = failed count.</li>
 * </ul>
 */
public final class JawataBoot {

    private static final Map<String, String> START_MARKERS = Map.of(
        "org.apache.felix.scr", "@1:start",
        "org.eclipse.equinox.common", "@2:start",
        "org.eclipse.equinox.app", "@2:start",
        "org.eclipse.equinox.registry", "@2:start",
        "org.eclipse.equinox.preferences", "@2:start",
        "org.eclipse.core.runtime", "@start"
    );

    public static void main(String[] args) throws Exception {
        // Sprint 28h, S5: --acp is the host-facing pipe to a running resident's agent; it needs no bundles and starts no framework.
        if (List.of(args).contains("--acp")) {
            System.exit(Bridge.runAcp(args, System.in, System.out, System.err));
        }
        // Sprint 28h, S16a: --lsp is the same pipe for an editor's language client, to the resident's /lsp route.
        if (List.of(args).contains("--lsp")) {
            System.exit(Bridge.runLsp(args, System.in, System.out, System.err));
        }
        // Sprint 35a, S6: --lsp-cpp is the same pipe for an editor's C++ language client, to the resident's /lsp-cpp route.
        if (List.of(args).contains("--lsp-cpp")) {
            System.exit(Bridge.runLspCpp(args, System.in, System.out, System.err));
        }
        // Sprint 28i, Stage 25, step A1: --dap is the same pipe for an editor's debug adapter client, to the resident's /dap route.
        if (List.of(args).contains("--dap")) {
            System.exit(Bridge.runDap(args, System.in, System.out, System.err));
        }
        // 28h z67: --mcp is the engine's MCP server as a stdio program, for a brain that cannot attach an HTTP one.
        if (List.of(args).contains("--mcp")) {
            System.exit(McpStdioBridge.run(args, System.in, System.out, System.err));
        }
        Path home = Path.of(System.getProperty("jawata.boot.home",
            Path.of(JawataBoot.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI()).getParent().toString()));
        // Sprint 23: publish the dist root so in-framework code (the forked
        // test-runner spine) can locate tools/ beside bundles/.
        if (System.getProperty("jawata.dist.root") == null) {
            System.setProperty("jawata.dist.root", home.toString());
        }
        Path bundlesDir = home.resolve("bundles");
        if (!Files.isDirectory(bundlesDir)) {
            System.err.println("FATAL: no bundles/ directory beside the boot jar: " + bundlesDir);
            System.exit(2);
        }
        // Sprint 28h, S6: --compact-store is the one-shot compaction of the shared store, its own application, no session isolation.
        if (List.of(args).contains("--compact-store")) {
            System.exit(runApplication(home, bundlesDir, applicationIdFor(List.of(args)), List.of(args)));
        }

        boolean runTests = false;
        List<String> passThrough = new ArrayList<>();
        for (String a : args) {
            if ("-runTests".equals(a)) runTests = true; else passThrough.add(a);
        }

        System.exit(runTests ? runTests(home, bundlesDir) : serve(home, bundlesDir, passThrough));
    }

    // ------------------------------------------------------------------ serve

    static int serve(Path home, Path bundlesDir, List<String> args) throws Exception {
        // Session isolation, ported in behaviour from JawataLauncher:
        // -data <base> becomes <base>/<uuid8>; the ORIGINAL base is published as
        // jawata.workspace.root; the session dir is deleted on shutdown.
        SessionArgs session = isolateSession(args);
        if (session.sessionPath == null) {
            System.err.println("Warning: No -data argument provided. Session isolation disabled.");
        } else {
            final Path toClean = session.sessionPath;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> cleanupSession(toClean)));
        }
        return runApplication(home, bundlesDir, "org.jawata.mcp.application", session.rewrittenArgs);
    }

    /**
     * Boots the framework and runs one Equinox application in it, with no session isolation of its own.
     *
     * @param home the dist root
     * @param bundlesDir the folder of the bundles
     * @param applicationId the id of the application to run
     * @param args the arguments the framework passes on
     * @return the application's exit code, 0 when it answers none
     * @throws Exception when the framework cannot start
     */
    static int runApplication(Path home, Path bundlesDir, String applicationId, List<String> args) throws Exception {
        // Everything that can refuse the boot (a stale bundle, no bundles) is inside this block, so
        // the folders go on that path too (S19-19); a signal skips the block, the hook covers it.
        try (BootDirs dirs = BootDirs.open(Path.of(System.getProperty("java.io.tmpdir")), false)) {
            Runtime.getRuntime().addShutdownHook(new Thread(dirs::close));
            Map<String, String> props = baseProps(home, bundlesDir, null, dirs);
            props.put("eclipse.application", applicationId);
            EclipseStarter.setInitialProperties(props);
            try {
                Object exit = EclipseStarter.run(args.toArray(new String[0]), null);
                return exit instanceof Integer i ? i : 0;
            } finally {
                EclipseStarter.shutdown();
            }
        }
    }

    /**
     * The id of the Equinox application the arguments ask for.
     *
     * @param args the program arguments
     * @return the application id
     */
    static String applicationIdFor(List<String> args) {
        return args.contains("--compact-store") ? "org.jawata.mcp.compactStore" : "org.jawata.mcp.application";
    }

    // -------------------------------------------------------------- run tests

    static int runTests(Path home, Path bundlesDir) throws Exception {
        Path testBundles = home.resolve("test-bundles");
        if (!Files.isDirectory(testBundles)) {
            System.err.println("FATAL: -runTests needs a test-bundles/ directory beside the boot jar");
            return 2;
        }
        // The workspace and configuration folders are this run's alone: a test boot left both
        // behind on every run (34.7 GB in /tmp on 2026-10-24). Everything that can refuse the boot
        // (a stale bundle, no bundles, a framework that will not start) is inside this block, so
        // they go on that path too (S19-19). A halt (the boot watchdog's) skips the block and the
        // hook; that path is the one the suite runner's sweep of /tmp still covers.
        try (BootDirs dirs = BootDirs.open(Path.of(System.getProperty("java.io.tmpdir")), true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(dirs::close));
            Map<String, String> props = baseProps(home, bundlesDir, testBundles, dirs);
            props.put("eclipse.ignoreApp", "true");
            props.put("osgi.noShutdown", "true");
            props.put("osgi.instance.area", dirs.instance.toUri().toString());
            EclipseStarter.setInitialProperties(props);
            BundleContext ctx = EclipseStarter.startup(new String[0], null);
            try {
                return runInFramework(ctx, testBundles);
            } finally {
                // v2.9.0 lesson: failure must never skip shutdown — Equinox's
                // non-daemon threads otherwise keep a dead JVM alive (the fake
                // 75-minute CI "hang" was a 30-second resolution failure).
                EclipseStarter.shutdown();
            }
        }
    }

    private static int runInFramework(BundleContext ctx, Path testBundles) throws Exception {
        // Sprint 23 Stage 6: an explicit class list (one FQN per line, # = comment)
        // overrides discovery+filter — the shard runner partitions the suite by
        // measured per-class times and hands each JVM its slice.
        String classListFile = System.getProperty("jawata.test.classlist");
        List<String> classNames;
        if (classListFile != null && !classListFile.isBlank()) {
            classNames = Files.readAllLines(Path.of(classListFile)).stream()
                .map(String::strip)
                .filter(s -> !s.isEmpty() && !s.startsWith("#"))
                .toList();
            System.out.println("Class list: " + classNames.size()
                + " test classes from " + classListFile);
        } else {
            String filter = System.getProperty("jawata.test.filter");
            if (filter != null && !filter.isBlank()) {
                System.out.println("Filter '" + filter + "' active");
            }
            classNames = discoverTestClasses(testBundles, filter);
            System.out.println("Discovered " + classNames.size() + " test classes");
        }

        Bundle mcp = null;
        for (Bundle b : ctx.getBundles()) {
            if ("org.jawata.mcp".equals(b.getSymbolicName())) mcp = b;
        }
        if (mcp == null) {
            System.err.println("FATAL: org.jawata.mcp bundle not found");
            return 2;
        }
        // Fail-fast resolution gate (v2.9.0): force the resolver NOW — an
        // incomplete dist dies here in seconds with the full unresolved-
        // requirement chain, instead of a bare ClassNotFoundException later.
        mcp.start();
        // Boot-side watchdog + stage markers: the LAST blind window (runner-class
        // load/activation, before SpikeTestMain's own watchdog exists). Every
        // stage prints; 5 idle minutes anywhere here → thread dump + halt(125).
        final long[] bootStage = { System.currentTimeMillis() };
        final String[] bootWhere = { "loading runner class (bundle activation)" };
        Thread bootDog = new Thread(() -> {
            while (true) {
                try { Thread.sleep(30_000); } catch (InterruptedException e) { return; }
                if (System.currentTimeMillis() - bootStage[0] > 300_000) {
                    System.out.println("\n=== BOOT STALL: stuck in " + bootWhere[0] + " ===");
                    Thread.getAllStackTraces().forEach((t, st) -> {
                        System.out.println("--- thread: " + t.getName() + " (" + t.getState() + ")");
                        for (StackTraceElement e : st) System.out.println("    at " + e);
                    });
                    System.out.flush();
                    Runtime.getRuntime().halt(125);
                }
            }
        }, "boot-watchdog");
        bootDog.setDaemon(true);
        bootDog.start();

        System.out.println("stage: loading runner class"); System.out.flush();
        Class<?> main = mcp.loadClass("org.jawata.mcp.SpikeTestMain");
        bootStage[0] = System.currentTimeMillis(); bootWhere[0] = "resolving run() method";
        System.out.println("stage: runner class loaded"); System.out.flush();
        Method run = main.getMethod("run", String[].class);
        bootStage[0] = System.currentTimeMillis();
        bootWhere[0] = "runner init (SpikeTestMain static init / entering run)";
        System.out.println("stage: invoking runner"); System.out.flush();
        // disarm: the runner's own watchdog takes over at run() entry; the
        // remaining unguarded slice is the reflective dispatch itself
        // (SpikeTestMain has no static state) — localized by the marker above.
        bootDog.interrupt();
        return (int) run.invoke(null, (Object) classNames.toArray(new String[0]));
    }

    // ---------------------------------------------------------- testable seams

    /** Result of {@link #isolateSession}: the rewritten argv + the created session dir. */
    static final class SessionArgs {
        final List<String> rewrittenArgs;
        final Path sessionPath;
        SessionArgs(List<String> rewrittenArgs, Path sessionPath) {
            this.rewrittenArgs = rewrittenArgs;
            this.sessionPath = sessionPath;
        }
    }

    /**
     * Session isolation (JawataLauncher behaviour, verbatim): {@code -data <base>}
     * becomes {@code <base>/<uuid8>} (dir created), the ORIGINAL base is published
     * as {@code jawata.workspace.root} unless already set; all other args pass
     * through untouched. Package-visible for unit tests.
     */
    static SessionArgs isolateSession(List<String> args) throws java.io.IOException {
        List<String> modified = new ArrayList<>();
        Path sessionPath = null;
        for (int i = 0; i < args.size(); i++) {
            if ("-data".equals(args.get(i)) && i + 1 < args.size()) {
                Path basePath = Path.of(args.get(i + 1));
                if (System.getProperty("jawata.workspace.root") == null) {
                    System.setProperty("jawata.workspace.root", basePath.toAbsolutePath().toString());
                }
                sessionPath = basePath.resolve(UUID.randomUUID().toString().substring(0, 8));
                Files.createDirectories(sessionPath);
                modified.add("-data");
                modified.add(sessionPath.toString());
                i++;
            } else {
                modified.add(args.get(i));
            }
        }
        return new SessionArgs(modified, sessionPath);
    }

    /**
     * Test-class discovery: scan the org.jawata.* jars in {@code testBundles} for
     * top-level {@code *Test.class} entries; apply the optional substring
     * {@code filter}. Package-visible for unit tests.
     */
    static List<String> discoverTestClasses(Path testBundles, String filter) throws Exception {
        refuseStaleJawataBundles(testBundles);
        List<String> classNames = new ArrayList<>();
        // issue #1: the same FQCN in two bundles means which class RUNS is a
        // classloader coin flip — the observed failure ran a STALE class and
        // reported green. Ambiguity is an error, never a count.
        Map<String, String> owner = new HashMap<>();
        try (Stream<Path> jars = Files.list(testBundles)) {
            for (Path jar : jars.filter(p -> p.getFileName().toString().startsWith("org.jawata.")
                    && p.getFileName().toString().endsWith(".jar")).toList()) {
                try (JarFile jf = new JarFile(jar.toFile())) {
                    for (String n : jf.stream().map(java.util.jar.JarEntry::getName)
                            .filter(e -> e.endsWith("Test.class") && !e.contains("$")).toList()) {
                        String cn = n.substring(0, n.length() - 6).replace('/', '.');
                        String prev = owner.put(cn, jar.getFileName().toString());
                        if (prev != null) {
                            throw new IllegalStateException("FATAL (issue #1): test class " + cn
                                + " exists in BOTH " + prev + " and " + jar.getFileName()
                                + " — which one runs would be a coin flip. Purge the stale jar"
                                + " (a clean dist build does this) and re-run.");
                        }
                        classNames.add(cn);
                    }
                }
            }
        }
        classNames.sort(String::compareTo);
        if (filter != null && !filter.isBlank()) {
            classNames.removeIf(cn -> !cn.contains(filter));
        }
        return classNames;
    }

    /**
     * issue #1 guard: refuse a dist directory holding TWO versions of one
     * {@code org.jawata.*} bundle. The dist copy step never purged, so a version
     * bump left the previous jars beside the new ones and the runner LOADED the
     * stale code while reporting green (observed live 2026-07-21, v3.2.1 jars
     * shadowing v3.3.0). Version is whatever follows the last {@code -} of the
     * file name; a name with no version part is its own base.
     */
    static void refuseStaleJawataBundles(Path dir) throws Exception {
        Map<String, String> byBase = new HashMap<>();
        try (Stream<Path> jars = Files.list(dir)) {
            for (String jar : jars.map(p -> p.getFileName().toString())
                    .filter(n -> n.startsWith("org.jawata.") && n.endsWith(".jar"))
                    .sorted().toList()) {
                int dash = jar.lastIndexOf('-');
                String base = dash > 0 ? jar.substring(0, dash) : jar;
                String prev = byBase.put(base, jar);
                if (prev != null) {
                    throw new IllegalStateException("FATAL (issue #1): TWO versions of bundle "
                        + base + " are present: " + prev + " and " + jar
                        + " — the older one can silently shadow the newer (a green run may"
                        + " execute STALE code). Purge the stale jar (a clean dist build"
                        + " does this) and re-run.");
                }
            }
        }
    }

    // ------------------------------------------------------------------ common

    static Map<String, String> baseProps(Path home, Path bundlesDir, Path extraBundles,
                                         BootDirs dirs) throws Exception {
        Map<String, String> props = new HashMap<>();
        StringBuilder list = new StringBuilder(osgiBundlesList(bundlesDir));
        if (extraBundles != null) {
            list.append(',').append(osgiBundlesList(extraBundles));
        }
        props.put("osgi.bundles", list.toString());
        props.put("osgi.bundles.defaultStartLevel", "4");
        props.put("osgi.configuration.area", dirs.configuration.toString());
        props.put("osgi.install.area", home.toString());
        props.put("osgi.compatibility.bootdelegation", "true");
        // v3.5.1 (Finding A): slf4j-api + a binding (slf4j-simple) ride the BOOT
        // classpath (see the boot jar's Class-Path), so slf4j-api's ServiceLoader
        // finds the provider in ONE classloader — the cross-bundle ServiceLoader it
        // could never satisfy (SpiFly needs its weaving hook live before slf4j-api
        // inits, but slf4j-api inits at the earliest bootstrap). The system bundle
        // must then re-export org.slf4j so the bundles' Import-Package: org.slf4j
        // still resolves; the version tracks build/pom.xml v.slf4j (2.0.18).
        props.put("org.osgi.framework.system.packages.extra",
            "org.slf4j;version=\"2.0.18\","
                + "org.slf4j.event;version=\"2.0.18\","
                + "org.slf4j.helpers;version=\"2.0.18\","
                + "org.slf4j.spi;version=\"2.0.18\"");
        return props;
    }

    /** Package-visible for unit tests. */
    static String osgiBundlesList(Path dir) throws Exception {
        // issue #1: every boot mode — the resident server exactly as much as
        // -runTests — assembles its classpath here. A stale production bundle
        // (org.jawata.core/mcp at a previous version beside the current one)
        // must refuse the boot, not race the resolver.
        refuseStaleJawataBundles(dir);
        List<String> entries = new ArrayList<>();
        try (Stream<Path> jars = Files.list(dir)) {
            jars.filter(p -> p.getFileName().toString().endsWith(".jar"))
                .sorted()
                .forEach(jar -> {
                    String name = jar.getFileName().toString();
                    String marker = START_MARKERS.entrySet().stream()
                        .filter(e -> name.startsWith(e.getKey() + "-")
                            || name.startsWith(e.getKey() + "_"))
                        .map(Map.Entry::getValue)
                        .findFirst().orElse("");
                    entries.add("reference:file:" + jar.toAbsolutePath() + marker);
                });
        }
        if (entries.isEmpty()) {
            throw new IllegalStateException("no bundles in " + dir);
        }
        return String.join(",", entries);
    }

    private static void cleanupSession(Path sessionPath) {
        sayWhatWasNotRemoved(sessionPath, removeTree(sessionPath));
    }

    /**
     * Removes a folder and what it holds.
     *
     * @return how many files or folders could not be removed (0 when all went, or it was not there)
     */
    static int removeTree(Path sessionPath) {
        if (sessionPath == null || !Files.exists(sessionPath)) return 0;
        int[] failed = {0};
        try (Stream<Path> walk = Files.walk(sessionPath)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.delete(p); } catch (IOException e) { failed[0]++; }
            });
        } catch (IOException e) {
            failed[0]++;
        }
        return failed[0];
    }

    /**
     * A deletion that fails is said, because a folder left in /tmp that nobody was told about is how
     * 41.6 GB piled up (2026-10-24).
     */
    private static void sayWhatWasNotRemoved(Path folder, int failed) {
        if (failed > 0) {
            System.err.println("jawata boot: could not remove " + failed + " file(s) under " + folder);
        }
    }

    /**
     * The temp folders ONE boot creates: the OSGi configuration area, and for a test boot the JDT
     * workspace (osgi.instance.area). Closing removes both with what they hold.
     */
    static final class BootDirs implements AutoCloseable {
        final Path configuration;
        /** The workspace of a test boot; {@code null} when serving (its workspace is {@code -data}). */
        final Path instance;

        private BootDirs(Path configuration, Path instance) {
            this.configuration = configuration;
            this.instance = instance;
        }

        static BootDirs open(Path parent, boolean withInstance) throws IOException {
            Files.createDirectories(parent);
            Path configuration = Files.createTempDirectory(parent, "jawata-boot-config");
            Path instance = withInstance ? Files.createTempDirectory(parent, "jawata-test-ws") : null;
            return new BootDirs(configuration, instance);
        }

        /** Removes both folders; safe to call twice (the shutdown hook and the finally both do). */
        @Override
        public void close() {
            sayWhatWasNotRemoved(configuration, removeTree(configuration));
            sayWhatWasNotRemoved(instance, removeTree(instance));
        }
    }

    private JawataBoot() {}
}
