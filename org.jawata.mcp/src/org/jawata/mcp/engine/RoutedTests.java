package org.jawata.mcp.engine;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.TestReport;
import org.jawata.spi.lang.TestRuntime;
import org.jawata.spi.lang.TestSelection;
import org.jawata.spi.lang.TestTarget;

/**
 * The test runtime the test port answers when two or more bound languages answer it: each call goes to the part whose workspace
 * holds the project it names, or the project root the file it names lies under.
 */
final class RoutedTests implements TestRuntime {

    /** One language's workspace and its own test runtime. */
    record Part(LoadedWorkspace workspace, TestRuntime runtime) {
    }

    private final List<Part> parts;

    RoutedTests(List<Part> parts) {
        this.parts = List.copyOf(parts);
    }

    @Override
    public Optional<String> buildAndCheck(String projectName, IProgressMonitor monitor) {
        Optional<Part> part = byProject(projectName);
        if (part.isEmpty()) {
            return Optional.of("The project " + projectName + " is not loaded.");
        }
        return part.get().runtime().buildAndCheck(projectName, monitor);
    }

    @Override
    public List<Path> filesThatDoNotCompile(String projectName) {
        return byProject(projectName).map(part -> part.runtime().filesThatDoNotCompile(projectName)).orElse(List.of());
    }

    @Override
    public Optional<String> frameworkFor(String projectName, String requested) {
        return byProject(projectName).flatMap(part -> part.runtime().frameworkFor(projectName, requested));
    }

    @Override
    public Path workingFolder(String projectName) {
        Optional<Part> part = byProject(projectName);
        if (part.isEmpty()) {
            throw new IllegalArgumentException("The project " + projectName + " is not loaded.");
        }
        return part.get().runtime().workingFolder(projectName);
    }

    @Override
    public Optional<TestTarget> testAt(Path file, int line, int column, boolean wantMethod) {
        Optional<Part> part = byFile(file);
        return part.isEmpty() ? Optional.empty() : part.get().runtime().testAt(file, line, column, wantMethod);
    }

    @Override
    public TestReport run(TestSelection selection, IProgressMonitor monitor) {
        Optional<Part> part = byProject(selection.projectName());
        if (part.isEmpty()) {
            return TestReport.refused("The project " + selection.projectName() + " is not loaded.");
        }
        return part.get().runtime().run(selection, monitor);
    }

    /** The part whose workspace holds a project of the given name, the first in part order. */
    private Optional<Part> byProject(String name) {
        return parts.stream().filter(part -> holdsProject(part.workspace(), name)).findFirst();
    }

    /** The part whose project root holds the file, the first in part order. */
    private Optional<Part> byFile(Path file) {
        Path absolute = file.toAbsolutePath().normalize();
        return parts.stream().filter(part -> holdsFile(part.workspace(), absolute)).findFirst();
    }

    static boolean holdsProject(LoadedWorkspace workspace, String name) {
        return workspace != null && workspace.projects().stream().anyMatch(project -> name.equals(project.buildName()));
    }

    static boolean holdsFile(LoadedWorkspace workspace, Path absoluteFile) {
        return workspace != null && workspace.projects().stream()
            .anyMatch(project -> absoluteFile.startsWith(project.root().toAbsolutePath().normalize()));
    }
}
