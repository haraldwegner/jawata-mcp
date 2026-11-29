package org.jawata.mcp.refactoring;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.ChangeEngine;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.ChangePaths;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * 28h-bugfixes C1: the release gate's whole suite refused a correct {@code organize_imports} sweep once in three runs
 * ({@code OrganizeImportsSweepTest#aSweepNamesTheDeclinedNameWithItsFile}, 0 of 20 alone). While a change is applied, the engine
 * listens to the workspace's resource events to learn of files the change tree does not name. A build that only puts problem markers
 * on another file sends such an event too; that file was then listed as changed, and since the errors read before the change did not
 * include it, the gate took it for a file the change created and counted its old errors as new. Here the marker is put on during the
 * apply, every time, so the case does not depend on a background build's timing.
 */
class AMarkerOnAnotherFileIsNotAChangeTest {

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
        IFile[] found = org.eclipse.core.resources.ResourcesPlugin.getWorkspace().getRoot()
            .findFilesForLocationURI(sources.resolve(name).toUri());
        assertTrue(found.length > 0, "the sample's " + name + " is in the workspace");
        return found[0];
    }

    @Test
    @DisplayName("a file that only gained a problem marker while the change was applied is not listed as changed")
    void aMarkerOnAnotherFileIsNotAChange() {
        IFile touched = file("HelloWorld.java");
        IFile marked = file("Calculator.java");

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(new NamedChange(touched),
            new ChangeContext(writesThat(() -> marked.createMarker(IMarker.PROBLEM)), null, null, new NamePaths()),
            WorkspaceWrites.WriteMode.TRIAL);

        assertNull(outcome.validationError(), "the change applied: " + outcome.validationError());
        assertTrue(outcome.modifiedFilePaths().contains("HelloWorld.java"), "the file the change names is listed: " + outcome.modifiedFilePaths());
        assertFalse(outcome.modifiedFilePaths().contains("Calculator.java"),
            "a file that only gained a marker during the change is listed as changed, so the gate takes its old errors for new ones: "
                + outcome.modifiedFilePaths());
    }

    @Test
    @DisplayName("CONTROL: a file the change does not name but which was created while it applied is still listed")
    void aFileCreatedBesideTheChangeIsStillListed() {
        IFile touched = file("HelloWorld.java");
        IFile generated = touched.getParent().getFile(new org.eclipse.core.runtime.Path("Generated.java"));

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(new NamedChange(touched),
            new ChangeContext(writesThat(() -> generated.create(new ByteArrayInputStream(
                "package com.example;\nclass Generated {}\n".getBytes(StandardCharsets.UTF_8)), IResource.FORCE, null)),
                null, null, new NamePaths()),
            WorkspaceWrites.WriteMode.TRIAL);

        assertTrue(outcome.modifiedFilePaths().contains("Generated.java"),
            "a file created beside the change is how a generated file or a move is learned of, so it stays listed: "
                + outcome.modifiedFilePaths());
    }

    /** Something done to the workspace while the change is applied. */
    private interface WhileApplying {
        void run() throws CoreException;
    }

    /** Writes that do {@code during} in place of performing the change, as a build or a generator would beside it. */
    private static WorkspaceWrites writesThat(WhileApplying during) {
        return new WorkspaceWrites() {
            @Override
            public Applied perform(Change change, IProgressMonitor monitor) throws CoreException {
                during.run();
                return new Applied(null, new RefactoringStatus());
            }
        };
    }

    /** Names a file by its file name. */
    private static final class NamePaths implements ChangePaths {
        @Override
        public String display(Path absolute) {
            return absolute.getFileName().toString();
        }

        @Override
        public Optional<IFile> fileOf(Object modifiedElement) {
            return modifiedElement instanceof IFile file ? Optional.of(file) : Optional.empty();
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
