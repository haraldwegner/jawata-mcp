package org.jawata.resident.project;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.Path;
import org.eclipse.jdt.core.IClasspathAttribute;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.launching.IVMInstall;
import org.eclipse.jdt.launching.IVMInstallType;
import org.eclipse.jdt.launching.JavaRuntime;
import org.gradle.tooling.GradleConnector;
import org.gradle.tooling.ProjectConnection;
import org.gradle.tooling.model.eclipse.EclipseExternalDependency;
import org.gradle.tooling.model.eclipse.EclipseProject;
import org.gradle.tooling.model.eclipse.EclipseSourceDirectory;
import org.jawata.core.project.BuildSystem;
import org.jawata.core.project.SourceRootClassifier;
import org.jawata.core.project.UnresolvedRequirement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Imports external Java projects (Maven/Gradle/Bazel) into the Eclipse workspace
 * with proper classpath configuration for JDT analysis.
 *
 * Uses linked folders to keep all Eclipse metadata in the workspace,
 * not polluting the user's actual project directory.
 */
public class ProjectImporter {

    private static final Logger log = LoggerFactory.getLogger(ProjectImporter.class);

    /**
     * Tycho packaging values for which Maven's {@code dependency:build-classpath}
     * goal returns wrong/empty results: Tycho injects classpath via the target
     * platform + {@code MANIFEST.MF}, not via pom {@code <dependencies>}.
     * Detected projects bypass {@link #getMavenDependencies(java.nio.file.Path)}
     * and rely on {@code .classpath kind="lib"} entries plus (in v1.5.0+)
     * {@code Require-Bundle} resolution against the workspace bundle pool.
     */
    private static final Set<String> TYCHO_PACKAGINGS = Set.of(
        "eclipse-plugin",
        "eclipse-test-plugin",
        "eclipse-feature",
        "eclipse-repository",
        "eclipse-update-site",
        "eclipse-target-definition"
    );

    // Source folder mapping: external relative path -> linked folder name
    private static final String[][] SOURCE_MAPPINGS = {
        {"src/main/java", "src-main-java"},
        {"src/test/java", "src-test-java"},
        {"src/main/kotlin", "src-main-kotlin"},
        {"src/test/kotlin", "src-test-kotlin"},
        {"src", "src"}
    };

    // Directories to skip during recursive source scanning
    private static final List<String> IGNORED_DIRS = List.of(
        ".git", ".svn", ".mvn", ".gradle", ".settings", ".metadata",
        "node_modules", "target", "build", "bin", "out", "dist"
    );

    /**
     * Exclusion patterns applied to every linked source entry (Sprint 22a
     * P0-c). Editor / agent scratch copies land INSIDE a source root — e.g.
     * {@code src/.claude/.edit-baks/**} or {@code *.edit-bak} backups — and,
     * because they carry their original {@code package} declaration, JDT
     * indexes them as DUPLICATE types that pollute search + call-hierarchy
     * with phantom results. IGNORED_DIRS skips them during source-ROOT
     * scanning, but the entry that links a root still sees everything beneath
     * it; these patterns exclude the scratch copies from the entry itself.
     * {@code **}/ matches at any depth including the root.
     */
    private static final IPath[] SOURCE_EXCLUSIONS = {
        new Path("**/.claude/**"),
        new Path("**/*.edit-bak")
    };

    // Pattern to extract module names from pom.xml
    private static final Pattern MODULE_PATTERN = Pattern.compile("<module>([^<]+)</module>");

    /**
     * Configure an IProject as a Java project with proper classpath.
     * Creates linked folders for source directories to keep Eclipse metadata
     * in the workspace, not polluting the user's project directory.
     *
     * @param project The workspace project (must be created and open)
     * @param projectPath The filesystem path to the external project
     * @param workspaceManager WorkspaceManager for creating linked folders
     * @param declared the source folders the member declared (contract S4), or null to discover them
     * @return Configured IJavaProject
     * @throws CoreException if configuration fails
     */
    public org.jawata.resident.project.ImportResult configureJavaProject(IProject project, java.nio.file.Path projectPath, org.jawata.resident.workspace.WorkspaceManager workspaceManager, DeclaredSourceRoots declared) throws CoreException {
        IJavaProject javaProject = JavaCore.create(project);

        // jawata-mcp#3: a synthesized workspace can start with NO default VM
        // registered (observed on macOS: defaultVM=""). Then the JRE container
        // below is UNBOUND — "Unbound classpath container: Default System
        // Library" — and NO java.* type resolves anywhere, cascading into
        // build-path errors on every project. Bind the running JVM as the
        // default before building the classpath so the container can resolve.
        ensureDefaultVm();

        // Build classpath entries
        List<IClasspathEntry> entries = new ArrayList<>();

        // 1. Add JRE container (provides java.* classes)
        IPath jreContainerPath = JavaRuntime.getDefaultJREContainerEntry().getPath();
        entries.add(JavaCore.newContainerEntry(jreContainerPath));

        // 2. Create linked folders and add source entries
        addSourceEntries(entries, project, projectPath, workspaceManager, declared);

        // 3. Add dependency JARs from build system + Require-Bundle siblings
        List<UnresolvedRequirement> unresolved =
            addDependencyEntries(entries, projectPath, workspaceManager);

        // 4. Add output location
        IPath outputPath = project.getFullPath().append("bin");

        // Set the classpath
        javaProject.setRawClasspath(
            entries.toArray(new IClasspathEntry[0]),
            outputPath,
            new NullProgressMonitor()
        );

        // 5. Apply the project's OWN declared Java language level.
        applyComplianceLevel(javaProject, projectPath);

        // Stage 11.3 (D5, inert until 12.1 makes cycles wireable): circular
        // project references are LEGAL in the dev-time comprehension model —
        // Eclipse itself makes this severity configurable, and a resolve
        // phase makes cycles resolvable. JDT's default is ERROR, which would
        // put hard markers on both members of the first cycle 12.1 wires.
        javaProject.setOption(JavaCore.CORE_CIRCULAR_CLASSPATH, JavaCore.WARNING);

        log.info("Configured Java project with {} classpath entries ({} unresolved requirement(s))",
            entries.size(), unresolved.size());
        return new ImportResult(javaProject, unresolved);
    }

    /**
     * Set the compiler compliance from the level the project itself DECLARES.
     *
     * <p>Sprint 28 (D-IMPORTER). Nothing in the product set compliance at all —
     * every loaded project silently took the JDT default, whatever its build
     * file said. The v3.6.x macOS round recorded the symptom without the cause:
     * a project "compiles at the wrong language level … 77 errors requiring
     * Java 10+ ({@code var}) and Java 14+ (switch arrows) while the pom declares
     * source/target 15". That was never specific to one project — no project
     * ever received its declared level.</p>
     *
     * <p>Silently keeping the default is the worst outcome: the user's code is
     * legal and the errors look real, so the search goes to their source instead
     * of our classpath. When nothing is declared we keep JDT's default and say
     * so at debug level, rather than guessing a level.</p>
     */
    private void applyComplianceLevel(IJavaProject javaProject, java.nio.file.Path projectPath) {
        Optional<String> declared = readComplianceLevel(projectPath);
        if (declared.isEmpty()) {
            log.debug("No Java language level declared by {} — keeping the workspace default",
                projectPath);
            return;
        }
        String level = declared.get();
        javaProject.setOption(JavaCore.COMPILER_COMPLIANCE, level);
        javaProject.setOption(JavaCore.COMPILER_SOURCE, level);
        javaProject.setOption(JavaCore.COMPILER_CODEGEN_TARGET_PLATFORM, level);
        log.info("Java language level {} (declared by the project) applied to {}", level, projectPath);
    }

    /**
     * The Java language level a project declares, per build system.
     *
     * <p>Each build system states it in its own vocabulary: Eclipse in
     * {@code .settings/org.eclipse.jdt.core.prefs}, Maven in
     * {@code maven.compiler.release/source}, Gradle in
     * {@code sourceCompatibility}, Bazel in a {@code javacopts} entry. Read
     * textually — this runs while the project is being configured, before any
     * model exists to ask.</p>
     *
     * <p>Textual reading has one failure mode worth naming: a build file may
     * declare a level it does not itself contain. {@code <maven.compiler.source>
     * ${java.version}</maven.compiler.source>} is legal Maven and extremely
     * common, and the property is resolved by Maven, not by us. Handing
     * {@code "${java.version}"} to JDT as a compliance level configures the
     * compiler with a value that is not a Java version at all. So every
     * candidate passes {@link #COMPLIANCE_LEVEL} before it leaves this method:
     * an unusable declaration is reported at WARN naming the raw text, and the
     * project keeps the default — the same outcome as declaring nothing, but
     * never the same silence.</p>
     */
    static Optional<String> readComplianceLevel(java.nio.file.Path projectPath) {
        // Each source in precedence order. An UNUSABLE declaration does not stop
        // the search (C1 audit round 3): a pom saying ${java.version} used to
        // suppress a perfectly good BREE or javacopts below it, so a project
        // that states its level twice — once unresolvably — got no level at all.
        // A usable declaration still wins immediately, so precedence is intact.
        Optional<String> level = Optional.empty();
        level = level.or(() -> usableLevel(readEclipseCompliance(projectPath), projectPath, ".settings"));
        level = level.or(() -> usableLevel(
            readMavenCompliance(projectPath.resolve("pom.xml")), projectPath, "pom.xml"));
        level = level.or(() -> usableLevel(readGradleCompliance(projectPath), projectPath, "build.gradle"));
        level = level.or(() -> usableLevel(readBreeCompliance(projectPath), projectPath, "MANIFEST.MF"));
        level = level.or(() -> usableLevel(readBazelCompliance(projectPath), projectPath, "javacopts"));
        return level;
    }

    /**
     * The levels JDT accepts, taken from what it DECLARES rather than from
     * what looks reasonable: {@code JavaCore} publishes {@code VERSION_1_1}
     * … {@code VERSION_1_8} and {@code VERSION_9} … {@code VERSION_27}.
     *
     * <p>Two corrections, both from audits, both in the direction of
     * inventing a rule instead of reading one (C1, rounds 4 and 5). First the
     * pattern was {@code [1-9][0-9]+}, which matched {@code 99} and
     * {@code 1234} — a typo'd {@code <maven.compiler.release>177</…>} reached
     * the compiler unvalidated, the exact class of value this check exists to
     * refuse. Then the fix bounded it to two digits starting 1–4 and the
     * Javadoc claimed that "covers every release JDT can be set to", which was
     * false in BOTH directions: it accepted 28–49, which JDT cannot be set to,
     * and refused {@code 1.1}/{@code 1.2}, which it can.</p>
     *
     * <p>A ceiling has to be maintained as JDT moves. That is the honest cost
     * of validating at all, and it is smaller than the cost of the alternative
     * — which is what a wrong level does to a user's error list.</p>
     */
    private static final Pattern COMPLIANCE_LEVEL =
        Pattern.compile("1\\.[1-8]|[9]|1[0-9]|2[0-7]");

    /**
     * {@code level} in the form JDT accepts, or empty — said out loud.
     *
     * <p>Two distinct jobs, and conflating them cost a real level (C1 audit
     * round 3). {@code <maven.compiler.source>8</maven.compiler.source>} is
     * ordinary, correct Maven meaning Java 8; JDT's name for that level is
     * {@code 1.8}, and a bare {@code 8} handed to {@code setOption} is a value
     * it does not recognise. So {@code 5}–{@code 8} are NORMALIZED, while a
     * genuine non-version — an unresolved {@code ${java.version}} — is
     * REFUSED.</p>
     */
    private static Optional<String> usableLevel(Optional<String> declared,
            java.nio.file.Path projectPath, String declaredIn) {
        if (declared.isEmpty()) {
            return Optional.empty();
        }
        String level = declared.get();
        if (level.length() == 1 && level.charAt(0) >= '5' && level.charAt(0) <= '8') {
            return Optional.of("1." + level);
        }
        if (COMPLIANCE_LEVEL.matcher(level).matches()) {
            return Optional.of(level);
        }
        log.warn("{} declares the Java language level as \"{}\" in {}, which is not a level JDT can"
            + " be set to — most often an unresolved build property. The project keeps the default"
            + " level, so it may compile at a different level than it declares.",
            projectPath, level, declaredIn);
        return Optional.empty();
    }

    /** {@code org.eclipse.jdt.core.compiler.compliance=21} in the project's own settings. */
    private static Optional<String> readEclipseCompliance(java.nio.file.Path projectPath) {
        java.nio.file.Path prefs = projectPath.resolve(".settings/org.eclipse.jdt.core.prefs");
        if (!Files.isRegularFile(prefs)) {
            return Optional.empty();
        }
        try {
            java.util.List<String> lines = readLinesLenient(prefs, 4096);

            // mcp#39: a file carrying merge-conflict markers cannot say what the project
            // declares — it is a record of two answers nobody chose between. Reading the
            // first match takes whichever side git happened to write on top, and the value
            // it yields is VALID, so nothing downstream can catch it: found live where a
            // committed conflict applied a sub-14 level to code the build compiles at 21,
            // producing 48 language-level errors with nothing naming the cause.
            if (hasConflictMarkers(lines)) {
                log.warn("{} contains merge-conflict markers, so it cannot say which Java level"
                    + " this project declares. Falling through to the next source (pom.xml,"
                    + " build.gradle, MANIFEST.MF) rather than picking a side. Resolve the"
                    + " conflict to have this file decide again.", prefs);
                return Optional.empty();
            }

            java.util.List<String> declared = lines.stream()
                        .map(String::trim)
                        .filter(l -> l.startsWith("org.eclipse.jdt.core.compiler.compliance="))
                        .map(l -> l.substring(l.indexOf('=') + 1).trim())
                        .filter(v -> !v.isEmpty())
                        .distinct()
                        .toList();

            // DISTINCT, deliberately: the rule is DISAGREEMENT, not repetition. A key written
            // twice with the same value states one level and is believed; a guard on "appears
            // twice" would refuse a file that says one thing clearly, which is a tidiness rule
            // wearing a correctness rule's clothes.
            if (declared.size() > 1) {
                log.warn("{} declares the Java language level more than once and the values"
                    + " disagree ({}). Falling through to the next source rather than picking"
                    + " the first — a file that states two levels states none.",
                    prefs, String.join(" vs ", declared));
                return Optional.empty();
            }

            return declared.stream().findFirst();
        } catch (IOException e) {
            // The settings file EXISTS and could not be read — that is not the
            // same fact as "this project declares no level", and returning the
            // empty Optional silently makes them identical. Say which one it is.
            log.warn("{} exists but could not be read for its declared Java level ({}) —"
                + " the project will take the default, which may not be what it declares",
                prefs, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * A committed merge conflict, in the three shapes git writes (mcp#39).
     *
     * <p>The separator is matched as a WHOLE LINE of exactly seven equals signs. A properties
     * file is full of {@code =}, and a value may legitimately start with one; only the line git
     * writes on its own is a marker, so anchoring both ends is what keeps this from refusing
     * ordinary settings.</p>
     *
     * <p>Any marker disqualifies the file, even where the compliance keys happen to agree: the
     * question is not whether this one key survived the conflict but whether the file records a
     * decision at all, and a file mid-merge records that nobody has made one.</p>
     */
    private static boolean hasConflictMarkers(java.util.List<String> lines) {
        for (String line : lines) {
            if (line.startsWith("<<<<<<< ") || line.startsWith(">>>>>>> ")
                    || line.strip().equals("=======")) {
                return true;
            }
        }
        return false;
    }

    /** {@code <maven.compiler.release>} wins over {@code <maven.compiler.source>}. */
    private static Optional<String> readMavenCompliance(java.nio.file.Path pomXml) {
        if (!Files.isRegularFile(pomXml)) {
            return Optional.empty();
        }
        try {
            String pom = readStringLenient(pomXml);
            for (String tag : new String[] {"maven.compiler.release", "maven.compiler.source"}) {
                Matcher m = Pattern.compile("<" + Pattern.quote(tag) + ">\\s*([^<\\s]+)\\s*</").matcher(pom);
                if (m.find()) {
                    return Optional.of(m.group(1));
                }
            }
            Matcher release = Pattern.compile("<release>\\s*([^<\\s]+)\\s*</release>").matcher(pom);
            if (release.find()) {
                return Optional.of(release.group(1));
            }
            Matcher source = Pattern.compile("<source>\\s*([^<\\s]+)\\s*</source>").matcher(pom);
            if (source.find()) {
                return Optional.of(source.group(1));
            }
            Matcher javaVersion = Pattern.compile("<java\\.version>\\s*([^<\\s]+)\\s*</java\\.version>").matcher(pom);
            if (javaVersion.find()) {
                return Optional.of(javaVersion.group(1));
            }
        } catch (IOException e) {
            log.debug("Could not read {} for its declared Java level: {}", pomXml, e.getMessage());
        }
        return Optional.empty();
    }

    /**
     * {@code Bundle-RequiredExecutionEnvironment: JavaSE-21} — how an OSGi/PDE
     * bundle states the Java level it must be built against.
     *
     * <p>Sprint 28 (C1 audit). PDE was the one advertised build system with no
     * way to state a level at all, because we read only the four file formats
     * the other systems use. A bundle states it in its manifest, and PDE
     * bundles rarely carry a {@code .settings} file — so every OSGi project
     * silently took the workspace default, which is the defect this sprint
     * exists to end, left standing for one build system.</p>
     *
     * <p>Read through {@link Manifest} rather than textually: the header may be
     * wrapped across continuation lines, which a line-oriented match would
     * truncate. Legacy names ({@code J2SE-1.5}) and profile forms
     * ({@code JavaSE/compact1-1.8}) both yield their version; the first BREE
     * governs when several are listed.</p>
     */
    private static Optional<String> readBreeCompliance(java.nio.file.Path projectPath) {
        java.nio.file.Path manifestPath = projectPath.resolve("META-INF/MANIFEST.MF");
        if (!Files.isRegularFile(manifestPath)) {
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(manifestPath)) {
            String bree = new Manifest(in).getMainAttributes()
                .getValue("Bundle-RequiredExecutionEnvironment");
            if (bree == null || bree.isBlank()) {
                return Optional.empty();
            }
            Matcher m = Pattern.compile("(?:JavaSE|J2SE|CDC|OSGi)[^,-]*-([0-9]+(?:\\.[0-9]+)?)")
                .matcher(bree);
            if (m.find()) {
                return Optional.of(m.group(1));
            }
            log.debug("{} declares Bundle-RequiredExecutionEnvironment \"{}\", which names no"
                + " Java version we recognise", manifestPath, bree);
        } catch (IOException e) {
            log.warn("{} exists but could not be read for its required execution environment ({})"
                + " — the bundle will take the default Java level", manifestPath, e.getMessage());
        }
        return Optional.empty();
    }

    /** {@code sourceCompatibility = '21'} / {@code JavaVersion.VERSION_21} in a Gradle build file. */
    private static Optional<String> readGradleCompliance(java.nio.file.Path projectPath) {
        for (String name : new String[] {"build.gradle", "build.gradle.kts"}) {
            java.nio.file.Path buildFile = projectPath.resolve(name);
            if (!Files.isRegularFile(buildFile)) {
                continue;
            }
            try {
                String script = readStringLenient(buildFile);
                Matcher m = Pattern.compile(
                    "(?:sourceCompatibility|targetCompatibility)\\s*(?:=|\\.set\\()\\s*"
                        + "[\"']?(?:JavaVersion\\.VERSION_)?([0-9._]+)[\"']?")
                    .matcher(script);
                if (m.find()) {
                    return Optional.of(m.group(1).replace('_', '.'));
                }
            } catch (IOException e) {
                log.debug("Could not read {} for its declared Java level: {}", buildFile, e.getMessage());
            }
        }
        return Optional.empty();
    }

    /**
     * {@code javacopts = ["--release", "17"]} — or the older {@code -source}
     * form — in any BUILD file of a Bazel project.
     *
     * <p>Bazel states the level per target, not per project, so the first
     * declaration found governs. A project mixing levels across targets is not a
     * shape one project-wide compliance can represent; the alternative, silently
     * taking the default, is exactly what this ends.</p>
     */
    private static Optional<String> readBazelCompliance(java.nio.file.Path projectPath) {
        if (!Files.exists(projectPath.resolve("MODULE.bazel"))
                && !Files.exists(projectPath.resolve("WORKSPACE.bazel"))
                && !Files.exists(projectPath.resolve("WORKSPACE"))) {
            return Optional.empty();
        }
        List<java.nio.file.Path> buildFiles = new ArrayList<>();
        // Prune the OUTPUT tree here too (C1 re-audit). Reading the language
        // level out of bazel-bin/ would take it from generated copies of the
        // BUILD files — the same tree source discovery deliberately excludes.
        walkPruned(projectPath, dir -> isBazelOutputDirectory(projectPath, dir), dir -> {
            for (String name : new String[] {"BUILD", "BUILD.bazel"}) {
                java.nio.file.Path candidate = dir.resolve(name);
                if (Files.isRegularFile(candidate)) {
                    buildFiles.add(candidate);
                }
            }
        });
        // Deterministic: "the first declaration governs" is only a rule if
        // "first" is the same on every machine. Walk order is not.
        buildFiles.sort(java.util.Comparator.comparing(java.nio.file.Path::toString));
        Pattern javacopt = Pattern.compile(
            "[\"'](?:--release|-source|--source)[\"']\\s*,\\s*[\"']([0-9.]+)[\"']");
        for (java.nio.file.Path buildFile : buildFiles) {
            try {
                Matcher m = javacopt.matcher(String.join("\n", readLinesLenient(buildFile, 20000)));
                if (m.find()) {
                    return Optional.of(m.group(1));
                }
            } catch (IOException e) {
                log.debug("Could not read {} for javacopts: {}", buildFile, e.getMessage());
            }
        }
        return Optional.empty();
    }

    /** The stable id under which we register the running JVM (jawata-mcp#3). */
    private static final String RUNNING_JVM_ID = "jawata-running-jvm";

    /**
     * The EXTENSION id of JDT's standard VM install type — not its class name.
     *
     * <p>Sprint 28 (v3.6.3): these two differ, and the difference is the whole
     * macOS defect. {@code org.eclipse.jdt.launching}'s {@code plugin.xml}
     * contributes the type as
     * {@code class="org.eclipse.jdt.internal.launching.StandardVMType"} under
     * {@code id="org.eclipse.jdt.internal.debug.ui.launcher.StandardVMType"},
     * and {@link JavaRuntime#getVMInstallType(String)} matches on
     * {@link IVMInstallType#getId()}, which {@code AbstractVMInstallType} fills
     * from the {@code id} attribute. Looking the type up by its class name
     * therefore returned {@code null} on EVERY platform — invisibly, because
     * only macOS ever reaches this code (see {@link #ensureDefaultVm()}).
     */
    private static final String STANDARD_VM_TYPE_ID =
        "org.eclipse.jdt.internal.debug.ui.launcher.StandardVMType";

    /**
     * The implementing class, used as a fallback when the extension id changes
     * upstream. The id above is not API and JDT is free to rename it; the class
     * is what we actually need, so match on either.
     */
    private static final String STANDARD_VM_TYPE_CLASS =
        "org.eclipse.jdt.internal.launching.StandardVMType";

    /**
     * JDT's standard VM install type, or {@code null} when the launching
     * bundle contributes none.
     *
     * <p>Tries the declared extension id first, then falls back to scanning the
     * registered types for the implementing class, so an upstream id rename
     * degrades to a slower lookup rather than to a silently unbound JRE.
     */
    static IVMInstallType standardVmType() {
        IVMInstallType byId = JavaRuntime.getVMInstallType(STANDARD_VM_TYPE_ID);
        if (byId != null) {
            return byId;
        }
        for (IVMInstallType candidate : JavaRuntime.getVMInstallTypes()) {
            if (STANDARD_VM_TYPE_CLASS.equals(candidate.getClass().getName())) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Ensure the workspace has a default VM so {@code JRE_CONTAINER} binds
     * (jawata-mcp#3). No-op when one is already registered (the ordinary case);
     * otherwise register the JVM this process runs on ({@code java.home}) and
     * make it the default. Best-effort — a failure is logged, never fatal, so a
     * project still loads (degraded) rather than not at all.
     *
     * <p><b>Only macOS reaches the registration.</b> JDT's
     * {@code StandardVMType.detectInstallLocation()} opens with
     * {@code if (Platform.OS.isMac()) return null;}, so Linux and Windows
     * auto-detect the running JVM and return at the first line here. macOS
     * detects nothing, falls through, and depends entirely on the code below —
     * which is why a defect in it (Sprint 28: the wrong type id) presented as a
     * macOS-only failure while being platform-independent.
     */
    private static void ensureDefaultVm() {
        try {
            if (JavaRuntime.getDefaultVMInstall() != null) {
                return; // a default VM is already present — nothing to bind
            }
            java.io.File javaHome = new java.io.File(System.getProperty("java.home", ""));
            IVMInstallType stdType = standardVmType();
            if (stdType == null || !javaHome.isDirectory()) {
                log.warn("jawata-mcp#3: no default VM and cannot register one "
                    + "(type={}, java.home={}); JRE_CONTAINER may stay unbound", stdType, javaHome);
                return;
            }
            IVMInstall vm = stdType.findVMInstall(RUNNING_JVM_ID);
            if (vm == null) {
                for (IVMInstall existing : stdType.getVMInstalls()) {
                    if (javaHome.equals(existing.getInstallLocation())) {
                        vm = existing;
                        break;
                    }
                }
            }
            if (vm == null) {
                vm = stdType.createVMInstall(RUNNING_JVM_ID);
                vm.setName("jawata running JVM");
                vm.setInstallLocation(javaHome);
            }
            JavaRuntime.setDefaultVMInstall(vm, new NullProgressMonitor());
            log.info("jawata-mcp#3: registered the running JVM as the default VM: {}", javaHome);
            raiseWorkspaceLevelToRunningJvm();
        } catch (Exception e) {
            log.warn("jawata-mcp#3: could not register a default VM ({}: {}); "
                + "JRE_CONTAINER may stay unbound", e.getClass().getSimpleName(), e.getMessage());
        }
    }

    /**
     * Raise the workspace's default Java language level to the running JVM's — what JDT
     * does itself on the platforms where it detects that JVM (jawata-mcp#69).
     *
     * <p>Only macOS reaches this, for the reason {@link #ensureDefaultVm()} gives: JDT's
     * launching plug-in raises the workspace level when ITS detection registers the default
     * VM, its standard VM type detects nothing on macOS, and the registration above ran
     * instead — and registered the VM without the level. A project that declares no level
     * of its own inherits the workspace default, which therefore stayed at JDT's built-in
     * value. In such a project a record did not parse, so the record type was reported
     * missing and a method whose signature named it had no binding: two fork-slice rows
     * failed on macOS at v4.1.0, v4.1.1 and v4.1.2 on exactly that, while the identical
     * tests passed on Linux in the same runs. The two earlier patches fixed other things.</p>
     *
     * <p>The level is the running JVM's own {@code java.specification.version} — {@code 21},
     * or {@code 1.8} on Java 8 — which is JDT's own spelling of a level, and the JVM
     * registered above IS the running JVM. It is validated like every declared level and it
     * never LOWERS a workspace already at or above it.</p>
     *
     * @return the level applied, or empty when the workspace already had it or the JVM's
     *         version is not a level JDT can be set to
     */
    static Optional<String> raiseWorkspaceLevelToRunningJvm() {
        String level = System.getProperty("java.specification.version", "");
        if (!COMPLIANCE_LEVEL.matcher(level).matches()) {
            log.warn("jawata-mcp#69: the running JVM reports java.specification.version \"{}\","
                + " which is not a level JDT can be set to; the workspace keeps its default",
                level);
            return Optional.empty();
        }
        Hashtable<String, String> options = JavaCore.getOptions();
        String current = options.get(JavaCore.COMPILER_COMPLIANCE);
        if (current != null && JavaCore.compareJavaVersions(current, level) >= 0) {
            log.debug("Workspace Java language level {} is already at or above the running"
                + " JVM's {}", current, level);
            return Optional.empty();
        }
        JavaCore.setComplianceOptions(level, options);
        JavaCore.setOptions(options);
        log.info("jawata-mcp#69: workspace Java language level raised from {} to {}, the"
            + " running JVM's — JDT does this where it detects the JVM; here we registered it",
            current, level);
        return Optional.of(level);
    }

    /**
     * Detect build system from project structure.
     *
     * <p>Order matters when a project has multiple markers. Maven wins over
     * Gradle wins over Bazel wins over Eclipse — common Tycho-style hybrids
     * (PDE + Maven pom) are classified as Maven so their dependency resolution
     * uses the Maven path. Plain Eclipse PDE bundles (MANIFEST.MF +
     * Bundle-SymbolicName, no pom/gradle) become ECLIPSE_PDE; plain Eclipse
     * projects (.classpath only) become ECLIPSE. (v1.7.1 / bug #4.)
     */
    public BuildSystem detectBuildSystem(java.nio.file.Path projectPath) {
        if (Files.exists(projectPath.resolve("pom.xml"))) {
            return BuildSystem.MAVEN;
        }
        if (Files.exists(projectPath.resolve("build.gradle")) ||
            Files.exists(projectPath.resolve("build.gradle.kts"))) {
            return BuildSystem.GRADLE;
        }
        // Bazel: check root-level workspace markers (not BUILD files, which are per-package)
        if (Files.exists(projectPath.resolve("MODULE.bazel")) ||
            Files.exists(projectPath.resolve("WORKSPACE.bazel")) ||
            Files.exists(projectPath.resolve("WORKSPACE"))) {
            return BuildSystem.BAZEL;
        }
        if (hasManifestSymbolicName(projectPath)) {
            return BuildSystem.ECLIPSE_PDE;
        }
        if (Files.exists(projectPath.resolve(".classpath"))) {
            return BuildSystem.ECLIPSE;
        }
        return BuildSystem.UNKNOWN;
    }

    /**
     * @return {@code true} iff {@code META-INF/MANIFEST.MF} exists at the
     * project root AND contains a {@code Bundle-SymbolicName} header. That
     * combination is what makes a directory an Eclipse PDE bundle.
     */
    private boolean hasManifestSymbolicName(java.nio.file.Path projectPath) {
        java.nio.file.Path manifest = projectPath.resolve("META-INF").resolve("MANIFEST.MF");
        if (!Files.isRegularFile(manifest)) {
            return false;
        }
        try {
            // Sprint 28 (C1 re-audit): NOT Files.lines. This runs from
            // detectBuildSystem on EVERY project load, and a manifest is exactly
            // where a non-UTF-8 byte turns up in the field — a Bundle-Vendor
            // with an umlaut is ordinary. Strict lazy decoding would throw
            // UncheckedIOException out of detection and take the whole load
            // with it; the catch below cannot see a RuntimeException.
            return readLinesLenient(manifest, 2000).stream()
                .anyMatch(line -> line.startsWith("Bundle-SymbolicName:"));
        } catch (java.io.IOException e) {
            log.debug("Failed to read {}: {}", manifest, e.getMessage());
            return false;
        }
    }

    /**
     * Detect if this is a multi-module Maven project.
     */
    public boolean isMultiModuleProject(java.nio.file.Path projectPath) {
        java.nio.file.Path pomPath = projectPath.resolve("pom.xml");
        if (!Files.exists(pomPath)) {
            return false;
        }
        try {
            String content = readStringLenient(pomPath);
            return content.contains("<modules>") || content.contains("<packaging>pom</packaging>");
        } catch (IOException e) {
            log.debug("Error reading pom.xml: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Get list of module directories for a multi-module project.
     */
    public List<java.nio.file.Path> getModules(java.nio.file.Path projectPath) {
        List<java.nio.file.Path> modules = new ArrayList<>();
        java.nio.file.Path pomPath = projectPath.resolve("pom.xml");

        if (!Files.exists(pomPath)) {
            return modules;
        }

        try {
            String content = readStringLenient(pomPath);
            Matcher matcher = MODULE_PATTERN.matcher(content);
            while (matcher.find()) {
                String moduleName = matcher.group(1).trim();
                java.nio.file.Path modulePath = projectPath.resolve(moduleName);
                if (Files.exists(modulePath) && Files.isDirectory(modulePath)) {
                    modules.add(modulePath);
                }
            }
        } catch (IOException e) {
            log.warn("Error reading pom.xml for modules: {}", e.getMessage());
        }

        log.debug("Found {} modules in multi-module project", modules.size());
        return modules;
    }

    /**
     * The source folders to mount for a project: the ones the member declared (contract S4) when it has an entry, instead of any
     * discovery; else the discovered ones. A declared folder the disk no longer has is left out and said so; a declaration none of whose
     * folders exist falls back to discovery, because mounting nothing would load a project that looks healthy and holds nothing.
     */
    private List<java.nio.file.Path> sourcePathsFor(java.nio.file.Path projectPath, DeclaredSourceRoots declared) {
        if (declared == null) {
            return getAllSourcePaths(projectPath);
        }
        List<java.nio.file.Path> existing = declared.existing();
        if (existing.size() < declared.all().size()) {
            log.warn("{}: declared source folders missing on disk: {}", projectPath,
                declared.all().stream().filter(folder -> !existing.contains(folder)).toList());
        }
        if (existing.isEmpty()) {
            log.warn("{}: none of the declared source folders exists; discovering them instead", projectPath);
            return getAllSourcePaths(projectPath);
        }
        return existing;
    }

    /**
     * Get all source directories, including from submodules if multi-module project.
     */
    private List<java.nio.file.Path> getAllSourcePaths(java.nio.file.Path projectPath) {
        List<java.nio.file.Path> sourcePaths = new ArrayList<>();

        // v2.9.1 (dogfood D1): module traversal is RECURSIVE — nested aggregators
        // (root pom -> build/ aggregator -> leaf modules whose <sourceDirectory>
        // points back into sibling bundle dirs, the post-22d jawata-mcp shape)
        // yielded 0 sources under the old one-level walk, blinding the resident
        // to its own code and cascading into the store's staleness pass.
        collectSourcePaths(projectPath, sourcePaths, new HashSet<>(), 0);

        // For Bazel projects without standard source layout, scan for Java source directories
        if (sourcePaths.isEmpty() && detectBuildSystem(projectPath) == BuildSystem.BAZEL) {
            addBazelSourcePaths(projectPath, sourcePaths);
        }

        // Sprint 28 (D-IMPORTER): LAST RESORT for any layout none of the rules
        // above recognises. Without this a project with sources under, say,
        // `sources/` loaded with ZERO source roots and reported success — its
        // files silently absent from every listing and scan, which reads as "no
        // findings" about code that was never on the classpath. Loading empty
        // and looking healthy is the failure this closes; discovering the roots
        // from the package declarations is the same derivation the Bazel path
        // uses, applied without needing to recognise the build system at all.
        if (sourcePaths.isEmpty()) {
            addDiscoveredSourceRoots(projectPath, sourcePaths);
        }

        // Sprint 11 Phase C: for Gradle projects, also pull source directories
        // declared via sourceSets in build.gradle (custom srcDirs etc.) — the
        // Tooling API gives us the resolved list. Falls back silently to the
        // heuristic when Gradle isn't reachable.
        if (detectBuildSystem(projectPath) == BuildSystem.GRADLE) {
            readGradleProjectModel(projectPath).ifPresent(model -> {
                // Gradle reports source sets by their RESOLVED path. A project reached through a
                // link (macOS /var -> /private/var, a Windows short name such as RUNNER~1) then saw
                // each set twice: once in its own spelling from the heuristic, once resolved
                // (CI on 15b20b7). A set inside the project is put back in the project's spelling
                // before the duplicate check.
                java.nio.file.Path realProject = resolvedOrSelf(projectPath);
                for (java.nio.file.Path declared : model.srcPaths()) {
                    java.nio.file.Path realDeclared = resolvedOrSelf(declared);
                    java.nio.file.Path ours = realDeclared.startsWith(realProject)
                        ? projectPath.resolve(realProject.relativize(realDeclared))
                        : declared;
                    if (!sourcePaths.contains(ours)) {
                        sourcePaths.add(ours);
                    }
                }
            });
        }

        return sourcePaths;
    }

    /** The path with every link and short name resolved, or the path itself when it cannot be. */
    private static java.nio.file.Path resolvedOrSelf(java.nio.file.Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }

    /** Depth-first module traversal (cycle-safe via visited set, depth-capped). */
    private void collectSourcePaths(java.nio.file.Path dir, List<java.nio.file.Path> sourcePaths,
            Set<java.nio.file.Path> visited, int depth) {
        if (depth > 10 || !visited.add(dir.toAbsolutePath().normalize())) {
            return;
        }
        // Maven compiles none of a pom-packaging project's OWN sources, only its modules'. Mounting
        // a stray src/ beside them declared every shared class twice ("already defined") in
        // java-design-patterns/page-object (S19 live check, 2026-10-22). The skip follows the
        // PARSED packaging, not isMultiModuleProject's text test: a jar project whose <modules>
        // sit only in a profile compiles its own sources (S19-R3 audit). With nothing mounted at
        // all, getAllSourcePaths' last-resort discovery still runs.
        boolean pomPackaged = readPomPackaging(dir.resolve("pom.xml")).map("pom"::equals).orElse(false);
        List<java.nio.file.Path> found = new ArrayList<>();
        if (!pomPackaged) {
            addSourcePathsFromDirectory(dir, found);
            addBuildHelperSourcePaths(dir, found);
        }
        for (java.nio.file.Path src : found) {
            if (!sourcePaths.contains(src)) {
                sourcePaths.add(src);
            }
        }
        if (isMultiModuleProject(dir)) {
            for (java.nio.file.Path modulePath : getModules(dir)) {
                collectSourcePaths(modulePath, sourcePaths, visited, depth + 1);
            }
        }
    }

    /**
     * Add source paths from a single project directory.
     *
     * Discovery precedence (ADR 0001):
     * 1. pom.xml &lt;sourceDirectory&gt; / &lt;testSourceDirectory&gt; overrides if declared.
     * 2. Eclipse .classpath &lt;classpathentry kind="src"&gt; entries if .classpath exists.
     * 3. Hardcoded SOURCE_MAPPINGS heuristic walk + &lt;root&gt;/src/ fallback.
     */
    private void addSourcePathsFromDirectory(java.nio.file.Path projectPath, List<java.nio.file.Path> sourcePaths) {
        int initialSize = sourcePaths.size();

        // 1. pom.xml <sourceDirectory> / <testSourceDirectory> overrides.
        SourceDirs pomDirs = readPomSourceDirs(projectPath.resolve("pom.xml"));
        pomDirs.srcMain().filter(Files::isDirectory).ifPresent(sourcePaths::add);
        pomDirs.srcTest().filter(Files::isDirectory).ifPresent(sourcePaths::add);
        if (sourcePaths.size() > initialSize) {
            return;
        }

        // 2. Eclipse .classpath src entries.
        ClasspathInfo cp = readEclipseClasspath(projectPath);
        for (java.nio.file.Path src : cp.srcPaths()) {
            if (Files.isDirectory(src)) {
                sourcePaths.add(src);
            }
        }
        if (sourcePaths.size() > initialSize) {
            return;
        }

        // 3. Heuristic: standard SOURCE_MAPPINGS layouts.
        for (int i = 0; i < SOURCE_MAPPINGS.length - 1; i++) {
            java.nio.file.Path srcPath = projectPath.resolve(SOURCE_MAPPINGS[i][0]);
            if (Files.exists(srcPath) && Files.isDirectory(srcPath)) {
                sourcePaths.add(srcPath);
            }
        }

        // Only add "src" fallback if no standard layout found for this directory
        boolean foundStandard = sourcePaths.stream()
            .anyMatch(p -> p.startsWith(projectPath));
        if (!foundStandard) {
            java.nio.file.Path srcPath = projectPath.resolve("src");
            if (Files.exists(srcPath) && Files.isDirectory(srcPath)) {
                sourcePaths.add(srcPath);
            }
        }
    }

    /**
     * Adds, IN ADDITION to what {@link #addSourcePathsFromDirectory} discovered, the existing folders the pom's build-helper-maven-plugin
     * {@code add-source} and {@code add-test-source} executions declare. They never make the discovery stop early: a pom with the
     * default layout plus an add-source folder keeps src/main/java and src/test/java.
     */
    private void addBuildHelperSourcePaths(java.nio.file.Path projectPath, List<java.nio.file.Path> sourcePaths) {
        SourceDirs pomDirs = readPomSourceDirs(projectPath.resolve("pom.xml"));
        List<java.nio.file.Path> extra = new ArrayList<>(pomDirs.extraMain());
        extra.addAll(pomDirs.extraTest());
        for (java.nio.file.Path folder : extra) {
            if (Files.isDirectory(folder) && !sourcePaths.contains(folder)) {
                sourcePaths.add(folder);
            }
        }
    }

    /**
     * Is this source root TEST code?
     *
     * <p>Sprint 28 Stage 2 (D-UNWIRED's producer). The importer has always
     * KNOWN test-ness — {@code readPomSourceDirs} returns {@code srcMain} and
     * {@code srcTest} separately, {@code .classpath} carries the {@code test}
     * flag — and then flattened everything into one {@code List<Path>},
     * destroying the knowledge before it reached the model. That is why
     * {@code compile_workspace(scope=…)} misclassifies jawata's own test
     * bundles (mcp#9): the model never learned what the importer knew.</p>
     *
     * <p>Three rules, in an order that is LOAD-BEARING, not cosmetic:</p>
     * <ol>
     *   <li><b>An explicit declaration wins.</b> Tycho
     *       {@code eclipse-test-plugin} packaging (the whole bundle is test
     *       code); Maven's {@code <testSourceDirectory>} /
     *       {@code <sourceDirectory>}; the {@code .classpath} {@code test}
     *       flag — and a {@code .classpath} src entry WITHOUT the flag is an
     *       explicit MAIN, because that is what the absence means to
     *       Eclipse.</li>
     *   <li><b>Else the folder convention.</b> {@code src/test/**} → test,
     *       {@code src/main/**} → main. This must outrank content:
     *       {@code build/testrunner/src/main/java} imports JUnit because it
     *       RUNS tests, and content alone would mislabel the runner as test
     *       code.</li>
     *   <li><b>Else the content.</b> A flat root with no declaration and no
     *       convention — jawata's own {@code *.tests} bundles are exactly
     *       this shape — is test code iff it contains classes importing a
     *       test framework ({@code org.junit}, {@code org.testng}).</li>
     * </ol>
     *
     * <p>Rule 1b has one refinement (R1.3, workspace classpath): a root that
     * the pom adds as main with build-helper {@code add-source} takes the
     * verdict of the pom's {@code <sourceDirectory>} when that folder exists
     * and lies OUTSIDE the module's own folder, because Maven compiles the
     * two as one unit and the workspace model lets a main root see no
     * test-attributed root. Without it the runner folder of
     * {@code build/tests-mcp} (main) could not see the package-private
     * {@code TestRunLines} of the test bundle it compiles with (test). A pom
     * with no {@code <sourceDirectory>}, or one inside the module, keeps the
     * root main as before.</p>
     *
     * <p>Classification happens HERE, at emission, through one pure function —
     * not by re-plumbing the six collectors' {@code List<Path>} into a tagged
     * type. This checkpoint's own record shows a measured
     * one-new-defect-per-fix rate for structural changes to the collection
     * paths; one function applied at one site is the shape that risk
     * allows.</p>
     */
    boolean isTestSourceRoot(java.nio.file.Path srcPath, java.nio.file.Path projectPath) {
        java.nio.file.Path owner = owningModuleDir(srcPath, projectPath);

        // Rule 1a — Tycho: the bundle's packaging declares the WHOLE bundle.
        if (owner != null
                && "eclipse-test-plugin".equals(
                    readPomPackaging(owner.resolve("pom.xml")).orElse(null))) {
            return true;
        }
        // Rule 1b — Maven's explicit source declarations.
        if (owner != null) {
            SourceDirs pomDirs = readPomSourceDirs(owner.resolve("pom.xml"));
            if (pomDirs.srcTest().map(srcPath::equals).orElse(false)) {
                return true;
            }
            if (pomDirs.srcMain().map(srcPath::equals).orElse(false)) {
                return false;
            }
            if (pomDirs.extraTest().contains(srcPath)) {
                return true;
            }
            if (pomDirs.extraMain().contains(srcPath)) {
                // A root the pom ADDS beside a <sourceDirectory> that lies in
                // another module's folder is compiled by Maven together with
                // that folder, so it has that folder's verdict: a main root
                // cannot see a test-attributed one in the workspace model.
                java.nio.file.Path srcMain = pomDirs.srcMain().orElse(null);
                if (srcMain != null && !srcMain.equals(srcPath)
                        && !srcMain.startsWith(owner)
                        && java.nio.file.Files.isDirectory(srcMain)) {
                    return isTestSourceRoot(srcMain, projectPath);
                }
                return false;
            }
            // Rule 1c — the .classpath test flag; an entry WITHOUT it is
            // explicit main.
            ClasspathInfo cp = readEclipseClasspath(owner);
            if (cp.testSrcPaths().contains(srcPath)) {
                return true;
            }
            if (cp.srcPaths().contains(srcPath)) {
                return false;
            }
        }
        // Rule 2 — the folder convention, matched against the path RELATIVE to
        // the project (or the owning module). The first version matched the
        // ABSOLUTE string, so a checkout under any directory containing
        // /src/test/ tagged every convention root test and inverted the
        // precedence guard — the classifier reading evidence from OUTSIDE the
        // project it classifies, which is the C1 defect class again (C2 audit
        // F1, proven with a relocated tree: 3 of 7 tests red).
        java.nio.file.Path base = owner != null && srcPath.startsWith(owner) ? owner
            : srcPath.startsWith(projectPath) ? projectPath
            : null;
        if (base != null) {
            String rel = "/" + base.relativize(srcPath).toString()
                .replace(File.separatorChar, '/') + "/";
            if (rel.contains("/src/test/")) {
                return true;
            }
            if (rel.contains("/src/main/")) {
                return false;
            }
        }
        // Rule 3 — the content.
        return containsTestFrameworkImports(srcPath);
    }

    /**
     * The module directory that DECLARES {@code srcPath}: the nearest ancestor
     * carrying a {@code pom.xml} or {@code .classpath}, bounded to the
     * PROJECT. Null when nothing inside the project declares it.
     *
     * <p>The first version walked upward unbounded (C2 audit F3), on the
     * theory that an out-of-tree declared source dir needs it. It does not:
     * for {@code <sourceDirectory>../../bundle/src</sourceDirectory>} the
     * declaring module is NOT an ancestor of the source dir, so an upward walk
     * can never find it anyway — the unbounded walk bought nothing and let
     * AMBIENT files decide: the enclosing repository's own {@code pom.xml}
     * became the "owner" of a fixture, and a stray {@code ~/.classpath} could
     * explicit-main a user's roots. Evidence from outside the project must
     * never classify the project.</p>
     */
    private static java.nio.file.Path owningModuleDir(java.nio.file.Path srcPath,
            java.nio.file.Path projectPath) {
        return SourceRootClassifier.owningModuleDir(srcPath, projectPath, DECLARING_FILES);
    }

    /** The files that make a folder DECLARE its sources for the classifier above: Maven's and Eclipse's. */
    private static final List<String> DECLARING_FILES = List.of("pom.xml", ".classpath");

    /**
     * Does this root contain classes importing a test framework? Bounded (500
     * files, 120 lines each) and lenient — one unreadable or legacy-encoded
     * file must not decide, or abort, the classification.
     */
    private boolean containsTestFrameworkImports(java.nio.file.Path srcPath) {
        List<java.nio.file.Path> javaFiles = new ArrayList<>();
        walkPruned(srcPath, dir -> false, dir -> {
            if (javaFiles.size() < 500) {
                try (Stream<java.nio.file.Path> files = Files.list(dir)) {
                    files.filter(p -> p.toString().endsWith(".java"))
                         .limit(500L - javaFiles.size())
                         .forEach(javaFiles::add);
                } catch (IOException | UncheckedIOException e) {
                    log.debug("Could not list {}: {}", dir, e.getMessage());
                }
            }
        });
        for (java.nio.file.Path file : javaFiles) {
            try {
                for (String line : readLinesLenient(file, 120)) {
                    String t = line.trim();
                    if (t.startsWith("import ")
                            && (t.contains("org.junit.") || t.contains("org.testng."))) {
                        return true;
                    }
                }
            } catch (IOException e) {
                log.debug("Could not read {} for test-framework imports: {}", file, e.getMessage());
            }
        }
        return false;
    }

    /**
     * Create linked folders for source directories and add them to classpath.
     * Uses linked folders to keep Eclipse metadata in the workspace.
     * Supports multi-module projects by scanning submodules.
     *
     * @param declared the source folders the member declared, or null to discover them
     */
    private void addSourceEntries(List<IClasspathEntry> entries, IProject project,
            java.nio.file.Path projectPath, org.jawata.resident.workspace.WorkspaceManager workspaceManager, DeclaredSourceRoots declared)
            throws CoreException {

        List<java.nio.file.Path> sourcePaths = sourcePathsFor(projectPath, declared);
        int folderIndex = 0;

        for (java.nio.file.Path srcPath : sourcePaths) {
            // Create unique linked folder name based on relative path
            String relativePath = projectPath.relativize(srcPath).toString().replace(File.separator, "-");
            String linkedName = "src-" + folderIndex + "-" + sanitizeFolderName(relativePath);
            folderIndex++;

            try {
                workspaceManager.createLinkedFolder(project, linkedName, srcPath);
                IPath sourceEntryPath = project.getFolder(linkedName).getFullPath();
                // Sprint 28 Stage 2: carry test-ness into the MODEL, as JDT's
                // own TEST attribute — the knowledge used to be destroyed right
                // here, which is why scope-filtered tools misclassified test
                // bundles (mcp#9). Absence of the attribute is JDT's spelling
                // of "main".
                // A declared folder is main or test as the member declared it; a discovered one is classified.
                boolean test = declared != null ? declared.isTest(srcPath) : isTestSourceRoot(srcPath, projectPath);
                IClasspathAttribute[] extraAttributes = test
                    ? new IClasspathAttribute[] {
                        JavaCore.newClasspathAttribute(IClasspathAttribute.TEST, "true") }
                    : new IClasspathAttribute[0];
                // JDT REFUSES a test root sharing the main output folder
                // ("must have a separate output folder", code 1015) — a real
                // model constraint the tag surfaced, and the mirror of the
                // real world: test classes never land in the production jar.
                IPath testOutput = test
                    ? project.getFullPath().append("test-classes")
                    : null;
                entries.add(JavaCore.newSourceEntry(sourceEntryPath,
                    new IPath[0], SOURCE_EXCLUSIONS, testOutput, extraAttributes));
                log.debug("Added linked source folder: {} -> {} (test={})", linkedName, srcPath,
                    extraAttributes.length > 0);
            } catch (Exception e) {
                // Swallowing this loaded a project with a MISSING SOURCE ROOT —
                // its files silently absent from every listing and scan ("no
                // findings" about code that was never on the classpath). A
                // project that cannot mount its source folders must not load.
                throw new CoreException(new org.eclipse.core.runtime.Status(
                    org.eclipse.core.runtime.IStatus.ERROR, "org.jawata.core",
                    "Creating the linked source folder for " + srcPath + " FAILED while loading "
                        + projectPath + " — the project would silently lack that source root, and"
                        + " every listing/scan over it would be incomplete. Run refresh_workspace"
                        + " and reload; if it persists, the workspace is unhealthy.", e));
            }
        }

        log.info("Added {} source folders (multi-module: {})", sourcePaths.size(), isMultiModuleProject(projectPath));
    }

    /**
     * Sanitize folder name for Eclipse project.
     */
    private String sanitizeFolderName(String name) {
        return name.replaceAll("[^a-zA-Z0-9\\-_]", "-").replaceAll("-+", "-");
    }

    private java.util.List<org.jawata.core.project.UnresolvedRequirement> addDependencyEntries(List<IClasspathEntry> entries, java.nio.file.Path projectPath, org.jawata.resident.workspace.WorkspaceManager workspaceManager) {
        // Bug #7 (Sprint 14): dedupe library and project entries by IPath
        // before passing to setRawClasspath(). JDT throws
        // "Build path contains duplicate entry" on any dup. Sources of
        // duplication seen in production:
        //   1. .classpath listing the same jar twice.
        //   2. .classpath kind="lib" AND a build-system path both contributing
        //      the same resolved jar (the fork's own multi-module repo, where
        //      gradle-tooling-api-8.10.jar surfaces from both).
        //   3. Compiled-output directories overlapping a .classpath entry.
        //   4. Multiple Require-Bundle headers resolving to the same workspace
        //      sibling.
        // First occurrence wins; subsequent duplicates are dropped silently.
        Set<IPath> addedLibPaths = new HashSet<>();

        // Eclipse .classpath kind="lib" entries (ADR 0001).
        // Merged alongside build-system-resolved deps; pure-Eclipse projects without a pom
        // get full dependency resolution from .classpath alone.
        ClasspathInfo cp = readEclipseClasspath(projectPath);
        int classpathLibCount = 0;
        for (java.nio.file.Path lib : cp.libPaths()) {
            if (Files.isRegularFile(lib)) {
                IPath eclipsePath = new Path(lib.toString());
                if (addedLibPaths.add(eclipsePath)) {
                    entries.add(JavaCore.newLibraryEntry(eclipsePath, null, null));
                    classpathLibCount++;
                }
            }
        }

        BuildSystem buildSystem = detectBuildSystem(projectPath);
        boolean tycho = buildSystem == BuildSystem.MAVEN && isTychoProject(projectPath);
        if (tycho) {
            log.debug("Tycho packaging detected at {} — skipping mvn dependency:build-classpath", projectPath);
        }

        List<String> jars = switch (buildSystem) {
            case MAVEN -> tycho ? List.of() : getMavenDependencies(projectPath);
            case GRADLE -> getGradleDependencies(projectPath);
            case BAZEL -> getBazelDependencies(projectPath);
            default -> List.of();
        };

        for (String jar : jars) {
            java.nio.file.Path jarPath = java.nio.file.Path.of(jar);
            if (Files.exists(jarPath)) {
                IPath eclipsePath = new Path(jar);
                if (addedLibPaths.add(eclipsePath)) {
                    entries.add(JavaCore.newLibraryEntry(eclipsePath, null, null));
                }
            }
        }

        if (classpathLibCount > 0) {
            log.debug("Added {} library entries from .classpath", classpathLibCount);
        }

        // .classpath kind="src" path="/other.project" references (mcp#3) are
        // RESOLVER inputs now — they wire in resolveWorkspace exactly like
        // Require-Bundle, which also makes them order-free (they used to
        // resolve only when the sibling happened to load first).

        // Add compiled classes directories (Maven)
        addIfExists(entries, projectPath, "target/classes", addedLibPaths);
        addIfExists(entries, projectPath, "target/test-classes", addedLibPaths);
        // Add compiled classes directories (Gradle)
        addIfExists(entries, projectPath, "build/classes/java/main", addedLibPaths);
        addIfExists(entries, projectPath, "build/classes/java/test", addedLibPaths);

        // Stage 12.1: PDE wiring no longer happens per project at import —
        // the workspace re-resolve (JdtServiceImpl.resolveWorkspace) computes
        // every bundle's wire tail against the COMPLETE inventory and applies
        // it as a delta, which is what removed the order-dependence that
        // produced the measured 431. This method is the non-PDE bypass.
        List<UnresolvedRequirement> unresolved = List.of();

        log.info("Added {} dependency entries from {}", jars.size(), buildSystem);
        // EMPTY, never null: a caller must be able to tell "resolved everything"
        // from "was never asked", and a missing field reads as the second.
        return List.copyOf(unresolved);
    }

    /** The JDT JUnit classpath container, as written in a {@code .classpath}. */
    private static final String JUNIT_CONTAINER = "org.eclipse.jdt.junit.JUNIT_CONTAINER";

    /**
     * The bundle symbolic names that stand in for a {@code JUNIT_CONTAINER}
     * entry, by declared JUnit version.
     *
     * <p>Sprint 28 (mcp#3). Eclipse expands the container itself; a synthetic
     * JDT project has no containers, so without this the JUnit types never
     * resolve and {@code find_tests} answers "no tests" for a project full of
     * them. The container path carries the version — {@code JUNIT_CONTAINER/3}
     * and {@code /4} are the JUnit-4 line, {@code /5} the Jupiter line. An
     * unversioned or unrecognised suffix asks for BOTH sets rather than
     * guessing: a superfluous jar on the classpath is harmless, a missing one
     * silently breaks every test lookup.</p>
     *
     * @param containers the {@code kind="con"} paths read from {@code .classpath}
     * @return the symbolic names to resolve against the external bundle pools,
     *         in a stable order and without duplicates; empty when no JUnit
     *         container is declared
     */
    public static List<String> junitContainerBundles(List<String> containers) {
        List<String> junit4 = List.of("org.junit", "org.hamcrest.core");
        List<String> junit5 = List.of(
                "org.junit.jupiter.api",
                "org.junit.jupiter.engine",
                "org.junit.jupiter.params",
                "org.junit.platform.commons",
                "org.junit.platform.engine",
                "org.opentest4j",
                "org.apiguardian.api");
        List<String> result = new ArrayList<>();
        for (String container : containers) {
            if (container == null || !container.startsWith(JUNIT_CONTAINER)) {
                continue;
            }
            String suffix = container.substring(JUNIT_CONTAINER.length());
            if (suffix.startsWith("/")) {
                suffix = suffix.substring(1);
            }
            List<String> wanted = switch (suffix) {
                case "3", "4" -> junit4;
                case "5" -> junit5;
                default -> {
                    List<String> both = new ArrayList<>(junit4);
                    both.addAll(junit5);
                    yield both;
                }
            };
            for (String name : wanted) {
                if (!result.contains(name)) {
                    result.add(name);
                }
            }
        }
        return result;
    }

    private void addIfExists(List<IClasspathEntry> entries, java.nio.file.Path projectPath,
                              String relativePath, Set<IPath> addedLibPaths) {
        java.nio.file.Path fullPath = projectPath.resolve(relativePath);
        if (Files.exists(fullPath) && Files.isDirectory(fullPath)) {
            IPath eclipsePath = new Path(fullPath.toString());
            if (addedLibPaths.add(eclipsePath)) {
                entries.add(JavaCore.newLibraryEntry(eclipsePath, null, null));
            }
        }
    }

    /**
     * v2.9.2 (dogfood D4): resolve the Maven executable robustly. A Studio-launched
     * resident inherits a desktop/AppImage PATH without the user's shell profile —
     * /opt/apache-maven/bin was absent, ProcessBuilder("mvn") failed silently, and
     * the whole workspace classpath came back EMPTY (17k unresolved imports).
     * Order: project wrapper (mvnw) > PATH > caller-supplied known locations.
     * Package-visible seam for tests; production callers use the 1-arg overload.
     */
    static java.nio.file.Path resolveMavenCommand(java.nio.file.Path projectPath, java.lang.String pathEnv, java.util.List<java.nio.file.Path> knownLocations, org.jawata.core.host.HostProcesses host) {
        // The ORDER below is a past-bug fix and must not change: project wrapper,
        // then PATH, then known install locations. What DID change is where the
        // per-OS spellings come from — the host, rather than a ternary repeated
        // at each decision. On Windows that now also finds mvn.exe and mvn.bat,
        // which the single "mvn.cmd" guess could not.
        for (String wrapperName : host.wrapperNames("mvnw")) {
            java.nio.file.Path wrapper = projectPath.resolve(wrapperName);
            if (Files.isExecutable(wrapper)) {
                return wrapper;
            }
        }
        java.util.List<String> mvnNames = host.executableCandidates("mvn");
        if (pathEnv != null) {
            // Directory-major: the FIRST directory on PATH that holds maven under
            // any spelling wins, which is what a user editing PATH expects.
            for (String dir : pathEnv.split(File.pathSeparator)) {
                if (!dir.isBlank()) {
                    for (String mvn : mvnNames) {
                        java.nio.file.Path candidate = java.nio.file.Path.of(dir).resolve(mvn);
                        if (Files.isExecutable(candidate)) {
                            return candidate;
                        }
                    }
                }
            }
        }
        for (java.nio.file.Path dir : knownLocations) {
            for (String mvn : mvnNames) {
                java.nio.file.Path candidate = dir.resolve(mvn);
                if (Files.isExecutable(candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private java.nio.file.Path resolveMavenCommand(java.nio.file.Path projectPath) {
        List<java.nio.file.Path> known = new ArrayList<>();
        String mavenHome = System.getenv("MAVEN_HOME");
        if (mavenHome != null && !mavenHome.isBlank()) {
            known.add(java.nio.file.Path.of(mavenHome, "bin"));
        }
        known.add(java.nio.file.Path.of("/opt/apache-maven/bin"));
        known.add(java.nio.file.Path.of("/opt/maven/bin"));
        known.add(java.nio.file.Path.of("/usr/share/maven/bin"));
        known.add(java.nio.file.Path.of("/usr/local/bin"));
        String home = System.getProperty("user.home", "");
        if (!home.isBlank()) {
            known.add(java.nio.file.Path.of(home, ".sdkman", "candidates", "maven", "current", "bin"));
        }
        return resolveMavenCommand(projectPath, System.getenv("PATH"), known, org.jawata.core.host.HostProcesses.system());
    }

    /**
     * Sprint 23 (Stage 6): resolution cache keyed by the CONTENT of every
     * pom.xml in the project tree. The mvn shell-out costs seconds; the same
     * unchanged pom set (fixture suites, project re-loads) pays it once. Any
     * pom edit changes the key; entries are absolute repository paths,
     * location-independent.
     *
     * <p>2026-09-01: the cache now SURVIVES THE PROCESS ({@link ClasspathCache}).
     * It used to say "once per JVM", and that clause was the whole defect — the
     * residents all restart together when a release lands, so every one of them
     * re-resolved every project at the same instant. At 290 repositories that is
     * 290 Maven runs, measured as ten of twenty cores and a machine unusable for
     * minutes. The key was already a content hash, which is what makes writing it
     * to disk safe; see {@code ClasspathCache} for the half the hash does not
     * cover.</p>
     */

    private static String pomTreeHash(java.nio.file.Path projectPath) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            try (Stream<java.nio.file.Path> walk = Files.walk(projectPath, 8)) {
                for (java.nio.file.Path pom : walk
                        .filter(p -> "pom.xml".equals(p.getFileName().toString()))
                        .sorted()
                        .toList()) {
                    md.update(Files.readAllBytes(pom));
                }
            }
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return null; // unhashable tree → no caching, resolve fresh
        }
    }

    List<String> getMavenDependencies(java.nio.file.Path projectPath) {
        // v2.9.1 (dogfood D1): the output file is RELATIVE — it resolves against each
        // module's basedir, so a multi-module reactor writes one file per module.
        // (An absolute path made every module OVERWRITE the same file and the last,
        // dependency-less aggregator left it EMPTY — 0 classpath entries for the
        // whole workspace; -Dmdep.appendOutput proved a no-op in plugin 3.7.1.)
        // The per-module files are merged + deduped by parseClasspathOutput and
        // deleted after reading; they live under target/, never in source dirs.
        //
        // FAILURE IS LOUD. Every failure path here used to return an EMPTY list
        // (warn-logged into a NOP in the test harness), which loaded the project
        // WITHOUT its declared dependencies — and the first symptom was a tool
        // answering "Type not found" about a type sitting in the local repo
        // (reproduced under 4-way suite-shard load: resolved classpath of 3
        // entries, junit jar absent). A transient failure gets ONE retry; a
        // persistent one fails the LOAD, with the cause, instead of poisoning it.
        java.nio.file.Path mvnCmd = resolveMavenCommand(projectPath);
        if (mvnCmd == null) {
            throw new DependencyResolutionException(
                "No Maven executable found (checked project mvnw, PATH, MAVEN_HOME, known install"
                    + " dirs) while loading " + projectPath + ". Its Maven dependencies cannot be"
                    + " resolved, and loading it anyway would produce a project whose classpath"
                    + " silently lacks them — every compile/type/search answer would be wrong."
                    + " Make Maven reachable, then reload the project.");
        }
        String cacheKey = pomTreeHash(projectPath);
        List<String> cached = ClasspathCache.get(cacheKey);
        if (cached != null) {
            log.debug("Maven classpath served from cache ({} entries)", cached.size());
            return cached;
        }
        DependencyResolutionException firstFailure = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                List<String> jars = runMavenBuildClasspath(mvnCmd, projectPath);
                ClasspathCache.put(cacheKey, jars);
                return jars; // may be genuinely empty: a pom with no dependencies
            } catch (DependencyResolutionException e) {
                log.warn("Maven dependency resolution attempt {}/2 failed for {}: {}",
                    attempt, projectPath, e.getMessage());
                if (firstFailure == null) {
                    firstFailure = e;
                }
            }
        }
        throw firstFailure;
    }

    /**
     * One {@code mvn dependency:build-classpath} run; throws instead of returning partial truth.
     *
     * <p>The output filename carries a per-invocation NONCE. With a fixed name, concurrent
     * resolutions of the SAME directory (four suite-shard JVMs all loading the in-place
     * {@code simple-maven} fixture as their first test) wrote, read and DELETED one shared
     * file — and the loser read nothing from a Maven run that exited 0, parsed zero jars,
     * and cached the empty classpath for the JVM's lifetime. Proven live: 3 of 24 staggered
     * concurrent runs lost their file exactly that way. The name must stay RELATIVE
     * (v2.9.1: an absolute path makes every reactor module overwrite one file).</p>
     */
    private List<String> runMavenBuildClasspath(java.nio.file.Path mvnCmd,
            java.nio.file.Path projectPath) {
        String cpFileName = "jawata-classpath-" + ProcessHandle.current().pid() + "-"
            + Long.toHexString(System.nanoTime()) + ".txt";
        boolean consumed = false;   // the read below deletes what it reads; finally covers the rest
        try {
            // The SPAWN crosses the boundary; the bounded-tail draining stays
            // here, because this site keeps only the last 15 lines so a failure
            // can say what Maven said without holding a whole build's output.
            org.jawata.core.host.HostCommand command = org.jawata.core.host.HostCommand.of(
                    mvnCmd.toString(),
                    "dependency:build-classpath",
                    "-Dmdep.outputFile=target/" + cpFileName,
                    "-q")
                .in(projectPath);

            log.info("Running Maven ({}) to get classpath...", mvnCmd);
            Process process = org.jawata.core.host.HostProcesses.system().start(command);

            // Consume output to prevent blocking — keep a bounded tail so a
            // failure can SAY what Maven said instead of discarding it.
            java.util.ArrayDeque<String> tail = new java.util.ArrayDeque<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (tail.size() >= 15) {
                        tail.pollFirst();
                    }
                    tail.addLast(line);
                }
            }

            boolean completed = process.waitFor(120, TimeUnit.SECONDS);
            if (!completed) {
                // S9a M5a: the TREE, not just the root. This killed the root alone, and of the
                // three sites that did, this is the one where it mattered most: the child is
                // MAVEN, the wrapper-spawns-the-real-tool case by definition, so a timed-out
                // resolve left its forked JVMs running with nothing holding a handle to them.
                org.jawata.core.host.HostProcesses.reap(process);
                throw new DependencyResolutionException(
                    "Maven dependency resolution timed out after 120s for " + projectPath + ".");
            }

            if (process.exitValue() != 0) {
                throw new DependencyResolutionException(
                    "Maven dependency resolution failed (exit " + process.exitValue() + ") for "
                        + projectPath + ". Last output: " + String.join(" | ", tail));
            }

            List<String> jars = new ArrayList<>();
            StringBuilder merged = new StringBuilder();
            int filesFound = 0;
            try (Stream<java.nio.file.Path> walk = Files.walk(projectPath, 8)) {
                for (java.nio.file.Path f : walk
                        .filter(pth -> cpFileName.equals(pth.getFileName().toString()))
                        .filter(pth -> pth.getParent() != null
                            && "target".equals(pth.getParent().getFileName().toString()))
                        .toList()) {
                    merged.append(Files.readString(f)).append('\n');
                    Files.deleteIfExists(f);
                    filesFound++;
                }
            }
            consumed = true;
            if (filesFound == 0) {
                // Even a dependency-less module writes its (empty) file — zero FILES from
                // an exit-0 run is an anomaly (historically: a sibling process stole the
                // shared file), and answering "no dependencies" over it poisons the project.
                throw new DependencyResolutionException(
                    "Maven exited 0 for " + projectPath + " but wrote no classpath output file"
                        + " (target/" + cpFileName + "). Refusing to treat that as 'no"
                        + " dependencies'.");
            }
            jars.addAll(parseClasspathOutput(merged.toString()));
            log.info("Got {} classpath entries from Maven ({} module file(s))",
                jars.size(), filesFound);
            return jars;
        } catch (DependencyResolutionException e) {
            throw e;
        } catch (Exception e) {
            throw new DependencyResolutionException(
                "Maven dependency resolution failed for " + projectPath + ": "
                    + e.getClass().getSimpleName()
                    + (e.getMessage() != null ? ": " + e.getMessage() : ""), e);
        } finally {
            // On every path the read did not reach: a timeout or a failed exit throws before the
            // read deletes the file, and it was left in the project's target/ for good — in the
            // test samples since September, and in a user's own project the same way (2026-10-22).
            if (!consumed) try (Stream<java.nio.file.Path> walk = Files.walk(projectPath, 8)) {
                walk.filter(pth -> cpFileName.equals(pth.getFileName().toString()))
                    .forEach(pth -> {
                        try {
                            Files.deleteIfExists(pth);
                        } catch (IOException e) {
                            // a file we cannot delete must not mask the real outcome, but it is said
                            log.warn("could not delete Maven classpath output {}: {}", pth, e.getMessage());
                        }
                    });
            } catch (IOException | java.io.UncheckedIOException e) {
                log.warn("could not look for Maven classpath output under {}: {}", projectPath, e.getMessage());
            }
        }
    }

    /**
     * Parse {@code dependency:build-classpath} output: one line per reactor module
     * (with {@code -Dmdep.appendOutput=true}), entries newline- and
     * pathSeparator-delimited, deduped preserving order. Package-visible for tests.
     */
    static List<String> parseClasspathOutput(String content) {
        java.util.LinkedHashSet<String> jars = new java.util.LinkedHashSet<>();
        for (String line : content.split("\\R")) {
            for (String piece : line.split(File.pathSeparator)) {
                String trimmed = piece.trim();
                if (!trimmed.isEmpty()) {
                    jars.add(trimmed);
                }
            }
        }
        return new ArrayList<>(jars);
    }

    private List<String> getGradleDependencies(java.nio.file.Path projectPath) {
        // Sprint 11 Phase C: ask Gradle for the actual classpath via the
        // Tooling API. Falls back to an empty list when Gradle isn't
        // reachable (no internet on first run, daemon failure, etc.) —
        // build/classes/java/{main,test} added in addDependencyEntries
        // remains as a backstop for the heuristic case.
        return readGradleProjectModel(projectPath)
            .map(model -> model.classpathJars().stream()
                .map(java.nio.file.Path::toString)
                .toList())
            .orElseGet(List::of);
    }

    /**
     * Sprint 11 Phase C — Gradle Tooling API integration.
     *
     * <p>Connects to Gradle via the embedded
     * {@code gradle-tooling-api} jar (see {@code Bundle-ClassPath} in
     * MANIFEST.MF), queries the {@link EclipseProject} model, and
     * returns the resolved source directories and classpath jars.</p>
     *
     * <p>Returns {@link Optional#empty()} on any failure (no Gradle
     * distribution available, daemon launch failure, project doesn't
     * apply the {@code java} plugin, etc.) so callers can fall back to
     * heuristics. Failures are logged at debug level — they're expected
     * for non-Gradle projects and CI environments without network access.</p>
     */
    public static Optional<GradleProjectModel> readGradleProjectModel(java.nio.file.Path projectPath) {
        if (!Files.isDirectory(projectPath)) {
            return Optional.empty();
        }
        boolean hasBuildScript = Files.isRegularFile(projectPath.resolve("build.gradle"))
            || Files.isRegularFile(projectPath.resolve("build.gradle.kts"));
        if (!hasBuildScript) {
            return Optional.empty();
        }
        GradleConnector connector = GradleConnector.newConnector()
            .forProjectDirectory(projectPath.toFile());
        try (ProjectConnection connection = connector.connect()) {
            EclipseProject eclipseProject = connection.getModel(EclipseProject.class);
            List<java.nio.file.Path> srcPaths = new ArrayList<>();
            for (EclipseSourceDirectory srcDir : eclipseProject.getSourceDirectories()) {
                java.nio.file.Path resolved = srcDir.getDirectory().toPath().toAbsolutePath().normalize();
                if (Files.isDirectory(resolved)) {
                    srcPaths.add(resolved);
                }
            }
            List<java.nio.file.Path> classpathJars = new ArrayList<>();
            for (EclipseExternalDependency dep : eclipseProject.getClasspath()) {
                java.nio.file.Path jar = dep.getFile().toPath().toAbsolutePath().normalize();
                if (Files.isRegularFile(jar)) {
                    classpathJars.add(jar);
                }
            }
            return Optional.of(new GradleProjectModel(srcPaths, classpathJars));
        } catch (Exception e) {
            log.debug("Gradle Tooling API failed for {}: {}", projectPath, e.getMessage());
            return Optional.empty();
        } finally {
            // Daemons spawned by the Tooling API would otherwise stick around
            // after the test JVM exits. Disconnecting the singleton-per-JVM
            // connector tells them to stop on the next idle cycle.
            try {
                ((org.gradle.tooling.internal.consumer.DefaultGradleConnector) connector).disconnect();
            } catch (Throwable t) {
                // Best-effort cleanup; ignore if the internal API isn't available.
            }
        }
    }

    /** Outcome of {@link #readGradleProjectModel(java.nio.file.Path)}. */
    public record GradleProjectModel(
        List<java.nio.file.Path> srcPaths,
        List<java.nio.file.Path> classpathJars
    ) {}

    /**
     * Get dependency JARs from Bazel build output.
     * Scans bazel-bin and bazel-out for JAR files rather than running a Bazel subprocess,
     * similar to how Gradle dependencies are resolved via build output.
     */
    private List<String> getBazelDependencies(java.nio.file.Path projectPath) {
        List<String> jars = new ArrayList<>();
        scanBazelDirForJars(projectPath.resolve("bazel-bin"), jars);
        scanBazelDirForJars(projectPath.resolve("bazel-out"), jars);
        log.debug("Found {} JARs from Bazel output", jars.size());
        return jars;
    }

    private void scanBazelDirForJars(java.nio.file.Path dir, List<String> jars) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<java.nio.file.Path> stream = Files.walk(dir)) {
            stream.filter(p -> p.toString().endsWith(".jar"))
                  .filter(Files::isRegularFile)
                  .map(java.nio.file.Path::toString)
                  .forEach(jars::add);
        } catch (IOException | UncheckedIOException e) {
            // UncheckedIOException too: Files.walk fails LAZILY, so one
            // unreadable directory inside the output tree surfaces as a
            // RuntimeException that would otherwise escape the load.
            log.warn("Failed to scan {} for JARs: {}", dir, e.getMessage());
        }
    }

    /**
     * Count Java source files in the project.
     * Supports multi-module projects.
     *
     * @param projectPath the project's folder
     * @param declared    the source folders the member declared, or null to discover them
     * @return the number of {@code .java} files under the source folders
     */
    public int countSourceFiles(java.nio.file.Path projectPath, DeclaredSourceRoots declared) {
        int count = 0;
        List<java.nio.file.Path> sourcePaths = sourcePathsFor(projectPath, declared);

        for (java.nio.file.Path srcPath : sourcePaths) {
            try (Stream<java.nio.file.Path> stream = Files.walk(srcPath)) {
                count += (int) stream.filter(p -> p.toString().endsWith(".java")).count();
            } catch (IOException | UncheckedIOException e) {
                log.warn("Failed to count files in {}", srcPath, e);
            }
        }
        return count;
    }

    /**
     * Find all packages in the project.
     * Supports multi-module projects.
     *
     * @param projectPath the project's folder
     * @param declared    the source folders the member declared, or null to discover them
     * @return the packages that hold {@code .java} files, without duplicates
     */
    public List<String> findPackages(java.nio.file.Path projectPath, DeclaredSourceRoots declared) {
        List<String> packages = new ArrayList<>();
        List<java.nio.file.Path> sourcePaths = sourcePathsFor(projectPath, declared);

        for (java.nio.file.Path srcPath : sourcePaths) {
            try (Stream<java.nio.file.Path> stream = Files.walk(srcPath)) {
                stream.filter(Files::isDirectory)
                      .filter(this::containsJavaFiles)
                      .map(p -> srcPath.relativize(p).toString())
                      .map(s -> s.replace(File.separator, "."))
                      .filter(s -> !s.isEmpty())
                      .filter(s -> !packages.contains(s))  // Avoid duplicates
                      .forEach(packages::add);
            } catch (IOException | UncheckedIOException e) {
                log.warn("Failed to find packages in {}", srcPath, e);
            }
        }

        return packages;
    }

    /**
     * Scan for Java source directories in a Bazel project.
     * Looks for directories containing both a BUILD/BUILD.bazel file and .java files.
     * Skips bazel-* output directories.
     */
    private void addBazelSourcePaths(java.nio.file.Path projectPath, List<java.nio.file.Path> sourcePaths) {
        List<java.nio.file.Path> packageDirs = new ArrayList<>();
        walkPruned(projectPath, dir -> isBazelOutputDirectory(projectPath, dir), dir -> {
            if (isBazelJavaPackage(dir)) {
                packageDirs.add(dir);
            }
        });
        addRootsForPackageDirs(packageDirs, sourcePaths, projectPath);
        log.debug("Found {} Bazel source roots", sourcePaths.size());
    }

    /**
     * Walk {@code projectPath}'s directories, PRUNING what must not be
     * descended into.
     *
     * <p>Sprint 28 (C1 audit). The previous form filtered {@link #IGNORED_DIRS}
     * out of a flat {@link Files#walk}, which tests only the LEAF name — so
     * {@code target} itself was rejected while
     * {@code target/generated-sources/annotations/com/example} passed the
     * filter, held {@code .java} files, and was mounted as a source root.
     * Generated sources then appear as duplicate types beside the originals
     * they were generated from. Pruning the subtree is the difference between
     * "do not add this directory" and "do not look inside it", and only the
     * second one is what {@code IGNORED_DIRS} means.</p>
     *
     * <p>{@code visitFileFailed} continues rather than aborting: one
     * unreadable directory must not end the scan of a project, which is the
     * same class of over-reaction as the strict decoding fixed in
     * {@link #readLinesLenient}.</p>
     */
    private static void walkPruned(java.nio.file.Path projectPath,
            Predicate<java.nio.file.Path> prune,
            java.util.function.Consumer<java.nio.file.Path> onDirectory) {
        try {
            Files.walkFileTree(projectPath, new SimpleFileVisitor<java.nio.file.Path>() {
                @Override
                public FileVisitResult preVisitDirectory(java.nio.file.Path dir,
                        BasicFileAttributes attrs) {
                    if (!dir.equals(projectPath)
                            && (IGNORED_DIRS.contains(dir.getFileName().toString())
                                || prune.test(dir))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    onDirectory.accept(dir);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(java.nio.file.Path file, IOException exc) {
                    log.debug("Skipping unreadable path {} while scanning {}: {}",
                        file, projectPath, exc.getMessage());
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException | UncheckedIOException e) {
            log.warn("Failed to scan {} for source directories: {}", projectPath, e.getMessage());
        }
    }

    /** Map package directories to their source roots, appending each new one once. */
    private void addRootsForPackageDirs(List<java.nio.file.Path> packageDirs,
            List<java.nio.file.Path> sourcePaths, java.nio.file.Path projectRoot) {
        // SHALLOWEST FIRST, then drop anything nested inside an accepted root.
        //
        // Sprint 28 (C1, audit round 5). De-duplicating was not enough: a
        // directory whose files declare NO package — or a package shallower
        // than its depth — yields ITSELF as a root, and if a sibling produced
        // an ancestor root, both were mounted. JDT then expects the default
        // package inside the nested one, so legal code reports "The declared
        // package "" does not match the expected package "com.example.util"",
        // the same file is counted twice, and the project's file count is
        // wrong in the direction that looks like more coverage.
        //
        // That is the Bazel-package-directory defect and the unknown-layout
        // defect a third time, re-created inside the last-resort path written
        // to close them — which is why nesting, not just equality, is what
        // gets checked here.
        List<DerivedRoot> candidates = packageDirs.stream()
            .map(dir -> derivedRootFor(dir, projectRoot))
            .distinct()
            .sorted(java.util.Comparator.comparingInt(
                (DerivedRoot d) -> d.root().getNameCount())
                .thenComparing(d -> d.root().toString()))
            .toList();

        // Only a PACKAGE-DERIVED root may suppress one nested inside it. A
        // fallback root — "the directory this file happened to sit in", from a
        // file that declares nothing — carries no evidence about where the
        // package tree begins, and letting it suppress deeper roots is how the
        // first version of this dropped a project's real sources.
        List<java.nio.file.Path> suppressors = candidates.stream()
            .filter(DerivedRoot::fromPackageDeclaration)
            .map(DerivedRoot::root)
            .toList();
        for (DerivedRoot candidate : candidates) {
            java.nio.file.Path root = candidate.root();
            java.util.Optional<java.nio.file.Path> outer = suppressors.stream()
                .filter(s -> !s.equals(root) && root.startsWith(s))
                .findFirst();
            if (outer.isPresent()) {
                log.debug("Skipping {} — inside the package-derived source root {}",
                    root, outer.get());
                continue;
            }
            if (!sourcePaths.contains(root)) {
                sourcePaths.add(root);
            }
        }
    }

    /**
     * Last-resort source-root discovery for a layout no rule recognised.
     *
     * <p>Sprint 28 (D-IMPORTER). Walks for directories holding {@code .java}
     * files and derives each one's source root from its package declaration —
     * the same mapping the Bazel path uses, minus the {@code BUILD}-file
     * requirement, so it works for a project with no build system at all.</p>
     *
     * <p>Only reached when every other rule found nothing, so it cannot
     * override a declared or conventional layout.</p>
     */
    private void addDiscoveredSourceRoots(java.nio.file.Path projectPath,
            List<java.nio.file.Path> sourcePaths) {
        List<java.nio.file.Path> packageDirs = new ArrayList<>();
        walkPruned(projectPath, dir -> false, dir -> {
            if (containsJavaFiles(dir)) {
                packageDirs.add(dir);
            }
        });
        addRootsForPackageDirs(packageDirs, sourcePaths, projectPath);
        if (sourcePaths.isEmpty()) {
            log.warn("No Java source roots found anywhere under {} — the project will load with"
                + " NO sources, so every listing and scan over it is empty by construction,"
                + " not because the code is clean.", projectPath);
        } else {
            log.info("Discovered {} source root(s) under {} by package declaration (no recognised"
                + " build layout)", sourcePaths.size(), projectPath);
        }
    }

    /**
     * A candidate source root, and whether a {@code package} declaration
     * produced it.
     *
     * <p>The flag is load-bearing (C1, audit round 6). A root DERIVED from a
     * declaration is evidence about where the package tree begins; a root that
     * is merely "the directory a file happened to sit in" is a fallback. Only
     * the first may suppress a root nested inside it — treating the two alike
     * let a fallback swallow the real roots.</p>
     */
    private record DerivedRoot(java.nio.file.Path root, boolean fromPackageDeclaration) {}

    /**
     * Map a package directory to its source root, never escaping
     * {@code projectRoot}.
     *
     * <p>Why this exists at all — the Bazel shape (Sprint 28, D-IMPORTER). In
     * Bazel the {@code BUILD} file sits in the PACKAGE directory:
     * {@code java/com/example/BUILD.bazel} beside {@code Greeter.java}
     * declaring {@code package com.example}. Adding that directory as a source
     * root makes JDT expect the DEFAULT package, so every class in a Bazel
     * project loaded with <em>"The declared package &quot;com.example&quot;
     * does not match the expected package &quot;&quot;"</em> — detection
     * passed, roots were found, jars resolved, output was excluded, and
     * nothing compiled. The root is the directory the package path is relative
     * to: strip one parent per package segment. A default-package directory IS
     * its own root, and a package deeper than the path allows (a malformed
     * tree) falls back to the package directory rather than escaping the
     * project.</p>
     *
     * <p>Sprint 28 (C1, audit round 6) — the CLAMP, and why its absence was
     * only fatal once de-nesting existed. Stripping one parent per package
     * segment can walk above the project: a file at the project root declaring
     * {@code package com.example} asks for two parents, landing OUTSIDE the
     * project entirely. Before de-nesting that bogus root was merely mounted
     * beside the correct ones and the code still resolved. With de-nesting it
     * sorted shallowest and suppressed every correct root, so nothing resolved
     * at all — a fix that turned a cosmetic defect into the exact failure the
     * discovery path exists to prevent: a project that loads with no usable
     * roots and reports success.</p>
     */
    private DerivedRoot derivedRootFor(java.nio.file.Path packageDir,
            java.nio.file.Path projectRoot) {
        Optional<String> declared = readPackageDeclaration(packageDir);
        if (declared.isEmpty()) {
            return new DerivedRoot(packageDir, false);
        }
        java.nio.file.Path root = packageDir;
        for (int i = 0; i < declared.get().split("\\.").length; i++) {
            java.nio.file.Path parent = root.getParent();
            if (parent == null || (projectRoot != null && !parent.startsWith(projectRoot))) {
                // The declaration is deeper than the tree allows — a source
                // file directly in the project root, or a malformed layout.
                // Its own directory is the honest answer; escaping the project
                // is never one.
                return new DerivedRoot(packageDir, false);
            }
            root = parent;
        }
        return new DerivedRoot(root, true);
    }

    /**
     * The {@code package} declaration of the first Java file in a directory, if
     * any declares one. Read textually — this runs while the classpath is being
     * BUILT, so no JDT model exists yet to ask.
     */
    private Optional<String> readPackageDeclaration(java.nio.file.Path dir) {
        try (Stream<java.nio.file.Path> files = Files.list(dir)) {
            for (java.nio.file.Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                try {
                    Optional<String> pkg = readPackageDeclarationFrom(file);
                    if (pkg.isPresent()) {
                        return pkg;
                    }
                } catch (IOException e) {
                    log.debug("Could not read {} for its package declaration: {}", file, e.getMessage());
                }
            }
        } catch (IOException | UncheckedIOException e) {
            log.debug("Could not list {} for package declarations: {}", dir, e.getMessage());
        }
        return Optional.empty();
    }

    /**
     * The {@code package} declaration of one Java file, read until the
     * declaration is found or the file's first type begins.
     *
     * <p>Sprint 28 (C1 audit round 3). A fixed line cap was the wrong shape:
     * bounded at 200 lines it silently misses a declaration under a long
     * licence header, and the directory then becomes its own source root with
     * every class in it landing in the wrong package — the exact defect this
     * whole path exists to fix, reintroduced by the cost control for it.
     * Unbounded, it reads a whole generated file to learn one line.</p>
     *
     * <p>The language settles it: the declaration, if present, precedes the
     * first type declaration. Stopping there is both correct and cheaper than
     * any line count, and a file with no declaration stops at its first type
     * rather than being read to the end.</p>
     */
    private static Optional<String> readPackageDeclarationFrom(java.nio.file.Path file)
            throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), lenientUtf8()))) {
            String line;
            boolean inBlockComment = false;
            while ((line = reader.readLine()) != null) {
                String code = stripComments(line, inBlockComment);
                inBlockComment = blockCommentStillOpen(line, inBlockComment);
                String trimmed = code.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                // `package\tcom.example;` is legal Java. Requiring the literal
                // "package " sent it to the type check below, which declared it
                // the default package — the defect this method prevents (C1,
                // final audit).
                // lookingAt, not matches: `package com.example; import java.util.List;`
                // is legal on one line, and requiring the whole line to BE the
                // declaration sent it to the type check below, which declared
                // it the default package (C1, audit round 5).
                Matcher pkg = PACKAGE_DECLARATION.matcher(trimmed);
                if (pkg.lookingAt()) {
                    return Optional.of(pkg.group(1).replaceAll("\\s+", ""));
                }
                if (TYPE_DECLARATION.matcher(trimmed).find()) {
                    return Optional.empty();   // default package
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The start of a type declaration — where a package declaration can no
     * longer appear.
     *
     * <p>Applied only to lines with their COMMENTS REMOVED. Matching it against
     * raw lines was a defect of exactly the kind this method exists to prevent:
     * a licence header whose lines do not begin with {@code *} — legal and not
     * rare — stops the scan on any line starting "class hierarchy…" or
     * "record of changes…", the file is declared to be in the default package,
     * and every class under that directory lands in the wrong package.</p>
     */
    private static final Pattern PACKAGE_DECLARATION = Pattern.compile(
        "package\\s+([\\p{L}_$][\\p{L}\\p{N}_$]*(?:\\s*\\.\\s*[\\p{L}_$][\\p{L}\\p{N}_$]*)*)\\s*;");

    private static final Pattern TYPE_DECLARATION = Pattern.compile(
        "^(?:public\\s+|final\\s+|abstract\\s+|sealed\\s+|non-sealed\\s+|static\\s+)*"
            + "(?:class|interface|enum|record|@interface)\\b");

    /** {@code line} with {@code //} and {@code /* *}{@code /} comment text removed. */
    private static String stripComments(String line, boolean inBlockComment) {
        StringBuilder code = new StringBuilder();
        boolean inBlock = inBlockComment;
        for (int i = 0; i < line.length(); i++) {
            if (inBlock) {
                if (line.startsWith("*/", i)) {
                    inBlock = false;
                    i++;
                }
                continue;
            }
            if (line.startsWith("//", i)) {
                break;
            }
            if (line.startsWith("/*", i)) {
                inBlock = true;
                i++;
                continue;
            }
            code.append(line.charAt(i));
        }
        return code.toString();
    }

    /** Whether a block comment is still open after {@code line}. */
    private static boolean blockCommentStillOpen(String line, boolean wasOpen) {
        boolean open = wasOpen;
        for (int i = 0; i < line.length(); i++) {
            if (open) {
                if (line.startsWith("*/", i)) {
                    open = false;
                    i++;
                }
            } else if (line.startsWith("//", i)) {
                break;
            } else if (line.startsWith("/*", i)) {
                open = true;
                i++;
            }
        }
        return open;
    }

    /**
     * A whole file, decoded so that no byte sequence can lose its content.
     *
     * <p>Sprint 28 (C1, final audit). {@link Files#readString} decodes UTF-8
     * STRICTLY, and its {@link java.nio.charset.MalformedInputException} is a
     * checked {@code IOException} — so every reader that wraps it in
     * {@code catch (IOException)} and returns an empty result converts "this
     * file has a byte I could not decode" into "this project declares
     * nothing". One legacy-encoded byte in a {@code pom.xml} or
     * {@code build.gradle} — a vendor name, a copyright line — and the project
     * silently takes the workspace default level. That is the defect this
     * entire sprint exists to end, and it survived three audit rounds here
     * because the exception type was checked and the catch therefore looked
     * correct. The type was never the problem; what the catch DID was.</p>
     *
     * <p>Substituting on malformed input keeps every byte that decodes, which
     * is all any of these readers need: a compliance level, a
     * {@code <module>} name and a {@code sourceCompatibility} are ASCII.</p>
     */
    private static String readStringLenient(java.nio.file.Path file) throws IOException {
        return lenientUtf8().decode(java.nio.ByteBuffer.wrap(Files.readAllBytes(file))).toString();
    }

    /** A UTF-8 decoder that substitutes rather than reports — see {@link #readLinesLenient}. */
    private static CharsetDecoder lenientUtf8() {
        return StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE);
    }

    /**
     * The first {@code maxLines} lines of a file, decoded so that no byte
     * sequence can abort the read.
     *
     * <p>Sprint 28 (C1 audit). {@link Files#lines} decodes LAZILY and strictly:
     * a malformed UTF-8 byte surfaces as an {@link UncheckedIOException} from
     * inside the terminal stream operation — a RuntimeException, which a
     * {@code catch (IOException)} around the try-with-resources does not catch.
     * The consequence is out of all proportion to the cause: one file somewhere
     * in the tree that is not UTF-8 (a source in a legacy encoding, a stray
     * binary named {@code .java}) throws out of source-root discovery and
     * aborts the load of the ENTIRE project. Bazel and unknown-layout projects
     * read a package declaration from every candidate directory, so they meet
     * that file on every load.</p>
     *
     * <p>Decoding with {@link CodingErrorAction#REPLACE} substitutes U+FFFD for
     * what cannot be decoded and reads on. A package declaration or a
     * preference key is ASCII; a file whose relevant line survives is answered
     * correctly, and a file whose does not simply yields no match — instead of
     * taking the project down with it. Genuine I/O failure still throws
     * {@link IOException}, which callers already handle.</p>
     */
    private static List<String> readLinesLenient(java.nio.file.Path file, int maxLines)
            throws IOException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), lenientUtf8()))) {
            String line;
            while (lines.size() < maxLines && (line = reader.readLine()) != null) {
                lines.add(line);
            }
        }
        return lines;
    }

    private static boolean isBazelOutputDirectory(java.nio.file.Path projectRoot, java.nio.file.Path dir) {
        if (dir.equals(projectRoot)) {
            return false;
        }
        java.nio.file.Path relative = projectRoot.relativize(dir);
        String first = relative.getName(0).toString();
        return first.startsWith("bazel-");
    }

    private boolean isBazelJavaPackage(java.nio.file.Path dir) {
        boolean hasBuildFile = Files.exists(dir.resolve("BUILD")) ||
                               Files.exists(dir.resolve("BUILD.bazel"));
        return hasBuildFile && containsJavaFiles(dir);
    }

    private boolean containsJavaFiles(java.nio.file.Path dir) {
        try (Stream<java.nio.file.Path> stream = Files.list(dir)) {
            return stream.anyMatch(p -> p.toString().endsWith(".java"));
        } catch (IOException | UncheckedIOException e) {
            // UncheckedIOException too: Files.list defers the directory read to
            // traversal, so an unreadable directory surfaces as a RuntimeException
            // that this catch would otherwise miss — and one such directory would
            // abort discovery for the whole project.
            log.debug("Could not list {}: {}", dir, e.getMessage());
            return false;
        }
    }

    // ============================================================
    // Portable project-metadata helpers (ADR 0004).
    //
    // Pure java.nio.file.Path + DOM/XML / java.util.jar.Manifest parsing.
    // No JDT, OSGi, or Eclipse Workspace types in helper signatures.
    // Designed to be lifted verbatim into a future Eclipse IDE plugin or
    // LSP-based standalone server.
    // ============================================================

    /**
     * pom.xml &lt;sourceDirectory&gt; / &lt;testSourceDirectory&gt; overrides, and the folders the build-helper-maven-plugin's
     * {@code add-source} ({@code extraMain}) and {@code add-test-source} ({@code extraTest}) executions add.
     */
    record SourceDirs(Optional<java.nio.file.Path> srcMain, Optional<java.nio.file.Path> srcTest,
            List<java.nio.file.Path> extraMain, List<java.nio.file.Path> extraTest) {
        static SourceDirs empty() {
            return new SourceDirs(Optional.empty(), Optional.empty(), List.of(), List.of());
        }
    }

    /**
     * Eclipse .classpath src/lib/output entries.
     *
     * <p>{@code projectRefs} holds the names of REQUIRED PROJECTS — in a
     * {@code .classpath} these are written as {@code kind="src"} entries whose
     * path begins with {@code /}, e.g.
     * {@code <classpathentry kind="src" path="/com.jats2.libs"/>}. They are
     * project references, not source folders, and were previously resolved
     * against the filesystem: {@code projectRoot.resolve("/x")} returns the
     * absolute {@code /x}, which never exists, so every one of them was
     * silently dropped (Sprint 28, mcp#3).</p>
     */
    public record ClasspathInfo(List<java.nio.file.Path> srcPaths,
                          List<java.nio.file.Path> libPaths,
                          Optional<java.nio.file.Path> outputPath,
                          List<String> projectRefs,
                          List<String> containers,
                          List<java.nio.file.Path> testSrcPaths) {
        static ClasspathInfo empty() {
            return new ClasspathInfo(List.of(), List.of(), Optional.empty(), List.of(), List.of(),
                List.of());
        }
    }

    /**
     * Read the top-level &lt;packaging&gt; element from pom.xml.
     * Returns {@code Optional.empty()} when the pom is missing, malformed,
     * or has no &lt;packaging&gt; element (which Maven treats as "jar").
     */
    static Optional<String> readPomPackaging(java.nio.file.Path pomXml) {
        if (!Files.isRegularFile(pomXml)) {
            return Optional.empty();
        }
        try {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document doc = builder.parse(pomXml.toFile());
            // <packaging> is always a direct child of the project root in pom.xml.
            Element root = doc.getDocumentElement();
            if (root == null) {
                return Optional.empty();
            }
            NodeList kids = root.getChildNodes();
            for (int i = 0; i < kids.getLength(); i++) {
                if (kids.item(i) instanceof Element el && "packaging".equals(el.getTagName())) {
                    String text = el.getTextContent();
                    if (text != null) {
                        String trimmed = text.trim();
                        if (!trimmed.isEmpty()) {
                            return Optional.of(trimmed);
                        }
                    }
                }
            }
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Failed to parse pom.xml at {}: {}", pomXml, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * True for Tycho packaging types (eclipse-plugin, eclipse-feature, …)
     * for which Maven's classpath-extraction goal produces misleading results.
     */
    static boolean isTychoPackaging(String packaging) {
        return packaging != null && TYCHO_PACKAGINGS.contains(packaging);
    }

    /**
     * True if {@code projectPath/pom.xml} declares a Tycho packaging type.
     * Used to gate the {@code mvn dependency:build-classpath} shell-out.
     */
    static boolean isTychoProject(java.nio.file.Path projectPath) {
        return readPomPackaging(projectPath.resolve("pom.xml"))
            .map(ProjectImporter::isTychoPackaging)
            .orElse(false);
    }

    /**
     * Read pom.xml &lt;build&gt;&lt;sourceDirectory&gt; and &lt;testSourceDirectory&gt;.
     * Resolves declared paths against the pom's directory.
     * Returns SourceDirs.empty() if pom.xml is absent, malformed, or has no overrides.
     */
    static SourceDirs readPomSourceDirs(java.nio.file.Path pomXml) {
        if (!Files.isRegularFile(pomXml)) {
            return SourceDirs.empty();
        }
        try {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document doc = builder.parse(pomXml.toFile());
            java.nio.file.Path pomDir = pomXml.toAbsolutePath().getParent();
            return new SourceDirs(
                readBuildPath(doc, "sourceDirectory", pomDir),
                readBuildPath(doc, "testSourceDirectory", pomDir),
                readBuildHelperPaths(doc, "add-source", pomDir),
                readBuildHelperPaths(doc, "add-test-source", pomDir)
            );
        } catch (Exception e) {
            log.warn("Failed to parse pom.xml at {}: {}", pomXml, e.getMessage());
            return SourceDirs.empty();
        }
    }

    private static Optional<java.nio.file.Path> readBuildPath(Document doc, String elementName,
            java.nio.file.Path pomDir) {
        NodeList builds = doc.getElementsByTagName("build");
        for (int i = 0; i < builds.getLength(); i++) {
            NodeList kids = ((Element) builds.item(i)).getElementsByTagName(elementName);
            if (kids.getLength() > 0) {
                String text = kids.item(0).getTextContent().trim();
                if (!text.isEmpty()) {
                    // v2.9.1 (dogfood D1): interpolate the basedir properties — real
                    // poms write ${project.basedir}/../..; resolving the literal text
                    // produced a path with a ${...} component that silently failed
                    // the isDirectory filter.
                    return Optional.of(declaredPath(text, pomDir));
                }
            }
        }
        return Optional.empty();
    }

    /** A path as a pom declares it: {@code ${project.basedir}} and {@code ${basedir}} interpolated, resolved against the pom's directory, normalised. */
    private static java.nio.file.Path declaredPath(String text, java.nio.file.Path pomDir) {
        return pomDir.resolve(text.replace("${project.basedir}", pomDir.toString())
                                  .replace("${basedir}", pomDir.toString())).normalize();
    }

    /** The direct child elements of {@code parent} named {@code name}. */
    private static List<Element> childElements(Element parent, String name) {
        List<Element> found = new ArrayList<>();
        NodeList kids = parent.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            if (kids.item(i) instanceof Element el && name.equals(el.getTagName())) {
                found.add(el);
            }
        }
        return found;
    }

    /**
     * The {@code <configuration><sources><source>} paths of the executions of {@code goal} (add-source or add-test-source) of the
     * build-helper-maven-plugin (any groupId) declared in the project's own {@code <build><plugins>}. Nothing under
     * {@code <pluginManagement>} or a profile is read: they declare no execution of this project's build.
     */
    private static List<java.nio.file.Path> readBuildHelperPaths(Document doc, String goal, java.nio.file.Path pomDir) {
        List<java.nio.file.Path> found = new ArrayList<>();
        Element project = doc.getDocumentElement();
        if (project == null) {
            return found;
        }
        for (Element build : childElements(project, "build")) {
            for (Element plugins : childElements(build, "plugins")) {
                for (Element plugin : childElements(plugins, "plugin")) {
                    if (!childElements(plugin, "artifactId").stream()
                            .anyMatch(id -> "build-helper-maven-plugin".equals(id.getTextContent().trim()))) {
                        continue;
                    }
                    for (Element executions : childElements(plugin, "executions")) {
                        for (Element execution : childElements(executions, "execution")) {
                            boolean runsGoal = childElements(execution, "goals").stream()
                                .flatMap(goals -> childElements(goals, "goal").stream())
                                .anyMatch(g -> goal.equals(g.getTextContent().trim()));
                            if (!runsGoal) {
                                continue;
                            }
                            for (Element configuration : childElements(execution, "configuration")) {
                                for (Element sources : childElements(configuration, "sources")) {
                                    for (Element source : childElements(sources, "source")) {
                                        String text = source.getTextContent().trim();
                                        if (!text.isEmpty()) {
                                            found.add(declaredPath(text, pomDir));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return found;
    }

    /** The {@code test} flag of one {@code <classpathentry>}, in either spelling. */
    private static boolean classpathEntryIsTest(Element entry) {
        if ("true".equals(entry.getAttribute("test"))) {
            return true;
        }
        NodeList attrs = entry.getElementsByTagName("attribute");
        for (int i = 0; i < attrs.getLength(); i++) {
            Element attr = (Element) attrs.item(i);
            if ("test".equals(attr.getAttribute("name")) && "true".equals(attr.getAttribute("value"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Read Eclipse .classpath at the project root.
     * Resolves &lt;classpathentry path="..."&gt; values against projectRoot
     * (so "../lib/foo.jar"-style relative refs work).
     * Returns ClasspathInfo.empty() if .classpath is absent or malformed.
     */
    public static ClasspathInfo readEclipseClasspath(java.nio.file.Path projectRoot) {
        java.nio.file.Path file = projectRoot.resolve(".classpath");
        if (!Files.isRegularFile(file)) {
            return ClasspathInfo.empty();
        }
        try {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document doc = builder.parse(file.toFile());
            NodeList entries = doc.getElementsByTagName("classpathentry");
            List<java.nio.file.Path> srcPaths = new ArrayList<>();
            List<java.nio.file.Path> libPaths = new ArrayList<>();
            List<String> projectRefs = new ArrayList<>();
            List<String> containers = new ArrayList<>();
            List<java.nio.file.Path> testSrcPaths = new ArrayList<>();
            Optional<java.nio.file.Path> outputPath = Optional.empty();
            for (int i = 0; i < entries.getLength(); i++) {
                Element entry = (Element) entries.item(i);
                String kind = entry.getAttribute("kind");
                String path = entry.getAttribute("path");
                if (path.isEmpty()) {
                    continue;
                }
                switch (kind) {
                    // Sprint 28 (mcp#3): a kind="src" entry whose path starts
                    // with '/' is a REQUIRED PROJECT, not a source folder —
                    // Eclipse writes project references in exactly this shape.
                    // Resolving it as a directory yields the absolute path
                    // itself (NIO resolve of an absolute path), which never
                    // exists, so all of them used to vanish without a word.
                    case "src" -> {
                        if (path.startsWith("/")) {
                            String name = path.substring(1);
                            if (!name.isEmpty()) {
                                projectRefs.add(name);
                            }
                        } else {
                            java.nio.file.Path resolved = projectRoot.resolve(path).normalize();
                            srcPaths.add(resolved);
                            // Sprint 28 Stage 2: the test flag. Eclipse writes it
                            // as a NESTED element —
                            //   <attributes><attribute name="test" value="true"/></attributes>
                            // — and some hand-written files carry it as a direct
                            // test="true" XML attribute. Read both: the point is
                            // the DECLARATION, whichever way it was spelled.
                            if (classpathEntryIsTest(entry)) {
                                testSrcPaths.add(resolved);
                            }
                        }
                    }
                    case "lib" -> libPaths.add(projectRoot.resolve(path).normalize());
                    case "output" -> outputPath = Optional.of(projectRoot.resolve(path).normalize());
                    case "con" -> containers.add(path);
                    default -> {
                        // "var" (variables) and unknown kinds: ignore.
                    }
                }
            }
            return new ClasspathInfo(srcPaths, libPaths, outputPath, projectRefs, containers,
                testSrcPaths);
        } catch (Exception e) {
            log.warn("Failed to parse .classpath at {}: {}", file, e.getMessage());
            return ClasspathInfo.empty();
        }
    }

    /**
     * The folders a project's tests read their files from, as the test runner puts them on its classpath: every module's test resource
     * folders first, then the main ones. They are read from each build file's own declarations, or Maven's standard folders where none is
     * declared, and are the folders on disk, so no older copy of a file stands in front of the source. A folder declared with a target path
     * counts as the folder that path starts in; one whose target path does not end its own path cannot be named this way and is left out
     * and logged.
     */
    public List<java.nio.file.Path> resourceRoots(java.nio.file.Path projectPath) {
        Set<java.nio.file.Path> tests = new java.util.LinkedHashSet<>();
        Set<java.nio.file.Path> mains = new java.util.LinkedHashSet<>();
        collectResourceRoots(projectPath.toAbsolutePath().normalize(), tests, mains, new HashSet<>(), 0);
        mains.removeAll(tests);
        List<java.nio.file.Path> roots = new ArrayList<>(tests);
        roots.addAll(mains);
        return roots;
    }

    private void collectResourceRoots(java.nio.file.Path dir, Set<java.nio.file.Path> tests, Set<java.nio.file.Path> mains,
            Set<java.nio.file.Path> visited, int depth) {
        if (depth > 10 || !visited.add(dir)) {
            return;
        }
        java.nio.file.Path pom = dir.resolve("pom.xml");
        if (!readPomPackaging(pom).map("pom"::equals).orElse(false)) {
            tests.addAll(readResourceRoots(pom, "testResources", "testResource", "src/test/resources"));
            mains.addAll(readResourceRoots(pom, "resources", "resource", "src/main/resources"));
        }
        if (isMultiModuleProject(dir)) {
            for (java.nio.file.Path module : getModules(dir)) {
                collectResourceRoots(module.normalize(), tests, mains, visited, depth + 1);
            }
        }
    }

    private static List<java.nio.file.Path> readResourceRoots(java.nio.file.Path pomXml, String list, String item, String standard) {
        java.nio.file.Path moduleDir = pomXml.getParent();
        List<Element> declared = new ArrayList<>();
        if (Files.isRegularFile(pomXml)) {
            try {
                Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pomXml.toFile());
                // Direct children only: a plugin's configuration has resources of its own, which are not the build's.
                childrenNamed(doc.getDocumentElement(), "build").forEach(build -> childrenNamed(build, list)
                    .forEach(resources -> declared.addAll(childrenNamed(resources, item))));
            } catch (Exception e) {
                log.warn("Failed to parse pom.xml at {}: {}", pomXml, e.getMessage());
            }
        }
        List<java.nio.file.Path> roots = new ArrayList<>();
        if (declared.isEmpty()) {
            roots.add(moduleDir.resolve(standard));
        }
        for (Element resource : declared) {
            Optional<String> directory = childrenNamed(resource, "directory").stream().map(found -> found.getTextContent().trim()).findFirst();
            if (directory.isEmpty()) {
                continue;
            }
            java.nio.file.Path root = moduleDir.resolve(directory.get().replace("${project.build.directory}", moduleDir.resolve("target").toString())
                .replace("${project.basedir}", moduleDir.toString()).replace("${basedir}", moduleDir.toString())).normalize();
            Optional<String> target = childrenNamed(resource, "targetPath").stream().map(found -> found.getTextContent().trim()).findFirst()
                .filter(path -> !path.isEmpty() && !path.equals("."));
            if (target.isPresent()) {
                java.nio.file.Path under = java.nio.file.Path.of(target.get());
                if (!root.endsWith(under)) {
                    log.warn("{}: resources of {} are copied to {}, which the test runner's classpath cannot name; left out", pomXml, root,
                        target.get());
                    continue;
                }
                for (int i = 0; i < under.getNameCount(); i++) {
                    root = root.getParent();
                }
            }
            roots.add(root);
        }
        roots.removeIf(root -> !Files.isDirectory(root));
        return roots;
    }

    private static List<Element> childrenNamed(Element parent, String name) {
        List<Element> found = new ArrayList<>();
        NodeList kids = parent.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            if (kids.item(i) instanceof Element child && name.equals(child.getTagName())) {
                found.add(child);
            }
        }
        return found;
    }
}
