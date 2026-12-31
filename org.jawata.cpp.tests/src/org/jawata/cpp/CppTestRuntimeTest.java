package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.jawata.spi.lang.TestReport;
import org.jawata.spi.lang.TestRow;
import org.jawata.spi.lang.TestSelection;
import org.junit.jupiter.api.Test;

/**
 * The C++ test runtime over CTest, on a copy of the sample. The copy is configured here with the ninja folder first on the PATH the
 * runtime gets, because SampleCopy#configure reads the JVM's own PATH.
 */
class CppTestRuntimeTest {

    private static final Supplier<String> PATH = () -> SearchPaths.withPath(SearchPaths.tempFolder("35a-tools", "ninja", "bin"));

    private static final NullProgressMonitor MONITOR = new NullProgressMonitor();

    private interface Body {
        void run(SampleCopy copy, CppWorkspace workspace) throws Exception;
    }

    /** Makes a copy (configured with CMake, or with a hand-written compile database only), opens it, and cleans up. */
    private static void withCopy(boolean configured, Body body) throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        try {
            if (configured) {
                configure(copy);
            } else {
                copy.writeCompileDatabase();
            }
            CppWorkspace workspace = workspaceOf(copy);
            try {
                body.run(copy, workspace);
            } finally {
                workspace.close();
            }
        } finally {
            copy.delete();
        }
    }

    private static void configure(SampleCopy copy) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("cmake", "-S", copy.root().toString(), "-B",
            copy.root().resolve("build").toString(), "-G", "Ninja", "-DCMAKE_EXPORT_COMPILE_COMMANDS=ON")
            .directory(copy.root().toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.environment().put("PATH", PATH.get());
        assertEquals(0, pb.start().waitFor(), "cmake configure of the test copy failed");
    }

    private static CppWorkspace workspaceOf(SampleCopy copy) {
        CppWorkspace workspace = new CppWorkspace(PATH);
        workspace.addProjectAt(copy.root());
        return workspace;
    }

    private static String nameOf(CppWorkspace workspace) {
        return workspace.projects().get(0).key();
    }

    private static Set<String> namesOf(TestReport report) {
        return report.rows().stream().map(TestRow::name).collect(Collectors.toSet());
    }

    private static TestSelection whole(String name) {
        return new TestSelection(name, "auto", List.of(), List.of(), List.of(), 120);
    }

    private static TestSelection cases(String name, String... classes) {
        return new TestSelection(name, "auto", List.of(), List.of(classes), List.of(), 120);
    }

    @Test
    void aConfiguredSampleBuildsWithNoReason() throws Exception {
        withCopy(true, (copy, workspace) -> assertEquals(Optional.empty(),
            new CppTestRuntime(workspace, PATH).buildAndCheck(nameOf(workspace), MONITOR)));
    }

    @Test
    void theFrameworkIsCTestAndTheFolderIsTheBuildFolder() throws Exception {
        withCopy(true, (copy, workspace) -> {
            CppTestRuntime runtime = new CppTestRuntime(workspace, PATH);
            String name = nameOf(workspace);
            assertEquals(Optional.of("ctest"), runtime.frameworkFor(name, "auto"));
            assertEquals(Optional.empty(), runtime.frameworkFor(name, "junit"));
            assertEquals(copy.root().resolve("build").toRealPath(), runtime.workingFolder(name).toRealPath());
        });
    }

    @Test
    void aWholeSuiteRunReportsTheThreeCasesAsPassed() throws Exception {
        withCopy(true, (copy, workspace) -> {
            CppTestRuntime runtime = new CppTestRuntime(workspace, PATH);
            String name = nameOf(workspace);
            assertEquals(Optional.empty(), runtime.buildAndCheck(name, MONITOR));
            TestReport report = runtime.run(whole(name), MONITOR);
            assertEquals(Optional.empty(), report.refusal(), "the run was refused");
            assertEquals(Set.of("square_area", "circle_area", "standalone_value"), namesOf(report));
            assertEquals(3, report.rows().size(), "one row per case");
            assertTrue(report.rows().stream().allMatch(row -> row.outcome() == TestRow.Outcome.PASSED), "a case did not pass: " + report.rows());
            assertEquals("ctest", report.details().get("framework"));
            assertEquals(0, report.details().get("exitCode"));
        });
    }

    @Test
    void aSelectionOfOneCaseRunsOnlyThatCase() throws Exception {
        withCopy(true, (copy, workspace) -> {
            CppTestRuntime runtime = new CppTestRuntime(workspace, PATH);
            String name = nameOf(workspace);
            assertEquals(Optional.empty(), runtime.buildAndCheck(name, MONITOR));
            TestReport report = runtime.run(cases(name, "circle_area"), MONITOR);
            assertEquals(Optional.empty(), report.refusal(), "the run was refused");
            assertEquals(1, report.rows().size(), "rows: " + report.rows());
            assertEquals("circle_area", report.rows().get(0).name());
            assertEquals(TestRow.Outcome.PASSED, report.rows().get(0).outcome());
        });
    }

    @Test
    void aPlantedFailureTurnsExactlyThatCaseRed() throws Exception {
        withCopy(true, (copy, workspace) -> {
            Path tests = copy.root().resolve("tests/sample_tests.cpp");
            Files.writeString(tests, Files.readString(tests).replace("3.141592653589793", "3.0"));
            CppTestRuntime runtime = new CppTestRuntime(workspace, PATH);
            String name = nameOf(workspace);
            assertEquals(Optional.empty(), runtime.buildAndCheck(name, MONITOR));
            TestReport report = runtime.run(whole(name), MONITOR);
            assertEquals(Optional.empty(), report.refusal(), "the run was refused");
            assertEquals(3, report.rows().size(), "rows: " + report.rows());
            List<TestRow> failed = report.rows().stream().filter(row -> row.outcome() == TestRow.Outcome.FAILED).toList();
            assertEquals(1, failed.size(), "failed rows: " + failed);
            assertEquals("circle_area", failed.get(0).name());
            assertEquals(2, report.rows().stream().filter(row -> row.outcome() == TestRow.Outcome.PASSED).count());
        });
    }

    @Test
    void aNameCTestDoesNotHoldIsRefused() throws Exception {
        withCopy(true, (copy, workspace) -> {
            CppTestRuntime runtime = new CppTestRuntime(workspace, PATH);
            TestReport report = runtime.run(cases(nameOf(workspace), "no_such_case"), MONITOR);
            assertEquals(Optional.of("ctest holds no test named no_such_case."), report.refusal());
        });
    }

    @Test
    void aPackageScopeIsRefusedInOneSentenceAndRunsNoCase() throws Exception {
        withCopy(true, (copy, workspace) -> {
            CppTestRuntime runtime = new CppTestRuntime(workspace, PATH);
            TestSelection scoped = new TestSelection(nameOf(workspace), "auto", List.of("sample"), List.of(), List.of(), 120);
            TestReport report = runtime.run(scoped, MONITOR);
            assertEquals(Optional.of("ctest names tests, not packages: name the cases with scope kind class or method."), report.refusal());
            assertTrue(report.rows().isEmpty(), "rows: " + report.rows());
        });
    }

    @Test
    void aCompileErrorInASourceFileIsAReasonFromTheBuild() throws Exception {
        withCopy(true, (copy, workspace) -> {
            Path square = copy.root().resolve("src/square.cpp");
            Files.writeString(square, Files.readString(square) + "\nint broken = \"text\";\n");
            Optional<String> reason = new CppTestRuntime(workspace, PATH).buildAndCheck(nameOf(workspace), MONITOR);
            assertTrue(reason.isPresent() && reason.get().startsWith("cmake --build failed with exit "), "reason: " + reason);
        });
    }

    @Test
    void aRunBuildsTheProjectFirstSoNoCaseIsNotRun() throws Exception {
        withCopy(true, (copy, workspace) -> {
            CppTestRuntime runtime = new CppTestRuntime(workspace, PATH);
            String name = nameOf(workspace);
            TestReport report = runtime.run(whole(name), MONITOR);
            assertEquals(Optional.empty(), report.refusal(), "the run was refused");
            assertEquals(Set.of("square_area", "circle_area", "standalone_value"), namesOf(report));
            assertEquals(3, report.rows().size(), "one row per case");
            assertTrue(report.rows().stream().allMatch(row -> row.outcome() == TestRow.Outcome.PASSED), "a case did not pass: " + report.rows());
        });
    }

    @Test
    void aRunOverASourceThatDoesNotCompileIsRefusedWithTheBuildsReason() throws Exception {
        withCopy(true, (copy, workspace) -> {
            Path square = copy.root().resolve("src/square.cpp");
            Files.writeString(square, Files.readString(square) + "\nint broken = \"text\";\n");
            TestReport report = new CppTestRuntime(workspace, PATH).run(whole(nameOf(workspace)), MONITOR);
            String reason = report.refusal().orElse("");
            assertTrue(reason.startsWith("cmake --build failed with exit "), "refusal: " + reason);
        });
    }

    @Test
    void aFolderWithoutCMakeCacheIsRefusedByBuildAndRun() throws Exception {
        withCopy(false, (copy, workspace) -> {
            CppTestRuntime runtime = new CppTestRuntime(workspace, PATH);
            String name = nameOf(workspace);
            String sentence = "is not a CMake build folder (no CMakeCache.txt), so ctest cannot run its tests.";
            String built = runtime.buildAndCheck(name, MONITOR).orElseThrow();
            assertTrue(built.contains(sentence), "build reason: " + built);
            String ran = runtime.run(whole(name), MONITOR).refusal().orElseThrow();
            assertTrue(ran.contains(sentence), "run reason: " + ran);
        });
    }

    @Test
    void aSourcePositionNamesNoCppTest() throws Exception {
        withCopy(true, (copy, workspace) -> assertEquals(Optional.empty(),
            new CppTestRuntime(workspace, PATH).testAt(copy.root().resolve("src/square.cpp"), 0, 0, true)));
    }
}
