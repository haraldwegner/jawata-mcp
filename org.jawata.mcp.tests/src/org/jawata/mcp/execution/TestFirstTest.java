package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.execution.TestFirst.Run;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Stage 27 (z5): a developer that builds new behaviour writes the test, sees it fail, writes the production code and sees the tests pass. The
 * rule is read from the worker's own calls (its editor writes, in order) and from what its {@code run_tests} calls showed.
 */
class TestFirstTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PRODUCTION = "/w/org.jawata.mcp/src/org/jawata/mcp/execution/Foo.java";
    private static final String TEST = "/w/org.jawata.mcp.tests/src/org/jawata/mcp/execution/FooTest.java";

    private static ToolCall edit(String path) {
        return new ToolCall("Edit", MAPPER.createObjectNode().put("file_path", path).put("old_string", "a").put("new_string", "b"));
    }

    private static ToolCall write(String path) {
        return new ToolCall("Write", MAPPER.createObjectNode().put("file_path", path).put("content", "x"));
    }

    private static ToolCall runTests() {
        return new ToolCall("mcp__jawata-javata-dev__run_tests", MAPPER.createObjectNode().put("action", "run"));
    }

    private static ToolCall read() {
        return new ToolCall("Read", MAPPER.createObjectNode().put("file_path", PRODUCTION));
    }

    @Test
    @DisplayName("a test written, seen failing, then the production code, then a passing run, has nothing to say")
    void redThenGreenIsRight() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION), runTests()), List.of(Run.RED, Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);

        assertTrue(violations.isEmpty(), "the right order was refused: " + violations);
    }

    @Test
    @DisplayName("production code written before any test was seen failing is named, with the file and the call")
    void productionBeforeRedIsNamed() {
        List<String> violations = TestFirst.violations(List.of(edit(PRODUCTION), write(TEST), runTests(), runTests()), List.of(Run.RED, Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);

        assertAll(
            () -> assertEquals(1, violations.size(), violations.toString()),
            () -> assertTrue(violations.get(0).contains("before a test was seen failing"), violations.get(0)),
            () -> assertTrue(violations.get(0).contains("Foo.java"), violations.get(0)),
            () -> assertTrue(violations.get(0).contains("call 1"), violations.get(0)));
    }

    @Test
    @DisplayName("a run that ran no test (a compile error) is not a red, so the production code after it is named")
    void aCompileErrorIsNotARed() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION), runTests()), List.of(Run.NOT_RUN, Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);

        assertTrue(violations.stream().anyMatch(v -> v.contains("before a test was seen failing")), violations.toString());
    }

    @Test
    @DisplayName("a test that passed before the production code was written was never seen failing, so the production code is named")
    void aTestThatPassedFirstIsNotARed() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION), runTests()), List.of(Run.GREEN, Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);

        assertTrue(violations.stream().anyMatch(v -> v.contains("before a test was seen failing")), violations.toString());
    }

    @Test
    @DisplayName("live (z5): a stub written after the test that makes the next run fail for the behaviour is the way to a red where no tool adds the empty method, and is not named")
    void aStubAfterTheTestThatTheNextRunFailsOnIsNotNamed() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), edit(PRODUCTION), runTests(), edit(PRODUCTION), runTests()), List.of(Run.RED, Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);

        assertTrue(violations.isEmpty(), "the stub the live developer needed was refused: " + violations);
    }

    @Test
    @DisplayName("production code written after the test but followed by a passing run, or by no run, was never seen failing and is named")
    void productionAfterTheTestIsNamedWhenNoRedFollowsIt() {
        List<String> passing = TestFirst.violations(List.of(write(TEST), edit(PRODUCTION), runTests()), List.of(Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);
        List<String> unrun = TestFirst.violations(List.of(write(TEST), edit(PRODUCTION)), List.of(), null, path -> java.util.Optional.empty(), command1 -> false);

        assertAll(
            () -> assertTrue(passing.stream().anyMatch(v -> v.contains("before a test was seen failing") && v.contains("call 2")), passing.toString()),
            () -> assertTrue(unrun.stream().anyMatch(v -> v.contains("before a test was seen failing") && v.contains("call 2")), unrun.toString()));
    }

    @Test
    @DisplayName("C27 audit: a project that lives under a folder named test still has production code, because the folders are read below the worker's own folder")
    void aProjectUnderATestFolderStillHasProductionCode() {
        // absolute on every platform: "/w/..." has no drive letter on Windows, so it is no absolute path there and was read as given (CI, 2026-11-20)
        java.nio.file.Path root = java.nio.file.Path.of("/w/test/proj").toAbsolutePath();

        List<String> production = TestFirst.violations(List.of(edit(root.resolve("src").resolve("Foo.java").toString()), runTests()), List.of(Run.RED), root, path -> java.util.Optional.empty(), command -> false);
        List<String> tests = TestFirst.violations(List.of(write(root.resolve("src").resolve("test").resolve("FooTest.java").toString()), runTests()), List.of(Run.RED), root, path -> java.util.Optional.empty(), command1 -> false);

        assertAll(
            () -> assertTrue(production.stream().anyMatch(v -> v.contains("before a test was seen failing")), production.toString()),
            () -> assertTrue(tests.isEmpty(), "CONTROL: a test file below the worker's folder was read as production: " + tests));
    }

    @Test
    @DisplayName("C27 audit: each new behaviour needs its own red, so production code after a second test that no new red preceded is named, and with its red it is not")
    void aSecondBehaviourNeedsItsOwnRed() {
        List<String> noSecondRed = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION), runTests(), edit(TEST), edit(PRODUCTION), runTests()), List.of(Run.RED, Run.GREEN, Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);
        List<String> withSecondRed = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION), runTests(), edit(TEST), runTests(), edit(PRODUCTION), runTests()), List.of(Run.RED, Run.GREEN, Run.RED, Run.GREEN), null, path -> java.util.Optional.empty(), command1 -> false);

        assertAll(
            () -> assertTrue(noSecondRed.stream().anyMatch(v -> v.contains("before a test was seen failing")), noSecondRed.toString()),
            () -> assertTrue(withSecondRed.isEmpty(), "CONTROL: a second behaviour built red then green was refused: " + withSecondRed));
    }

    @Test
    @DisplayName("C27 audit: when the test run after the code showed no result at all (the tool failed, as it does on Maven and Eclipse plug-in projects), the breach says so and does not claim the test passed")
    void aRunThatShowedNoResultIsSaidSo() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), edit(PRODUCTION), runTests()), List.of(Run.NOT_RUN), null, path -> java.util.Optional.empty(), command -> false);

        assertTrue(violations.stream().anyMatch(v -> v.contains("before a test was seen failing") && v.contains("showed no result")), violations.toString());
    }

    @Test
    @DisplayName("production code that no passing run follows is named")
    void noGreenAfterTheLastProductionChangeIsNamed() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION)), List.of(Run.RED), null, path -> java.util.Optional.empty(), command -> false);

        assertAll(
            () -> assertEquals(1, violations.size(), violations.toString()),
            () -> assertTrue(violations.get(0).contains("no passing run"), violations.get(0)));
    }

    @Test
    @DisplayName("2e W11: only a missing passing run after the last production change is what a run of the tests still mends; a write before the red, alone or beside it, is not")
    void onlyTheMissingPassingRunIsMendedByARun() {
        List<String> onlyTheRun = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION)), List.of(Run.RED), null, path -> java.util.Optional.empty(), command -> false);
        List<String> beforeTheRed = TestFirst.violations(List.of(edit(PRODUCTION), write(TEST), runTests(), runTests()), List.of(Run.RED, Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);
        List<String> both = TestFirst.violations(List.of(edit(PRODUCTION)), List.of(), null, path -> java.util.Optional.empty(), command -> false);

        assertAll(
            () -> assertTrue(TestFirst.lacksOnlyAPassingRun(onlyTheRun), "the missing passing run alone was not read as mendable: " + onlyTheRun),
            () -> assertFalse(TestFirst.lacksOnlyAPassingRun(beforeTheRed), "a write before the red was read as mendable by a run: " + beforeTheRed),
            () -> assertEquals(2, both.size(), "CONTROL: a lone production write breaks the order twice: " + both),
            () -> assertFalse(TestFirst.lacksOnlyAPassingRun(both), "a write before the red beside the missing run was read as mendable: " + both),
            () -> assertFalse(TestFirst.lacksOnlyAPassingRun(List.of()), "a right order was read as lacking a run"));
    }

    @Test
    @DisplayName("a passing run that came before the last production change does not count for it")
    void aGreenBeforeTheLastChangeDoesNotCount() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION), runTests(), edit(PRODUCTION)), List.of(Run.RED, Run.GREEN), null, path -> java.util.Optional.empty(), command -> false);

        assertTrue(violations.stream().anyMatch(v -> v.contains("no passing run")), violations.toString());
    }

    @Test
    @DisplayName("a document and a test file are never production code, and a run with no production change has nothing to order")
    void documentsAndTestsAreNotProduction() {
        List<String> notes = TestFirst.violations(List.of(write("/w/docs/plan.md"), write(TEST), runTests()), List.of(Run.RED), null, path -> java.util.Optional.empty(), command -> false);
        List<String> reading = TestFirst.violations(List.of(read(), runTests()), List.of(Run.GREEN), null, path -> java.util.Optional.empty(), command1 -> false);

        assertAll(
            () -> assertTrue(notes.isEmpty(), notes.toString()),
            () -> assertTrue(reading.isEmpty(), reading.toString()));
    }

    @Test
    @DisplayName("a run_tests call whose result was not recorded counts as no run, never as a red")
    void anUnrecordedRunIsNotARed() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), runTests(), edit(PRODUCTION), runTests()), List.of(), null, path -> java.util.Optional.empty(), command -> false);

        assertTrue(violations.stream().anyMatch(v -> v.contains("before a test was seen failing")), violations.toString());
    }

    @Test
    @DisplayName("the files the languages of this project give to tests are recognised, and a name that only contains test is not")
    void testPathsAreRecognised() {
        assertAll(
            () -> assertTrue(TestFirst.isTestPath("/w/a/FooTest.java")),
            () -> assertTrue(TestFirst.isTestPath("/w/a/FooTests.java")),
            () -> assertTrue(TestFirst.isTestPath("/w/a/FooIT.java")),
            () -> assertTrue(TestFirst.isTestPath("/w/proj/src/test/java/a/Foo.java")),
            () -> assertTrue(TestFirst.isTestPath("/w/org.jawata.mcp.tests/src/a/Foo.java")),
            () -> assertTrue(TestFirst.isTestPath("/w/web/src/foo.test.ts")),
            () -> assertTrue(TestFirst.isTestPath("/w/web/src/foo.spec.ts")),
            () -> assertTrue(TestFirst.isTestPath("/w/crate/tests/foo.rs")),
            () -> assertTrue(TestFirst.isTestPath("/w/crate/src/foo_test.rs")),
            () -> assertTrue(TestFirst.isTestPath("/w/py/test_foo.py")),
            // C27-24: a fixture a test reads is test material, though it carries no test name (the fake agent of the engine's own tests)
            () -> assertTrue(TestFirst.isTestPath("/w/org.jawata.mcp.tests/test-resources/acp/FakeAcpAgent.java.txt")),
            () -> assertTrue(TestFirst.isTestPath("/w/app/src/test-fixtures/Sample.java")),
            () -> assertTrue(TestFirst.isTestPath("/w/app/testdata/input.json")),
            () -> assertFalse(TestFirst.isTestPath("/w/app/src/testing/Foo.java")),
            () -> assertFalse(TestFirst.isTestPath("/w/a/Foo.java")),
            () -> assertFalse(TestFirst.isTestPath("/w/a/Latest.java")),
            () -> assertFalse(TestFirst.isTestPath("/w/a/Contest.java")),
            () -> assertFalse(TestFirst.isTestPath("/w/protests/Foo.java")));
    }

    @Test
    @DisplayName("an editor call is read for the file it writes, whatever the editor names the argument, and a read writes none")
    void theWrittenFileIsRead() {
        ToolCall byPath = new ToolCall("edit", MAPPER.createObjectNode().put("path", PRODUCTION));
        ToolCall byFilePath = new ToolCall("Edit", MAPPER.createObjectNode().put("filePath", PRODUCTION));
        ToolCall byNotebookPath = new ToolCall("NotebookEdit", MAPPER.createObjectNode().put("notebook_path", "/w/analysis.ipynb"));

        assertAll(
            () -> assertEquals(Optional.of(PRODUCTION), TestFirst.writtenFile(edit(PRODUCTION))),
            () -> assertEquals(Optional.of(PRODUCTION), TestFirst.writtenFile(byPath)),
            () -> assertEquals(Optional.of(PRODUCTION), TestFirst.writtenFile(byFilePath)),
            () -> assertEquals(Optional.of("/w/analysis.ipynb"), TestFirst.writtenFile(byNotebookPath), "a notebook edit names its file notebook_path"),
            () -> assertEquals(Optional.empty(), TestFirst.writtenFile(read())),
            () -> assertEquals(Optional.empty(), TestFirst.writtenFile(runTests())));
    }

    @Test
    @DisplayName("28h-C27-24: the loaded model decides what is test code where it holds the file, and the path rule only where it does not")
    void theModelDecidesWhereItHoldsTheFile() {
        String testInACustomRoot = "/w/app/checks/FooChecks.java";
        String productionInAFixturesFolder = "/w/app/src/main/java/fixtures/Foo.java";
        java.util.function.Function<String, Optional<Boolean>> model = path -> testInACustomRoot.equals(path) ? Optional.of(true)
            : productionInAFixturesFolder.equals(path) ? Optional.of(false) : Optional.empty();
        java.util.function.Function<String, Optional<Boolean>> noModel = path -> Optional.empty();

        List<String> custom = TestFirst.violations(List.of(write(testInACustomRoot), runTests(), edit(PRODUCTION), runTests()), List.of(Run.RED, Run.GREEN), null, model, command -> false);
        List<String> customByPathRule = TestFirst.violations(List.of(write(testInACustomRoot), runTests(), edit(PRODUCTION), runTests()), List.of(Run.RED, Run.GREEN), null, noModel, command1 -> false);
        List<String> fixtures = TestFirst.violations(List.of(edit(productionInAFixturesFolder), runTests()), List.of(Run.RED), null, model, command2 -> false);
        List<String> fixturesByPathRule = TestFirst.violations(List.of(edit(productionInAFixturesFolder), runTests()), List.of(Run.RED), null, noModel, command3 -> false);

        assertAll(
            () -> assertTrue(custom.isEmpty(), "a test the model marks was read as production code: " + custom),
            () -> assertFalse(customByPathRule.isEmpty(), "CONTROL: the path rule alone has no word for a test root of this name, so the model's word is what this case is about"),
            () -> assertFalse(fixtures.isEmpty(), "production code in a folder named fixtures was read as test material although the model marks it production"),
            () -> assertTrue(fixturesByPathRule.isEmpty(), "CONTROL: the path rule alone reads a folder named fixtures as test material"));
    }

    @Test
    @DisplayName("28h-C27-24: a file changed past the editor is an unseen production write only when the loaded model, or failing that the path rule, does not call it test code")
    void theModelDecidesWhichUnseenWritesAreProduction() {
        String custom = "app/checks/FooChecks.java";
        List<ToolCall> byShell = List.of(shell("sed -i s/a/b/ FooChecks.java"));

        List<String> withModel = TestFirst.unseenWrites(byShell, Optional.of(List.of(custom)), bare -> Optional.empty(),
            path -> custom.equals(path) ? Optional.of(true) : Optional.empty());
        List<String> byPathRule = TestFirst.unseenWrites(byShell, Optional.of(List.of(custom)), bare -> Optional.empty(), path -> Optional.empty());

        assertAll(
            () -> assertTrue(withModel.isEmpty(), "a test file the model marks was named as an unseen production write: " + withModel),
            () -> assertEquals(1, byPathRule.size(), "CONTROL: without the model the same file is production, so it is named: " + byPathRule));
    }

    private static ToolCall callNamed(String name, String command) {
        return new ToolCall(name, MAPPER.createObjectNode().put("command", command));
    }

    @Test
    @DisplayName("28h z209b T4: a test run made through the jawata shell tool (a prefixed shell call whose command runs a test) takes the next run, as a run_tests call does")
    void aJawataShellTestRunTakesARun() {
        List<String> violations = TestFirst.violations(
            List.of(write(TEST), callNamed("mcp__jawata-javata-dev__shell", "mvn -Dtest=FooTest test"), edit(PRODUCTION),
                callNamed("mcp__jawata-javata-dev__shell", "mvn -Dtest=FooTest test")),
            List.of(Run.RED, Run.GREEN), null, path -> Optional.empty(), org.jawata.mcp.access.TestCommands::runsTests);

        assertTrue(violations.isEmpty(), "a test run made through the jawata shell was not counted as a run: " + violations);
    }

    @Test
    @DisplayName("28h z209b T10: without the predicate a jawata shell test command is no run, a bare shell or Bash call is no run either way, and a run_tests call is a run either way")
    void theTestCommandPredicateDecidesWhichShellCallsAreRuns() {
        List<ToolCall> jawataShell = List.of(write(TEST), callNamed("mcp__jawata-javata-dev__shell", "mvn -Dtest=FooTest test"), runTests(), edit(PRODUCTION), runTests());
        List<ToolCall> bareShell = List.of(write(TEST), callNamed("shell", "mvn -Dtest=FooTest test"), runTests(), edit(PRODUCTION), runTests());
        List<ToolCall> bash = List.of(write(TEST), callNamed("Bash", "mvn -Dtest=FooTest test"), runTests(), edit(PRODUCTION), runTests());
        List<ToolCall> runTestsOnly = List.of(write(TEST), runTests(), edit(PRODUCTION), runTests());
        List<Run> redGreen = List.of(Run.RED, Run.GREEN);

        assertAll(
            () -> assertFalse(TestFirst.violations(jawataShell, redGreen, null, path -> Optional.empty(), org.jawata.mcp.access.TestCommands::runsTests).isEmpty(),
                "with the predicate the jawata shell call takes the first run (a green), so the run_tests calls after it are left without one"),
            () -> assertTrue(TestFirst.violations(jawataShell, List.of(Run.RED, Run.RED, Run.GREEN), null, path -> Optional.empty(),
                org.jawata.mcp.access.TestCommands::runsTests).isEmpty(), "with the predicate the jawata shell call takes a run of its own"),
            () -> assertTrue(TestFirst.violations(jawataShell, redGreen, null, path -> Optional.empty(), command -> false).isEmpty(),
                "the four-argument form counts the same jawata shell call as no run"),
            () -> assertTrue(TestFirst.violations(bareShell, redGreen, null, path -> Optional.empty(), org.jawata.mcp.access.TestCommands::runsTests).isEmpty(),
                "a bare shell call is no run with the predicate"),
            () -> assertTrue(TestFirst.violations(bash, redGreen, null, path -> Optional.empty(), org.jawata.mcp.access.TestCommands::runsTests).isEmpty(),
                "a Bash call is no run with the predicate"),
            () -> assertTrue(TestFirst.violations(runTestsOnly, redGreen, null, path -> Optional.empty(), command1 -> false).isEmpty(), "a run_tests call is a run in the four-argument form"),
            () -> assertTrue(TestFirst.violations(runTestsOnly, redGreen, null, path -> Optional.empty(), org.jawata.mcp.access.TestCommands::runsTests).isEmpty(),
                "a run_tests call is a run in the five-argument form"));
    }

    @Test
    @DisplayName("28h z209b T5 CONTROL: the brain's own shell call, named shell without the prefix, consumes no run, so the run_tests calls take the runs")
    void aShellCallWithoutThePrefixConsumesNoRun() {
        List<String> violations = TestFirst.violations(List.of(write(TEST), callNamed("shell", "mvn -Dtest=FooTest test"), runTests(), edit(PRODUCTION), runTests()), List.of(Run.RED, Run.GREEN), null, path -> Optional.empty(), command -> false);

        assertTrue(violations.isEmpty(), "the brain's own shell call consumed a run: " + violations);
    }

    // ---- what a run_tests answer showed ----

    private static ToolResponse ran(int total, int failed) {
        return ToolResponse.success(Map.of("summary", Map.of("total", total, "passed", total - failed, "failed", failed)));
    }

    @Test
    @DisplayName("a run_tests answer with a failing test is a red, with tests all passing a green, and anything else ran no test")
    void aRunIsClassifiedByWhatItShowed() {
        assertAll(
            () -> assertEquals(Run.RED, TestRuns.classify(ran(3, 1))),
            () -> assertEquals(Run.GREEN, TestRuns.classify(ran(3, 0))),
            () -> assertEquals(Run.NOT_RUN, TestRuns.classify(ran(0, 0)), "a run that found no test is not a passing run"),
            () -> assertEquals(Run.NOT_RUN, TestRuns.classify(ToolResponse.error("COMPILE_ERROR", "does not compile", "fix it"))),
            () -> assertEquals(Run.NOT_RUN, TestRuns.classify(ToolResponse.success(Map.of("state", "RUNNING"))), "a status with no totals is no run"));
    }

    @Test
    @DisplayName("only run_tests answers are kept, per caller, in order, and handed over once")
    void runsAreKeptPerCallerInOrderAndTakenOnce() {
        TestRuns runs = new TestRuns();
        runs.record("plan-1", "run_tests", ran(3, 1), false);
        runs.record("plan-1", "search_symbols", ToolResponse.success("ok"), false);
        runs.record("plan-2", "run_tests", ran(1, 0), false);
        runs.record("plan-1", "run_tests", ran(3, 0), false);

        List<Run> first = runs.take("plan-1");

        assertAll(
            () -> assertEquals(List.of(Run.RED, Run.GREEN), first),
            () -> assertTrue(runs.take("plan-1").isEmpty(), "CONTROL: what was handed over was handed over again"),
            () -> assertEquals(List.of(Run.GREEN), runs.take("plan-2"), "CONTROL: the other caller's run was lost"));
    }

    private static final String CHANGED_PRODUCTION = "org.jawata.mcp/src/org/jawata/mcp/execution/Foo.java";
    private static final String CHANGED_TEST = "org.jawata.mcp.tests/src/org/jawata/mcp/execution/FooTest.java";

    private static ToolCall shell(String command) {
        return new ToolCall("Bash", MAPPER.createObjectNode().put("command", command));
    }

    @Test
    @DisplayName("28h-C27-22: production code a worker changed by a shell or a patch, which no editor write names, is a violation")
    void aProductionFileChangedPastTheEditorIsFlagged() {
        List<String> byShell = TestFirst.unseenWrites(List.of(edit(TEST), shell("sed -i s/a/b/ Foo.java")),
            Optional.of(List.of(CHANGED_TEST, CHANGED_PRODUCTION, "docs/notes.md")), bare -> Optional.empty(), path -> java.util.Optional.empty());
        List<String> byPatch = TestFirst.unseenWrites(
            List.of(new ToolCall("apply_patch", MAPPER.createObjectNode().put("patch", "*** Update File: Foo.java"))),
            Optional.of(List.of(CHANGED_PRODUCTION)), bare -> Optional.empty(), path -> java.util.Optional.empty());

        assertAll(
            () -> assertEquals(1, byShell.size(), "the shell-written production file, and only it, is named: " + byShell),
            () -> assertTrue(byShell.get(0).startsWith(CHANGED_PRODUCTION), byShell.get(0)),
            () -> assertEquals(1, byPatch.size(), "a patch names no file, so the file it changed is named: " + byPatch),
            () -> assertTrue(TestFirst.unseenWrites(List.of(shell("sed -i s/a/b/ Foo.java")), Optional.empty(), bare -> Optional.empty(), path -> java.util.Optional.empty()).isEmpty(),
                "CONTROL: a tree nobody could census names no file"));
    }

    @Test
    @DisplayName("28h-C27-22: a run that called a jawata tool that changes code is not cross-checked, since that tool's changes name no write")
    void aRunWithACodeChangingJawataToolIsNotFlagged() {
        ToolCall rename = new ToolCall("mcp__jawata-javata-dev__rename_symbol", MAPPER.createObjectNode().put("newName", "Bar"));

        List<String> unseen = TestFirst.unseenWrites(List.of(rename, shell("ls")), Optional.of(List.of(CHANGED_PRODUCTION)),
            bare -> Optional.of("rename_symbol".equals(bare)), path -> java.util.Optional.empty());

        assertAll(
            () -> assertTrue(unseen.isEmpty(), "a refactoring's change was refused as an unseen write: " + unseen),
            () -> assertEquals(1, TestFirst.unseenWrites(List.of(rename, shell("ls")), Optional.of(List.of(CHANGED_PRODUCTION)),
                bare -> Optional.of(false), path -> java.util.Optional.empty()).size(), "CONTROL: a tool that changes nothing still leaves the shell's write flagged"));
    }

    @Test
    @DisplayName("28h-C27-22: a changed file an editor write names is the ordinary test-first check's, and is not flagged again")
    void aFileNamedByAnEditorWriteIsNotFlagged() {
        List<String> unseen = TestFirst.unseenWrites(List.of(edit(PRODUCTION), shell("mvn -q test")),
            Optional.of(List.of(CHANGED_PRODUCTION)), bare -> Optional.empty(), path -> java.util.Optional.empty());

        assertAll(
            () -> assertTrue(unseen.isEmpty(), "a file the editor wrote was flagged as unseen: " + unseen),
            () -> assertTrue(TestFirst.unseenWrites(List.of(edit(PRODUCTION)), Optional.of(List.of(CHANGED_PRODUCTION, "other/Bar.java")),
                bare -> Optional.empty(), path -> java.util.Optional.empty()).isEmpty(), "CONTROL: with no shell or patch call, every change is one the editor writes account for"));
    }
}
