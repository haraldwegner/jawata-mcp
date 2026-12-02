package org.jawata.mcp.change;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.eclipse.ltk.core.refactoring.TextFileChange;
import org.eclipse.text.edits.InsertEdit;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaChange;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class AFailedWriteIsUndoneTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private static final class FailingWrite extends Change {

        @Override
        public String getName() {
            return "failing write";
        }

        @Override
        public void initializeValidationData(IProgressMonitor pm) {
        }

        @Override
        public RefactoringStatus isValid(IProgressMonitor pm) {
            return new RefactoringStatus();
        }

        @Override
        public Change perform(IProgressMonitor pm) throws CoreException {
            throw new CoreException(new Status(IStatus.ERROR, "org.jawata.mcp.tests", "Cannot write mapper.xml: disk full"));
        }

        @Override
        public Object getModifiedElement() {
            return null;
        }
    }

    @Test
    @DisplayName("when a later part of a combined change fails to write, the parts already written are undone and the failure is reported")
    void thePartsAlreadyWrittenAreUndone() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        IFile calculator = (IFile) service.getJavaProject().findType("com.example.Calculator").getResource();
        Path onDisk = calculator.getLocation().toFile().toPath();
        byte[] before = Files.readAllBytes(onDisk);

        TextFileChange edit = new TextFileChange("top", calculator);
        edit.setEdit(new InsertEdit(0, "\n"));
        CompositeChange combined = new CompositeChange("combined");
        combined.add(edit);
        combined.add(new FailingWrite());

        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(combined, JavaChange.contextFor(service));

        assertNotNull(outcome.validationError());
        assertTrue(outcome.validationError().contains("disk full"), outcome.validationError());
        assertArrayEquals(before, Files.readAllBytes(onDisk), outcome.validationError());
    }
}
