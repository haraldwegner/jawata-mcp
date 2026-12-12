package org.jawata.mcp.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.IJavaProject;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Sprint 28i, Stage 25, decision 22 (item 4a): the project's own part of the runner's classpath is a call of its own, so the debugger
 * can run a program on the same entries the test runner would, without the dist's tool jars.
 */
class RunnerClasspathProjectTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @Test
    @DisplayName("the project's own classpath lists its output folder and none of the dist's tool jars")
    void theProjectClasspathHoldsTheOutputFolderAndNoToolJar() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("compile-clean");
        IJavaProject project = service.getJavaProject();
        assertEquals(null, RunnerClasspath.buildAndCheck(project, new NullProgressMonitor()), "the fixture builds, so its output folder exists");
        String outputFolder =Path.of(project.getProject().getLocationURI())
            .resolve(project.getOutputLocation().removeFirstSegments(1).toString()).toString();

        RunnerClasspath.Assembled own = RunnerClasspath.projectClasspath(project);

        assertFalse(own.isRefused(), "the loaded project resolves a classpath: " + own.refusalReason);
        assertTrue(own.classpath.stream().anyMatch(entry -> entry.toString().equals(outputFolder)),
            "the output folder " + outputFolder + " is in " + own.classpath);
        assertTrue(own.classpath.stream().noneMatch(entry -> entry.getFileName().toString().startsWith("org.jawata.testrunner-")),
            "the runner jar is not the project's: " + own.classpath);
        assertTrue(own.classpath.stream().noneMatch(entry -> entry.getFileName().toString().startsWith("junit-platform-console-standalone-")),
            "the console launcher is not the project's: " + own.classpath);
    }

    @Test
    @DisplayName("the runner's classpath is the tool jars first, then the resource roots, then exactly the project's own classpath")
    void assembleAnswersToolsThenResourceRootsThenTheProjectClasspath() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("compile-clean");
        IJavaProject project = service.getJavaProject();
        List<Path> resourceRoots = List.of(Path.of("/resources/one"), Path.of("/resources/two"));

        RunnerClasspath.Assembled whole = RunnerClasspath.assemble(project, false, resourceRoots);
        RunnerClasspath.Assembled own = RunnerClasspath.projectClasspath(project);

        assertFalse(whole.isRefused(), "the runner's classpath assembles: " + whole.refusalReason);
        assertFalse(own.isRefused(), "the project's classpath resolves: " + own.refusalReason);
        List<Path> expected = new ArrayList<>(RunnerClasspath.toolchainJars(false));
        expected.addAll(resourceRoots);
        expected.addAll(own.classpath);
        assertEquals(expected, whole.classpath);
    }
}
