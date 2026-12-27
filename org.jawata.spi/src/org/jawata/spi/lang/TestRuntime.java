package org.jawata.spi.lang;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.eclipse.core.runtime.IProgressMonitor;

/** The test runner's question to a language: what does a forked test run of this project need (contract §4.5)? */
public interface TestRuntime {

    /** Builds the project and the projects it requires; the reason it cannot run tests, or empty when it can. */
    Optional<String> buildAndCheck(String projectName, IProgressMonitor monitor);

    /**
     * The project's source files that do not compile after the last {@link #buildAndCheck} (28h-bugfixes H27 (a)): a test run goes ahead beside
     * them, and only a test that reaches one is refused. Empty where the language cannot say which files they are, and then a project that does
     * not compile is refused as a whole, as before.
     */
    default List<Path> filesThatDoNotCompile(String projectName) {
        return List.of();
    }

    /**
     * The test framework the project's tests run under.
     *
     * @param projectName the project, by the name the language builds it under
     * @param requested   what the caller asked for: a framework's name, or {@code auto} to let the language read it from the project
     * @return the framework's name, or empty when {@code auto} found none
     */
    Optional<String> frameworkFor(String projectName, String requested);

    /**
     * @param projectName the project, by the name the language builds it under
     * @return the folder a forked run of its tests starts in, the one the project's own build starts them in
     */
    Path workingFolder(String projectName);

    /**
     * The test the person pointed at.
     *
     * @param file       a source file
     * @param line       the line, counted from zero
     * @param column     the column, counted from zero
     * @param wantMethod whether to find the test method at the position (and its class), or only the class
     * @return the class and, when asked for, the method; empty when there is none at that position
     */
    Optional<TestTarget> testAt(Path file, int line, int column, boolean wantMethod);

    /**
     * Runs the selected tests of a project and reports one row per test. A language whose runtime does not override this answers a report
     * that refuses and says so.
     *
     * @param selection the project and the tests to run
     * @param monitor   progress and cancellation
     * @return the rows, the output tail, the language's own answer fields, or the reason it would not run
     */
    default TestReport run(TestSelection selection, IProgressMonitor monitor) {
        return TestReport.refused("this language's test runtime does not run tests");
    }
}
