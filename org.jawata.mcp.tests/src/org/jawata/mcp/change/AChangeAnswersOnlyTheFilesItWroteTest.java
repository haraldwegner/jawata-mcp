package org.jawata.mcp.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.ChangePaths;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * 28hb-101 (M6a): a refactoring's answer listed compiled class files among {@code filesModified} when a build wrote during the
 * change (seen on {@code extract kind=class}, the first change after a project load). The list holds the files the change wrote,
 * not what a build wrote meanwhile. Here the build's write is done inside the apply, every time, so the case does not depend on a
 * background build's timing.
 */
class AChangeAnswersOnlyTheFilesItWroteTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private Path sources;

    @BeforeEach
    void loadTheSampleProject() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        sources = service.allProjects().iterator().next().projectRoot().resolve("src/main/java/com/example");
    }

    /** The workspace file at this place on disk: the copy is linked into the workspace, so a project-relative path does not find it. */
    private IFile file(String name) {
        IFile[] found = ResourcesPlugin.getWorkspace().getRoot().findFilesForLocationURI(sources.resolve(name).toUri());
        assertTrue(found.length > 0, "the sample's " + name + " is in the workspace");
        return found[0];
    }

    /** The project's build output folder, made to exist with the folders above it. */
    private IFolder outputFolder(IFile inProject) throws CoreException {
        IFolder output = ResourcesPlugin.getWorkspace().getRoot()
            .getFolder(JavaCore.create(inProject.getProject()).getOutputLocation());
        makeExist(output);
        return output;
    }

    private static void makeExist(IContainer container) throws CoreException {
        if (container.exists() || !(container instanceof IFolder folder)) {
            return;
        }
        makeExist(folder.getParent());
        folder.create(IResource.FORCE, true, null);
    }

    private static void write(IFile target, String text) throws CoreException {
        target.create(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), IResource.FORCE, null);
    }

    @Test
    @DisplayName("a class file a build wrote into the output folder while the change applied is not listed")
    void aClassFileOfABuildIsNotListed() {
        IFile touched = file("HelloWorld.java");

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(new NamedChange(touched),
            contextOf(writesThat(() -> write(outputFolder(touched).getFile("HelloWorld.class"), "bytes"))),
            WorkspaceWrites.WriteMode.TRIAL);

        assertNull(outcome.validationError(), "the change applied: " + outcome.validationError());
        assertTrue(outcome.modifiedFilePaths().contains("HelloWorld.java"), "the file the change names is listed: " + outcome.modifiedFilePaths());
        assertTrue(outcome.modifiedFilePaths().stream().noneMatch(path -> path.endsWith(".class")),
            "a compiled class file written by a build during the change is listed as a file the change wrote: " + outcome.modifiedFilePaths());
    }

    @Test
    @DisplayName("a resource a build copied into the output folder while the change applied is not listed")
    void aResourceOfABuildIsNotListed() {
        IFile touched = file("HelloWorld.java");

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(new NamedChange(touched),
            contextOf(writesThat(() -> write(outputFolder(touched).getFile("copied.properties"), "a=b"))),
            WorkspaceWrites.WriteMode.TRIAL);

        assertFalse(outcome.modifiedFilePaths().contains("copied.properties"),
            "a file a build copied into the output folder is listed as a file the change wrote: " + outcome.modifiedFilePaths());
    }

    @Test
    @DisplayName("CONTROL: a plain change answers the file it names and nothing else")
    void aPlainChangeAnswersItsOwnFile() {
        IFile touched = file("HelloWorld.java");

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(new NamedChange(touched),
            contextOf(writesThat(() -> { })), WorkspaceWrites.WriteMode.TRIAL);

        assertEquals(List.of("HelloWorld.java"), outcome.modifiedFilePaths());
    }

    @Test
    @DisplayName("CONTROL: a change that creates a new source file lists it")
    void aCreatedSourceFileIsListed() {
        IFile touched = file("HelloWorld.java");
        IFile generated = touched.getParent().getFile(new org.eclipse.core.runtime.Path("Generated.java"));

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(new NamedChange(touched),
            contextOf(writesThat(() -> write(generated, "package com.example;\nclass Generated {}\n"))),
            WorkspaceWrites.WriteMode.TRIAL);

        assertTrue(outcome.modifiedFilePaths().contains("Generated.java"),
            "a source file the change created is listed: " + outcome.modifiedFilePaths());
        assertTrue(outcome.modifiedFilePaths().contains("HelloWorld.java"),
            "the file the change names is listed: " + outcome.modifiedFilePaths());
    }

    private static ChangeContext contextOf(WorkspaceWrites writes) {
        return new ChangeContext(writes, null, null, new NamePaths());
    }

    /** Something done to the workspace while the change is applied. */
    private interface WhileApplying {
        void run() throws CoreException;
    }

    /** Writes that do {@code during} in place of performing the change, as a build would beside it. */
    private static WorkspaceWrites writesThat(WhileApplying during) {
        return new WorkspaceWrites() {
            @Override
            public Applied perform(Change change, IProgressMonitor monitor) throws CoreException {
                during.run();
                return new Applied(null, new RefactoringStatus());
            }
        };
    }

    /**
     * Names a file by its file name, and takes what a build writes from Java's own rule: the output folders are the Java language's to know
     * (the change package stays language-neutral, PurityScanTest), so the rule this test pins lives in {@link org.jawata.mcp.java.JavaChangePaths}.
     */
    private static final class NamePaths implements ChangePaths {
        private final ChangePaths java = new org.jawata.mcp.java.JavaChangePaths(null);

        @Override
        public String display(Path absolute) {
            return absolute.getFileName().toString();
        }

        @Override
        public Optional<IFile> fileOf(Object modifiedElement) {
            return modifiedElement instanceof IFile file ? Optional.of(file) : Optional.empty();
        }

        @Override
        public boolean writtenByABuild(IFile file) {
            return java.writtenByABuild(file);
        }
    }

    /** A change that names one file as its element and does nothing itself; the writes above run in its place. */
    private static final class NamedChange extends Change {
        private final IFile file;

        NamedChange(IFile file) {
            this.file = file;
        }

        @Override
        public String getName() {
            return "a change to " + file.getName();
        }

        @Override
        public void initializeValidationData(IProgressMonitor pm) {
        }

        @Override
        public RefactoringStatus isValid(IProgressMonitor pm) {
            return new RefactoringStatus();
        }

        @Override
        public Change perform(IProgressMonitor pm) {
            return null;
        }

        @Override
        public Object getModifiedElement() {
            return file;
        }
    }
}
