package org.jawata.mcp.tools.verification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jawata.mcp.coverage.MutationService;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.RunTestsTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Row 28hb-225, piece 1: coverage_mutation mutates ONLY the lines the git diff changed. The fixture {@code coverage-lines-target} holds
 * {@code Lines} with three methods, one mutable line each (7, 11 and 15), and {@code LinesTest}, which runs all three and asserts nothing, so
 * every mutant that is run survives. Each test makes the loaded copy of that project a git repository whose root is the folder the engine
 * reads the diff in (the project's own folder, {@code <temp>/coverage-lines-target}), commits it, and changes what the test names.
 *
 * <p>The filter lives in two jars. The engine maps a target class to its changed lines with MutationVerdict#changedLinesOf; the PIT plugin's
 * ChangedLinesInterceptor applies the same suffix rule to a mutant's file. This class is what fails if the two drift.
 */
class CoverageMutationChangedLinesTest {

    private static final String NO_CHANGED_LINE = "no changed line in the target classes";
    private static final int MINUS_LINE = 11;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private RunTestsTool tool;
    private ObjectMapper om;
    private String covDirBefore;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        covDirBefore = System.getProperty("jawata.coverage.dir");
        System.setProperty("jawata.coverage.dir", Files.createTempDirectory("jawata-cov-store-").toString());
        service = helper.loadProjectCopy("coverage-lines-target");
        tool = new RunTestsTool(() -> service, new org.jawata.mcp.java.JavaProvider(() -> service)::testRuntime);
        om = new ObjectMapper();
        project = helper.getTempDirectory().resolve("coverage-lines-target");
        initRepository(project);
    }

    /** Makes the project folder a git repository with one commit of everything in it; CoverageMutationHintsTest builds the same one. */
    static void initRepository(Path project) throws Exception {
        git(project, "init", "-q", "-b", "main");
        git(project, "config", "user.name", "Lines Test");
        git(project, "config", "user.email", "lines@example.com");
        git(project, "config", "commit.gpgsign", "false");
        git(project, "add", "-A");
        git(project, "commit", "-q", "-m", "base");
    }

    @AfterEach
    void restore() {
        if (covDirBefore == null) {
            System.clearProperty("jawata.coverage.dir");
        } else {
            System.setProperty("jawata.coverage.dir", covDirBefore);
        }
    }

    @Test
    @DisplayName("R-1: only the one changed line of minus is mutated, and every mutant that runs survives")
    void r1OnlyTheChangedLineIsMutated() throws Exception {
        changeMinus(project);

        Map<String, Object> data = mutation(List.of("com.example.cov.Lines"), "worktree", null);

        assertOnlyTheMinusLine(data);
    }

    @Test
    @DisplayName("R-2a: a change in another file leaves no changed line in the target class: PIT is not started")
    void r2aAChangeInAnotherFileStartsNoPit() throws Exception {
        changeTheTestFile();

        Map<String, Object> data = mutation(List.of("com.example.cov.Lines"), "worktree", null);

        assertNoPitStarted(data);
    }

    @Test
    @DisplayName("R-2b: a clean worktree leaves no changed line in the target class: PIT is not started")
    void r2bACleanWorktreeStartsNoPit() throws Exception {
        Map<String, Object> data = mutation(List.of("com.example.cov.Lines"), "worktree", null);

        assertNoPitStarted(data);
    }

    @Test
    @DisplayName("R-2c: a glob target may match, so PIT starts although no file of the glob's classes changed")
    void r2cAGlobTargetStartsPit() throws Exception {
        changeTheTestFile();

        Map<String, Object> data = mutation(List.of("com.example.cov.Li*"), "worktree", null);

        assertFalse(NO_CHANGED_LINE.equals(data.get("verdict")), "a glob is 'may match': the sentence is for a run that did not start; got: " + data);
        assertNotNull(data.get("reportDir"), "the answer must name the report folder; got: " + data);
        boolean started = "no-result".equals(data.get("state"))
            || Files.isRegularFile(Path.of(String.valueOf(data.get("reportDir"))).resolve("mutations.xml"));
        assertTrue(started, "PIT must have been started for the glob (a no-result state, or a mutations.xml in the report folder); got: " + data);
    }

    @Test
    @DisplayName("R-4a: with no diff argument the default worktree diff is read")
    void r4aTheDefaultDiffIsTheWorktree() throws Exception {
        changeMinus(project);

        Map<String, Object> data = mutation(List.of("com.example.cov.Lines"), null, null);

        assertOnlyTheMinusLine(data);
    }

    @Test
    @DisplayName("R-4b: diff=range over HEAD~1..HEAD mutates only the lines of that commit")
    void r4bARangeNamesTheCommittedChange() throws Exception {
        changeMinus(project);
        git(project, "commit", "-q", "-am", "second");

        Map<String, Object> data = mutation(List.of("com.example.cov.Lines"), "range", "HEAD~1..HEAD");

        assertOnlyTheMinusLine(data);
    }

    @Test
    @DisplayName("R-5: the changed-lines file is a -D right after the java binary, before -cp; with null the command is what it was")
    void r5TheChangedLinesFileIsASystemPropertyOfThePitJvm() {
        List<Path> pit = List.of(Path.of("/t/pit.jar"));
        Set<String> projectCp = new LinkedHashSet<>(List.of("/p/classes", "/p/test-classes"));
        Path reportDir = Path.of("/r");

        List<String> with = MutationService.command(null, pit, projectCp, reportDir, List.of("a.B"), List.of("a.BTest"), List.of("/p/src"),
            Path.of("/r/changed-lines.txt"));
        List<String> without = MutationService.command(null, pit, projectCp, reportDir, List.of("a.B"), List.of("a.BTest"), List.of("/p/src"), null);

        // the property carries the file's absolute path, which on Windows takes a drive (CI #198: D:\r\changed-lines.txt)
        assertEquals("-Djawata.pit.changedLines=" + Path.of("/r/changed-lines.txt").toAbsolutePath(), with.get(1), "got: " + with);
        assertEquals("-cp", with.get(2), "got: " + with);
        assertEquals("-cp", without.get(1), "got: " + without);
        assertFalse(without.stream().anyMatch(one -> one.contains("jawata.pit.changedLines")), "got: " + without);
        List<String> rest = new ArrayList<>(with);
        rest.remove(1);
        int features = rest.indexOf("--features");
        if (features >= 0) {
            rest.remove(features + 1);
            rest.remove(features);
        }
        assertEquals(without, rest, "apart from the property (and the feature switch, if the factory is not on by default) the command is the same");
    }

    private void assertOnlyTheMinusLine(Map<String, Object> data) {
        assertEquals(null, data.get("state"), "PIT must produce a result; got: " + data.get("note") + " stderr: " + data.get("stderrTail"));
        List<Map<String, Object>> survivors = cast(data.get("survivors"));
        Map<String, Object> summary = cast2(data.get("summary"));
        List<Object> lines = survivors.stream().map(one -> one.get("line")).toList();
        assertTrue(lines.stream().allMatch(one -> ((Number) one).intValue() == MINUS_LINE),
            "every mutant that ran must sit on line " + MINUS_LINE + "; the survivors sit on lines " + lines + " (" + survivors.size()
                + " survived, summary " + summary + ")");
        int run = number(data, "mutantsRun");
        assertTrue(run > 0, "mutantsRun must be greater than 0; got: " + run + " in " + data);
        assertEquals(run, ((Number) summary.get("survived")).intValue(), "the test asserts nothing, so every mutant that ran survives; got: " + data);
        assertEquals(run, survivors.size(), "every run mutant is a survivor row; got: " + data);
    }

    private void assertNoPitStarted(Map<String, Object> data) {
        assertEquals(0, number(data, "mutantsRun"), "no mutant may run; got: " + data);
        assertEquals(NO_CHANGED_LINE, data.get("verdict"), "got: " + data);
        assertEquals(0, number(data, "errorCount"), "got: " + data);
        assertFalse(data.containsKey("state"), "an answer with no run has no state; got: " + data);
        assertNotNull(data.get("reportDir"), "the answer must name the report folder; got: " + data);
        Path report = Path.of(String.valueOf(data.get("reportDir")));
        assertTrue(Files.isDirectory(report), "the report folder exists: " + report);
        assertFalse(Files.exists(report.resolve("mutations.xml")), "PIT was not started, so it wrote no mutations.xml into " + report);
    }

    /** The one uncommitted change of the fixture: line 11 of Lines, the body of minus. */
    static void changeMinus(Path project) throws Exception {
        Path lines = project.resolve("src/main/java/com/example/cov/Lines.java");
        String text = Files.readString(lines, StandardCharsets.UTF_8);
        assertTrue(text.contains("return a - b;"), "the fixture's minus line is there");
        Files.writeString(lines, text.replace("return a - b;", "return b - a;"), StandardCharsets.UTF_8);
    }

    private void changeTheTestFile() throws Exception {
        Path test = project.resolve("src/test/java/com/example/cov/LinesTest.java");
        String text = Files.readString(test, StandardCharsets.UTF_8);
        assertTrue(text.contains("lines.plus(2, 3);"), "the fixture's test line is there");
        Files.writeString(test, text.replace("lines.plus(2, 3);", "lines.plus(3, 2);"), StandardCharsets.UTF_8);
    }

    private Map<String, Object> mutation(List<String> targetClasses, String diff, String range) {
        ObjectNode args = om.createObjectNode();
        args.put("action", "coverage_mutation");
        var classes = args.putArray("targetClasses");
        targetClasses.forEach(classes::add);
        args.putArray("targetTests").add("com.example.cov.LinesTest");
        args.put("timeoutSeconds", 300);
        if (diff != null) {
            args.put("diff", diff);
        }
        if (range != null) {
            args.put("range", range);
        }
        ToolResponse r = tool.execute(args);
        assertTrue(r.isSuccess(), "mutation run failed: " + r.getError());
        return cast2(r.getData());
    }

    private static int number(Map<String, Object> data, String key) {
        Object value = data.get(key);
        return value instanceof Number n ? n.intValue() : -1;
    }

    private static void git(Path project, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", project.toString()));
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "git timed out: " + command);
        assertEquals(0, p.exitValue(), "git " + String.join(" ", args) + " failed: " + out);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> cast(Object o) {
        return o == null ? List.of() : (List<Map<String, Object>>) o;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast2(Object o) {
        return (Map<String, Object>) o;
    }
}
