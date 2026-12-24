package org.jawata.cpp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.lang.TestReport;
import org.jawata.spi.lang.TestRow;
import org.jawata.spi.lang.TestRuntime;
import org.jawata.spi.lang.TestSelection;
import org.jawata.spi.lang.TestTarget;

/**
 * The C++ test runtime over CTest: the project's own CMake build builds the test programs, and ctest runs them and reports one row per
 * case. jawata runs no compiler itself. Every child process gets the PATH the supplier gives, and runs in the project's build folder.
 */
final class CppTestRuntime implements TestRuntime {

    private static final int BUILD_LIMIT_SECONDS = 600;
    private static final int TAIL_CHARS = 4000;

    /** One ctest result line: {@code 1/3 Test #1: name ........   Passed    0.01 sec}, or {@code ***Failed}, {@code ***Not Run}. */
    private static final Pattern CASE_LINE = Pattern.compile(
        "\\d+/\\d+ Test\\s+#\\d+: (\\S+) \\.+\\s*(\\*\\*\\*[A-Za-z ]+?|Passed|Skipped)\\s+([\\d.]+) sec");

    /** A case name as {@code ctest -N} lists it: {@code  Test #1: name}. */
    private static final Pattern LISTED = Pattern.compile("Test\\s+#\\d+: (\\S+)");

    private record Run(int exit, String output) {
    }

    private final CppWorkspace workspace;
    private final Supplier<String> pathValue;

    CppTestRuntime(CppWorkspace workspace, Supplier<String> pathValue) {
        this.workspace = workspace;
        this.pathValue = pathValue;
    }

    @Override
    public Optional<String> buildAndCheck(String projectName, IProgressMonitor monitor) {
        Optional<String> notReady = notReady(projectName);
        if (notReady.isPresent()) {
            return notReady;
        }
        Path folder = buildFolderOf(projectName).orElseThrow();
        try {
            Run built = exec(folder, BUILD_LIMIT_SECONDS, "cmake", "--build", folder.toString());
            return built.exit() == 0 ? Optional.empty()
                : Optional.of("cmake --build failed with exit " + built.exit() + ": " + tail(built.output()));
        } catch (IllegalStateException e) {
            return Optional.of("cmake --build could not run: " + e.getMessage());
        }
    }

    @Override
    public Optional<String> frameworkFor(String projectName, String requested) {
        Optional<Path> folder = buildFolderOf(projectName);
        if (folder.isEmpty()) {
            return Optional.empty();
        }
        boolean asksForCtest = "auto".equals(requested) || "ctest".equals(requested);
        return asksForCtest && Files.isRegularFile(folder.get().resolve("CTestTestfile.cmake")) ? Optional.of("ctest") : Optional.empty();
    }

    @Override
    public Path workingFolder(String projectName) {
        return buildFolderOf(projectName).orElseThrow(() -> new IllegalArgumentException("The project " + projectName + " is not loaded."));
    }

    @Override
    public Optional<TestTarget> testAt(Path file, int line, int column, boolean wantMethod) {
        // C++ tests are named by ctest, not found by a position in a source file: there is no test at a position.
        return Optional.empty();
    }

    @Override
    public TestReport run(TestSelection selection, IProgressMonitor monitor) {
        String name = selection.projectName();
        if (!selection.packages().isEmpty()) {
            return TestReport.refused("ctest names tests, not packages: name the cases with scope kind class or method.");
        }
        Optional<String> notReady = notReady(name);
        if (notReady.isPresent()) {
            return TestReport.refused(notReady.get());
        }
        Optional<String> built = buildAndCheck(name, monitor);
        if (built.isPresent()) {
            return TestReport.refused(built.get());
        }
        Path folder = buildFolderOf(name).orElseThrow();
        List<String> names = new ArrayList<>(selection.classes());
        names.addAll(selection.methods());
        int seconds = selection.timeoutSeconds();
        try {
            if (!names.isEmpty()) {
                Set<String> held = listedNames(exec(folder, seconds, "ctest", "--test-dir", folder.toString(), "-N").output());
                for (String wanted : names) {
                    if (!held.contains(wanted)) {
                        return TestReport.refused("ctest holds no test named " + wanted + ".");
                    }
                }
            }
            List<String> command = new ArrayList<>(List.of("ctest", "--test-dir", folder.toString(), "--output-on-failure"));
            if (!names.isEmpty()) {
                command.add("-R");
                command.add("^(" + String.join("|", names) + ")$");
            }
            Run ran = exec(folder, seconds, command.toArray(String[]::new));
            Map<String, Object> details = Map.of("framework", "ctest", "exitCode", ran.exit(), "buildFolder", folder.toString());
            return TestReport.of(rowsOf(ran.output()), tail(ran.output()), details);
        } catch (IllegalStateException e) {
            return TestReport.refused("ctest could not run: " + e.getMessage());
        }
    }

    /** The reason the project cannot run its tests, or empty when its build folder is a CMake one. */
    private Optional<String> notReady(String projectName) {
        Optional<Path> folder = buildFolderOf(projectName);
        if (folder.isEmpty()) {
            return Optional.of("The project " + projectName + " is not loaded.");
        }
        if (!Files.isRegularFile(folder.get().resolve("CMakeCache.txt"))) {
            return Optional.of(folder.get().toAbsolutePath()
                + " is not a CMake build folder (no CMakeCache.txt), so ctest cannot run its tests.");
        }
        return Optional.empty();
    }

    /** The folder that holds the project's compile database: its root, or its build folder when the root has none. */
    private Optional<Path> buildFolderOf(String projectName) {
        return workspace.project(projectName).map(info -> info.root())
            .map(root -> Files.isRegularFile(root.resolve("compile_commands.json")) ? root : root.resolve("build"));
    }

    private static Set<String> listedNames(String listing) {
        Set<String> held = new HashSet<>();
        Matcher m = LISTED.matcher(listing);
        while (m.find()) {
            held.add(m.group(1));
        }
        return held;
    }

    /** One row per case ctest reported: passed, failed (with the run's output tail), or skipped / not run. */
    private static List<TestRow> rowsOf(String output) {
        List<TestRow> rows = new ArrayList<>();
        Matcher m = CASE_LINE.matcher(output);
        while (m.find()) {
            String status = m.group(2);
            TestRow.Outcome outcome;
            if ("Passed".equals(status)) {
                outcome = TestRow.Outcome.PASSED;
            } else if (status.endsWith("Skipped") || status.endsWith("Not Run")) {
                outcome = TestRow.Outcome.SKIPPED;
            } else {
                outcome = TestRow.Outcome.FAILED;
            }
            long millis = Math.round(Double.parseDouble(m.group(3)) * 1000);
            String outputTail = outcome == TestRow.Outcome.FAILED ? tail(output) : "";
            rows.add(new TestRow(m.group(1), outcome, millis, outputTail));
        }
        return rows;
    }

    private static String tail(String text) {
        return text.length() <= TAIL_CHARS ? text : text.substring(text.length() - TAIL_CHARS);
    }

    /** Runs one command in the folder with the supplier's PATH, bounded in time; its output goes to a temporary file. */
    private Run exec(Path folder, int seconds, String... command) {
        Path output;
        try {
            output = Files.createTempFile("jawata-ctest-", ".log");
        } catch (IOException e) {
            throw new IllegalStateException("cannot make an output file: " + e.getMessage(), e);
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(command).directory(folder.toFile())
                .redirectErrorStream(true).redirectOutput(output.toFile());
            String path = pathValue.get();
            if (path != null) {
                pb.environment().put("PATH", path);
            }
            Process p = pb.start();
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IllegalStateException(command[0] + " did not finish within " + seconds + " seconds");
            }
            return new Run(p.exitValue(), Files.readString(output));
        } catch (IOException e) {
            throw new IllegalStateException("cannot run " + command[0] + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while " + command[0] + " ran", e);
        } finally {
            try {
                Files.deleteIfExists(output);
            } catch (IOException ignored) {
                // a leftover file under the temporary folder is harmless
            }
        }
    }
}
