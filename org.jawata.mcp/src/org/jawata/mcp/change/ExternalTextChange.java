package org.jawata.mcp.change;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;

public final class ExternalTextChange extends Change {

    private final Path file;
    private final String expected;
    private final String replacement;
    private final String label;

    public ExternalTextChange(Path file, String expected, String replacement, String label) {
        this.file = file;
        this.expected = expected;
        this.replacement = replacement;
        this.label = label;
    }

    public Path file() {
        return file;
    }

    @Override
    public String getName() {
        return label;
    }

    @Override
    public void initializeValidationData(IProgressMonitor pm) {
    }

    @Override
    public RefactoringStatus isValid(IProgressMonitor pm) {
        try {
            if (!expected.equals(Files.readString(file, StandardCharsets.UTF_8))) {
                return RefactoringStatus.createFatalErrorStatus(file + " changed since the rename was prepared");
            }
        } catch (IOException e) {
            return RefactoringStatus.createFatalErrorStatus("Cannot read " + file + ": " + e.getMessage());
        }
        return new RefactoringStatus();
    }

    @Override
    public Change perform(IProgressMonitor pm) throws CoreException {
        try {
            Files.writeString(file, replacement, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new CoreException(new Status(IStatus.ERROR, "org.jawata.mcp", "Cannot write " + file + ": " + e.getMessage(), e));
        }
        return new ExternalTextChange(file, replacement, expected, "undo: " + label);
    }

    @Override
    public Object getModifiedElement() {
        return file;
    }
}
