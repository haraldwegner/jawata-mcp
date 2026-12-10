package org.jawata.mcp.coverage;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import javax.xml.parsers.DocumentBuilderFactory;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.java.RunnerClasspath;
import org.jawata.mcp.runtime.ChildJvm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Sprint 23 (D5) — targeted mutation testing: PIT (CLI, forked JVM) on a
 * BOUNDED target set — the changed class(es) × the tests that exercise them
 * — strictly opt-in, runtime-bounded, survivors mapped to symbols +
 * candidate missing-assertion locations.
 */
public final class MutationService {

    private static final Logger log = LoggerFactory.getLogger(MutationService.class);

    /**
     * The two strings the engine and the PIT plugin in org.jawata.testrunner share: the system
     * property naming the file of tests that abort before any mutation, and the mark the plugin
     * appends to the name of a test that aborted under one. They are written twice, once on each side
     * of a jar boundary, and AbortConversionTest is what fails if they drift: no abort is reported.
     */
    static final String ABORT_BASELINE_PROPERTY = "jawata.pit.abortBaseline";
    static final String ABORT_MARK = " [ABORTED UNDER MUTATION]";

    /**
     * The system property the engine names the changed-lines file in, and the PIT plugin's ChangedLinesInterceptor reads. It must stand
     * between the java binary and {@code -cp}: PIT's {@code --jvmArgs} reaches only its child JVMs, and the interceptors run in the parent.
     * Written twice, once on each side of a jar boundary; CoverageMutationChangedLinesTest is what fails if the two drift.
     */
    static final String CHANGED_LINES_PROPERTY = "jawata.pit.changedLines";

    public static final class Result {
        public boolean ran;
        /** The folder PIT's report goes to (and the changed-lines file); set in every case. */
        public Path reportDir;
        /** True when no target class has a changed line, so PIT was not started; {@link #ran} is true and no mutant ran. */
        public boolean noChangedLine;
        public String note;
        public int killed;
        public int survived;
        public int timedOutMutations;
        public int noCoverage;
        /**
         * Mutations a test ABORTED under, having passed before them: the gate swallowed the defect
         * (sprint spec D41). Not in {@link #killed} and not in {@link #survived}, which is where
         * PIT itself puts them, because it counts an abort as a pass.
         */
        public int abortConverted;
        public List<Map<String, Object>> abortConversions = new ArrayList<>();
        public List<Map<String, Object>> survivors = new ArrayList<>();

        /**
         * The one count a hire's gate reads: the mutations nothing rejected, which are the survivors
         * (changes no test noticed) and the abort conversions (changes a test aborted under instead of
         * failing, which PIT itself counts as survivors).
         */
        public int errorCount() {
            return survived + abortConverted;
        }

        /** Every mutation the run classified, whatever came of it. */
        public int mutationsConsidered() {
            return killed + survived + abortConverted + timedOutMutations + noCoverage;
        }
        public long timeMs;
        public String stderrTail = "";
    }

    /**
     * The command line of the PIT JVM: the java of the project's runtime (the host's for that project, else the engine's own), PIT's
     * toolchain plus the project's classpath, and PIT's arguments.
     *
     * @param projectName   the project the run is for, or null for the engine's own runtime
     * @param toolClasspath PIT's own jars
     * @param projectCp     the project's classpath
     * @param reportDir     where PIT writes its report
     * @param targetClasses production classes to mutate
     * @param targetTests   the exercising tests
     * @param sourceRoots   where the project's sources are
     * @param changedLinesFile the file of the changed lines the PIT plugin's filter reads, or null for no filter (the command is then what it
     *                         was before the filter existed)
     * @return the command, program first
     */
    public static List<String> command(String projectName, List<Path> toolClasspath, Set<String> projectCp, Path reportDir,
                                       List<String> targetClasses, List<String> targetTests, List<String> sourceRoots, Path changedLinesFile) {
        List<String> cmd = new ArrayList<>();
        cmd.add(ChildJvm.binary(projectName, "java").toString());
        if (changedLinesFile != null) {
            cmd.add("-D" + CHANGED_LINES_PROPERTY + "=" + changedLinesFile.toAbsolutePath());
        }
        cmd.add("-cp");
        cmd.add(String.join(File.pathSeparator,
            toolClasspath.stream().map(Path::toString).toList())
            + File.pathSeparator + String.join(File.pathSeparator, projectCp));
        cmd.add("org.pitest.mutationtest.commandline.MutationCoverageReport");
        cmd.add("--reportDir");
        cmd.add(reportDir.toString());
        cmd.add("--targetClasses");
        cmd.add(String.join(",", targetClasses));
        cmd.add("--targetTests");
        cmd.add(String.join(",", targetTests));
        cmd.add("--sourceDirs");
        cmd.add(String.join(",", sourceRoots));
        cmd.add("--outputFormats");
        cmd.add("XML");
        cmd.add("--timestampedReports");
        cmd.add("false");
        // The file PIT's coverage JVM writes the tests that abort UNMUTATED to, and its mutation JVM
        // reads: such a test aborts under every mutation too, so it converted nothing.
        cmd.add("--jvmArgs");
        cmd.add("-D" + ABORT_BASELINE_PROPERTY + "=" + reportDir.resolve("aborting-before-mutation.txt"));
        return cmd;
    }

    /**
     * @param projectName      the project the run is for, so the host's runtime for it runs PIT; null runs it on the engine's own runtime
     * @param projectClasspath what the project's own code needs at run time, as paths (the language's answer)
     * @param projectFolder    the folder PIT starts in
     * @param targetClasses    production classes to mutate (globs ok)
     * @param targetTests      the exercising tests (from attribution or explicit)
     * @param sourceRoots      where the project's sources are
     * @param timeoutSeconds   how long PIT may run before it is reaped
     * @param changedLinesByFile the lines the git diff changed, by repository-relative path; null when they are not known, and then every
     *                         mutant of the target classes runs. When it is not null and no target class (none a glob) has a changed line,
     *                         PIT is not started and the result says so ({@link Result#noChangedLine})
     */
    public Result run(String projectName, List<String> projectClasspath, java.nio.file.Path projectFolder, List<String> targetClasses, List<String> targetTests, List<String> sourceRoots, int timeoutSeconds, java.util.Map<String, java.util.Set<Integer>> changedLinesByFile)
            throws Exception {
        Result result = new Result();
        Path reportDir = Files.createTempDirectory("jawata-pit-");
        result.reportDir = reportDir;

        if (changedLinesByFile != null && noTargetClassHasAChangedLine(targetClasses, changedLinesByFile)) {
            result.ran = true;
            result.noChangedLine = true;
            return result;
        }

        // PIT JVM classpath: the PIT toolchain + the UNFILTERED project
        // classpath (PIT drives the project's own test engine).
        List<Path> cp = new ArrayList<>();
        cp.add(RunnerClasspath.toolJar("pitest-command-line-"));
        cp.add(RunnerClasspath.toolJar("pitest-entry-"));
        cp.add(RunnerClasspath.toolJar("pitest-1"));
        cp.add(RunnerClasspath.toolJar("pitest-junit5-plugin-"));
        // The same plugin with one difference (S10-10): a test that ABORTS under a mutation, having
        // passed before it, is reported as the mutation's killer under a mark, so the report can tell
        // an abort from a survivor. PIT's own plugin counts an abort as a pass.
        cp.add(RunnerClasspath.toolJar("org.jawata.pitplugin-"));
        // The junit5 plugin needs the platform launcher; user projects'
        // jupiter aggregates don't carry it.
        cp.add(RunnerClasspath.toolJar("junit-platform-launcher-"));
        // PIT's XML reporter needs commons-text (+lang3).
        cp.add(RunnerClasspath.toolJar("commons-text-"));
        cp.add(RunnerClasspath.toolJar("commons-lang3-"));
        Set<String> projectCp = new LinkedHashSet<>(projectClasspath);

        Path changedLinesFile = changedLinesByFile == null ? null : writeChangedLines(reportDir.resolve("changed-lines.txt"), changedLinesByFile);
        List<String> cmd = command(projectName, cp, projectCp, reportDir, targetClasses, targetTests, sourceRoots, changedLinesFile);

        long start = System.nanoTime();
        // The SPAWN crosses the boundary; the two streams stay here, because
        // this site reads stdout and stderr SEPARATELY (stderr is the error
        // report shown to the user, stdout is only drained).
        Process p = HostProcesses.system().start(
            HostCommand.of(cmd)
                .in(projectFolder)
                .withSeparateStderr());
        StringBuilder err = new StringBuilder();
        Thread gobbler = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (err.length() < 20_000) err.append(line).append('\n');
                }
            } catch (Exception ignored) { }
        });
        gobbler.setDaemon(true);
        gobbler.start();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            while (r.readLine() != null) { /* drain */ }
        }
        boolean finished = p.waitFor(Math.max(30, timeoutSeconds), TimeUnit.SECONDS);
        result.timeMs = (System.nanoTime() - start) / 1_000_000L;
        if (!finished) {
            p.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
            result.note = "PIT exceeded the declared time bound (" + timeoutSeconds
                + " s) and was reaped — no mutation claims.";
            return result;
        }
        result.stderrTail = err.toString();

        Path mutationsXml = reportDir.resolve("mutations.xml");
        if (!Files.isRegularFile(mutationsXml) || Files.size(mutationsXml) == 0) {
            result.note = "PIT produced no usable mutations.xml (exit " + p.exitValue()
                + ") — see stderr.";
            return result;
        }
        try {
            parse(mutationsXml, result);
        } catch (Exception e) {
            result.note = "PIT report unparsable (" + e.getMessage() + "; exit "
                + p.exitValue() + ") — see stderr.";
            return result;
        }
        result.ran = true;
        return result;
    }

    /**
     * True when PIT has nothing to mutate: every target class is named (a glob may match anything, so it counts as having a changed line) and
     * none of them has a changed line. The mapping from a class to its changed lines is MutationVerdict's, not a second one.
     */
    private static boolean noTargetClassHasAChangedLine(List<String> targetClasses, Map<String, Set<Integer>> changedLinesByFile) {
        for (String targetClass : targetClasses) {
            if (targetClass.contains("*") || !MutationVerdict.changedLinesOf(Map.<String, Object>of("symbol", targetClass), changedLinesByFile).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** Writes one line per changed Java file: its repository-relative path, a tab and its changed lines, comma-separated; the PIT plugin reads it. */
    private static Path writeChangedLines(Path file, Map<String, Set<Integer>> changedLinesByFile) throws java.io.IOException {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Set<Integer>> one : new java.util.TreeMap<>(changedLinesByFile).entrySet()) {
            if (one.getKey().endsWith(".java")) {
                lines.add(one.getKey() + "\t" + one.getValue().stream().sorted().map(String::valueOf).collect(java.util.stream.Collectors.joining(",")));
            }
        }
        return Files.write(file, lines, StandardCharsets.UTF_8);
    }

    private static void parse(Path mutationsXml, Result result) throws Exception {
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(mutationsXml.toFile());
        NodeList mutations = doc.getElementsByTagName("mutation");
        for (int i = 0; i < mutations.getLength(); i++) {
            Element m = (Element) mutations.item(i);
            String status = m.getAttribute("status");
            // The killer is the first test to reject the mutation. Our plugin marks one that ABORTED
            // under it (a failed assumption), where PIT's own would have counted a pass.
            String killer = text(m, "killingTest");
            boolean aborted = "KILLED".equals(status) && killer.contains(ABORT_MARK);
            switch (status) {
                case "KILLED" -> {
                    if (aborted) {
                        result.abortConverted++;
                    } else {
                        result.killed++;
                    }
                }
                case "SURVIVED" -> result.survived++;
                case "TIMED_OUT" -> result.timedOutMutations++;
                case "NO_COVERAGE" -> result.noCoverage++;
                default -> { }
            }
            if ("SURVIVED".equals(status)) {
                Map<String, Object> row = mutationRow(m);
                row.put("candidateAssertion", "assert the behavior of " + row.get("symbol")
                    + " at line " + row.get("line")
                    + " — the mutation '" + row.get("description")
                    + "' changed the code and NO test noticed");
                result.survivors.add(row);
            }
            if (aborted) {
                Map<String, Object> row = mutationRow(m);
                row.put("abortedTests", killer.replace(ABORT_MARK, ""));
                row.put("candidateAssertion", "the test aborted instead of failing under the mutation '"
                    + row.get("description") + "' in " + row.get("symbol") + " at line " + row.get("line")
                    + " — an assumption or a skip swallowed the defect; make the check an assertion");
                result.abortConversions.add(row);
            }
        }
        log.info("PIT: {} killed, {} survived, {} aborted under mutation, {} timed out, {} no-coverage",
            result.killed, result.survived, result.abortConverted, result.timedOutMutations,
            result.noCoverage);
    }

    /** Where a mutation is, in the terms every row of the report shares. */
    private static Map<String, Object> mutationRow(Element mutation) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("symbol", text(mutation, "mutatedClass") + "#" + text(mutation, "mutatedMethod"));
        row.put("line", Integer.parseInt(text(mutation, "lineNumber")));
        row.put("mutator", text(mutation, "mutator").replaceAll(".*\\.", ""));
        row.put("description", text(mutation, "description"));
        return row;
    }

    private static String text(Element parent, String tag) {
        NodeList list = parent.getElementsByTagName(tag);
        return list.getLength() == 0 ? "" : list.item(0).getTextContent();
    }
}
