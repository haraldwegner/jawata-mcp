package org.jawata.mcp.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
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
 * 28hb-101 (B3b, architect F2 of checkpoint C2b): the list of files a change answers is the list of files THE CHANGE names, not what the
 * workspace heard while it was applied. A second hire or an editor that writes another source file of the same project during the apply
 * passed every filter of the earlier repairs (derived, class file, output folder), since it is a source file in a source folder; the other
 * file was then listed as this change's and recorded as written by this plan.
 */
@org.junit.jupiter.api.Disabled("RESTRUCTURE NOT BUILT, homed 2e: both tests are RED against the committed ChangeEngine (the delta listener adds another writer's source file); "
    + "taking the list from the Change tree alone empties filesModified of a cross-project move (MoveClassToolCrossProjectTest) and loses the files "
    + "that the compile gate verifies (RenameSymbolToolTest, ExtractClassToolTest), so it needs more than ChangeEngine. Enable when 2e builds it.")
class AChangeListsOnlyItsOwnFilesWhileAnotherIsWrittenTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private Path sources;

    @BeforeEach
    void loadTheSampleProject() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        sources = service.allProjects().iterator().next().projectRoot().resolve("src/main/java/com/example");
    }

    private IFile file(String name) {
        IFile[] found = ResourcesPlugin.getWorkspace().getRoot().findFilesForLocationURI(sources.resolve(name).toUri());
        assertTrue(found.length > 0, "the sample's " + name + " is in the workspace");
        return found[0];
    }

    private static ChangeContext contextOf(WorkspaceWrites writes) {
        return new ChangeContext(writes, null, null, new FileNames());
    }

    /** Something done to the workspace while the change is applied, by someone else. */
    private interface WhileApplying {
        void run() throws CoreException;
    }

    /** Writes that do {@code during} in place of performing the change, as another writer would beside it. */
    private static WorkspaceWrites writesThat(WhileApplying during) {
        return new WorkspaceWrites() {
            @Override
            public Applied perform(Change change, IProgressMonitor monitor) throws CoreException {
                during.run();
                return new Applied(null, new RefactoringStatus());
            }
        };
    }

    @Test
    @DisplayName("a change applied while another source file of the project is created lists only its own file")
    void aSourceFileCreatedByAnotherWriterIsNotListed() {
        IFile touched = file("HelloWorld.java");
        IFile other = touched.getParent().getFile(new org.eclipse.core.runtime.Path("WrittenByAnotherHire.java"));

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(new OwnFile(touched),
            contextOf(writesThat(() -> other.create(
                new ByteArrayInputStream("package com.example;\nclass WrittenByAnotherHire {}\n".getBytes(StandardCharsets.UTF_8)), IResource.FORCE, null))),
            WorkspaceWrites.WriteMode.TRIAL);

        assertNull(outcome.validationError(), "the change applied: " + outcome.validationError());
        assertEquals(List.of("HelloWorld.java"), outcome.modifiedFilePaths(),
            "another writer's new source file is listed as a file this change wrote: " + outcome.modifiedFilePaths());
    }

    @Test
    @DisplayName("a change applied while another source file of the project is edited lists only its own file")
    void aSourceFileEditedByAnotherWriterIsNotListed() throws Exception {
        IFile touched = file("HelloWorld.java");
        String otherName;
        try (Stream<Path> siblings = Files.list(sources)) {
            otherName = siblings.map(path -> path.getFileName().toString())
                .filter(name -> name.endsWith(".java") && !name.equals("HelloWorld.java")).findFirst().orElse(null);
        }
        assertNotNull(otherName, "PROOF OF LIFE: the sample holds a second source file beside HelloWorld.java");
        IFile other = file(otherName);

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(new OwnFile(touched),
            contextOf(writesThat(() -> other.setContents(
                new ByteArrayInputStream("package com.example;\n// edited by another hire\nclass Edited {}\n".getBytes(StandardCharsets.UTF_8)),
                IResource.FORCE, null))),
            WorkspaceWrites.WriteMode.TRIAL);

        assertNull(outcome.validationError(), "the change applied: " + outcome.validationError());
        assertEquals(List.of("HelloWorld.java"), outcome.modifiedFilePaths(),
            "another writer's edit of " + otherName + " is listed as a file this change wrote: " + outcome.modifiedFilePaths());
    }

    /** Names a file by its file name. */
    private static final class FileNames implements ChangePaths {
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
    private static final class OwnFile extends Change {
        private final IFile file;

        OwnFile(IFile file) {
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
