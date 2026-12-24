package org.jawata.mcp.change;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Ledger row 28hb-325: when the undo of a change fails, the refusal must name every file the change left on disk, each by
 * its path. A change over two files, a verdict that reports an error in both after the apply, and an undo that answers a
 * validation error.
 */
class AFailedUndoNamesEveryFileItLeftTest {

    private static final String FIRST = "A.java";
    private static final String SECOND = "B.java";

    @Test
    @DisplayName("a refused undo names both files the change left on disk, each by its path")
    void aFailedUndoNamesBothFiles() {
        RecordingWrites writes = new RecordingWrites(true);
        ErrorAfterChange verdict = new ErrorAfterChange();

        GatedApply.Result result = GatedApply.perform(twoFileChange(),
            new ChangeContext(writes, null, verdict, new FixedPaths()), GatedApply.Mode.UNDO);

        assertTrue(result.refused(), "an introduced error refuses the change");
        assertFalse(result.undone(), "the undo was refused, so the change is not undone");
        String failure = String.valueOf(result.failure());
        assertTrue(failure.contains(FIRST) && failure.contains(SECOND),
            "the failure must name both files the change left on disk: " + failure);
    }

    @Test
    @DisplayName("with the same change and a working undo, the refusal says the change is undone and names no file as left")
    void aWorkingUndoNamesNoFileAsLeft() {
        RecordingWrites writes = new RecordingWrites(false);
        ErrorAfterChange verdict = new ErrorAfterChange();

        GatedApply.Result result = GatedApply.perform(twoFileChange(),
            new ChangeContext(writes, null, verdict, new FixedPaths()), GatedApply.Mode.UNDO);

        assertTrue(result.refused(), "an introduced error refuses the change");
        assertTrue(result.undone(), "the undo went through: " + result.failure());
        String failure = String.valueOf(result.failure());
        assertFalse(failure.contains("FILES LEFT ON DISK"), "no file is left on disk: " + failure);
        assertFalse(failure.contains("UNDO FAILED"), "the undo did not fail: " + failure);
    }

    private static Change twoFileChange() {
        return new CompositeChange("two files",
            new Change[] {new MarkerChange("the change to " + FIRST, FIRST), new MarkerChange("the change to " + SECOND, SECOND)});
    }

    /** Counts the writes; the second one is the undo, and it is refused when {@code refuseUndo} is set. */
    private static final class RecordingWrites implements WorkspaceWrites {
        private final boolean refuseUndo;
        private int performs;

        RecordingWrites(boolean refuseUndo) {
            this.refuseUndo = refuseUndo;
        }

        @Override
        public Applied perform(Change change, IProgressMonitor monitor) {
            performs++;
            if (refuseUndo && performs == 2) {
                return new Applied(null, RefactoringStatus.createFatalErrorStatus("the undo was refused"));
            }
            return new Applied(change.getName().equals("the undo") ? null : new MarkerChange("the undo", null),
                new RefactoringStatus());
        }
    }

    /** The two files have no errors on the first look and one each on every later look. */
    private static final class ErrorAfterChange implements BuildVerdict {
        private int looks;

        @Override
        public Map<String, Set<SourceProblem>> problemsIn(List<String> files) {
            SourceProblem broke = new SourceProblem("the change broke this", false);
            return looks++ == 0
                ? Map.of(FIRST, Set.of(), SECOND, Set.of())
                : Map.of(FIRST, Set.of(broke), SECOND, Set.of(broke));
        }

        @Override
        public void settle(List<String> files) {
        }

        @Override
        public Optional<String> describeCreated(String file) {
            return Optional.empty();
        }

        @Override
        public BuildScope owned() {
            return new BuildScope(List.of());
        }

        @Override
        public List<Diagnostic> errors(BuildScope scope, IProgressMonitor monitor) {
            return new ArrayList<>();
        }
    }

    /** Names each element by its file: the display of a path is its file name. */
    private static final class FixedPaths implements ChangePaths {
        @Override
        public String display(Path absolute) {
            return absolute.getFileName().toString();
        }

        @Override
        public Optional<IFile> fileOf(Object modifiedElement) {
            return modifiedElement instanceof String name
                ? Optional.of(ResourcesPlugin.getWorkspace().getRoot().getFile(new org.eclipse.core.runtime.Path("/e8/" + name)))
                : Optional.empty();
        }
    }

    /** A change that does nothing itself (the fake writes never run it) and names one file of its own. */
    private static final class MarkerChange extends Change {
        private final String name;
        private final Object element;

        MarkerChange(String name, Object element) {
            this.name = name;
            this.element = element;
        }

        @Override
        public String getName() {
            return name;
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
            return element;
        }
    }
}
