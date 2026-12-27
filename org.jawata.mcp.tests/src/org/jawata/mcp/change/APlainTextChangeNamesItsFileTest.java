package org.jawata.mcp.change;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.jawata.spi.host.PlainTextChange;
import org.jawata.spi.lang.ChangePaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A change whose modified element is a plain path, which no language names as a workspace file, is listed by the gate's file list: the
 * C++ rename hands the gate such changes, and a file it does not list is never checked.
 */
class APlainTextChangeNamesItsFileTest {

    @TempDir
    Path scratch;

    /** A language that names no workspace file: every path is shown as it is, and no modified element is a file. */
    private static final ChangePaths NAMES_NO_FILE = new ChangePaths() {
        @Override
        public String display(Path absolute) {
            return absolute.toString();
        }

        @Override
        public Optional<IFile> fileOf(Object modifiedElement) {
            return Optional.empty();
        }
    };

    private static ChangeContext contextOver(ChangePaths paths) {
        return new ChangeContext(null, null, null, paths);
    }

    @Test
    void aPlainTextChangeOverAPathNamingNoFileListsItsOneFile() {
        Path file = scratch.resolve("one.txt");

        List<String> affected = ChangeEngine.affectedFilePaths(new PlainTextChange(file, "x"), contextOver(NAMES_NO_FILE));

        assertEquals(List.of(NAMES_NO_FILE.display(file)), affected);
    }

    @Test
    void aCompositeOfTwoPlainTextChangesListsBothFilesInOrder() throws CoreException {
        Path first = scratch.resolve("first.txt");
        Path second = scratch.resolve("second.txt");
        CompositeChange composite = new CompositeChange("two files",
            new Change[] {new PlainTextChange(first, "a"), new PlainTextChange(second, "b")});

        List<String> affected = ChangeEngine.affectedFilePaths(composite, contextOver(NAMES_NO_FILE));

        assertEquals(List.of(NAMES_NO_FILE.display(first), NAMES_NO_FILE.display(second)), affected);
    }

    @Test
    void aPathTheLanguageNamesAsAFileIsListedOnce() throws Exception {
        Path folder = Files.createDirectories(scratch.toRealPath().resolve("project"));
        IWorkspace workspace = ResourcesPlugin.getWorkspace();
        IProject project = workspace.getRoot().getProject("names-file-" + System.nanoTime());
        IProjectDescription description = workspace.newProjectDescription(project.getName());
        description.setLocationURI(folder.toUri());
        project.create(description, null);
        project.open(null);
        try {
            Path file = folder.resolve("named.txt");
            IFile named = project.getFile("named.txt");
            ChangePaths names = new ChangePaths() {
                @Override
                public String display(Path absolute) {
                    return absolute.toString();
                }

                @Override
                public Optional<IFile> fileOf(Object modifiedElement) {
                    return file.equals(modifiedElement) ? Optional.of(named) : Optional.empty();
                }
            };

            List<String> affected = ChangeEngine.affectedFilePaths(new PlainTextChange(file, "x"), contextOver(names));

            assertEquals(1, affected.size(), "listed: " + affected);
        } finally {
            project.delete(false, true, null);
        }
    }

    @Test
    void aChangeWhoseElementIsNotAPathAddsNothing() {
        Change change = new Change() {
            @Override
            public String getName() {
                return "a change over a text";
            }

            @Override
            public void initializeValidationData(IProgressMonitor monitor) {
            }

            @Override
            public RefactoringStatus isValid(IProgressMonitor monitor) {
                return new RefactoringStatus();
            }

            @Override
            public Change perform(IProgressMonitor monitor) {
                return null;
            }

            @Override
            public Object getModifiedElement() {
                return "not a path";
            }
        };

        assertEquals(List.of(), ChangeEngine.affectedFilePaths(change, contextOver(NAMES_NO_FILE)));
    }
}
