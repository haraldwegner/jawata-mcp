package org.jawata.mcp.java.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.RunnerClasspath;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Sprint 28i, Stage 25, decision 22 (item 4a): the project model the debugger reads in production is the engine's own: the loaded project
 * that holds a folder or file, the classpath the test runner would run it on, and the classes of that project that declare
 * {@code main(String[])}.
 */
class EngineDapProjectModelTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /** A built copy of the fixture with a class {@code Launcher} that declares main and a class {@code Plain} that does not, beside {@code Clean}. */
    private JdtServiceImpl projectWithOneMainClass(IFile[] written) throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("compile-clean");
        written[0] = writeBeside(service, "Launcher", "    public static void main(String[] args) {\n    }\n");
        written[1] = writeBeside(service, "Plain", "    public static void main(int count) {\n    }\n    void run() {\n    }\n");
        assertEquals(null, RunnerClasspath.buildAndCheck(service.getJavaProject(), new NullProgressMonitor()), "the fixture builds");
        return service;
    }

    @Test
    @DisplayName("a path inside a loaded project answers the project's classpath with its output folder and the one class that declares main, with its source file")
    void aPathInsideALoadedProjectAnswersItsClasspathAndItsMainClass() throws Exception {
        IFile[] written = new IFile[2];
        JdtServiceImpl service = projectWithOneMainClass(written);
        Path source = written[0].getLocation().toFile().toPath();

        Optional<DapProjectModel.ProjectLaunch> launch = new EngineDapProjectModel(() -> service).holding(source.getParent());

        assertTrue(launch.isPresent(), "the project holds its own source folder");
        String outputFolder = Path.of(service.getJavaProject().getProject().getLocationURI())
            .resolve(service.getJavaProject().getOutputLocation().removeFirstSegments(1).toString()).toString();
        assertTrue(List.of(launch.get().classpath().split(File.pathSeparator)).contains(outputFolder),
            "the output folder " + outputFolder + " is on " + launch.get().classpath());
        assertEquals(List.of(new DapProjectModel.MainClass("com.example.Launcher", source)), launch.get().mainClasses());
    }

    @Test
    @DisplayName("a class without main(String[]) is not listed, whatever else it declares")
    void aClassWithoutMainIsNotListed() throws Exception {
        IFile[] written = new IFile[2];
        JdtServiceImpl service = projectWithOneMainClass(written);

        DapProjectModel.ProjectLaunch launch = new EngineDapProjectModel(() -> service).holding(written[1].getLocation().toFile().toPath())
            .orElseThrow(() -> new AssertionError("the project holds its own file"));

        assertTrue(launch.mainClasses().stream().noneMatch(main -> main.className().equals("com.example.Plain")), launch.mainClasses().toString());
        assertTrue(launch.mainClasses().stream().noneMatch(main -> main.className().equals("com.example.Clean")), launch.mainClasses().toString());
    }

    @Test
    @DisplayName("a folder no loaded project holds answers empty")
    void aFolderNoLoadedProjectHoldsAnswersEmpty() throws Exception {
        IFile[] written = new IFile[2];
        JdtServiceImpl service = projectWithOneMainClass(written);

        assertEquals(Optional.empty(), new EngineDapProjectModel(() -> service).holding(Path.of("/no/loaded/project/here")));
    }

    @Test
    @DisplayName("an engine that is not there answers empty")
    void aNullEngineAnswersEmpty() {
        assertEquals(Optional.empty(), new EngineDapProjectModel(() -> null).holding(Path.of("/anywhere")));
    }

    /** A class named {@code typeName} written in package com.example next to {@code Clean.java}, with the given body. */
    private static IFile writeBeside(JdtServiceImpl service, String typeName, String body) throws Exception {
        IProject project = service.getJavaProject().getProject();
        AtomicReference<IFile> anchor = new AtomicReference<>();
        project.accept(resource -> {
            if (resource instanceof IFile f && "Clean.java".equals(f.getName())) {
                anchor.compareAndSet(null, f);
            }
            return true;
        });
        assertNotNull(anchor.get(), "Clean.java must be present in the loaded project");
        IContainer folder = anchor.get().getParent();
        IFile file = folder.getFile(new org.eclipse.core.runtime.Path(typeName + ".java"));
        String source = "package com.example;\npublic class " + typeName + " {\n" + body + "}\n";
        file.create(new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)), true, new NullProgressMonitor());
        return file;
    }
}
