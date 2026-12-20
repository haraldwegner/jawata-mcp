package org.jawata.resident.workspace;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import org.jawata.core.LoadedProject;
import org.jawata.resident.fixtures.TestProjectHelper;
import org.jawata.resident.project.DeclaredSourceRoots;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Sprint 28i R1.1 S0, pin (c): a {@code .java} file written into a project's source folder while the
 * project is being added is in the model after the next sync. Expected green on today's code.
 *
 * <p>The write is made inside the add: the subclass lets the real import run, then writes the file
 * before the add returns (the deterministic form of "while the add runs": the import has read the folder
 * already, so the file is only seen by the sync that follows).
 */
class ASourceFileWrittenDuringAnAddIsInTheModelTest {

    private static final String ADDED = "ZzPinAddedDuringAdd";
    private static final String NEVER = "ZzPinNeverWritten";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /** A service whose project add writes one {@code .java} file into the project's source folder before it returns. */
    private static final class WritingAdd extends JdtServiceImpl {
        boolean wrote;

        @Override
        public LoadedProject addProject(Path path, DeclaredSourceRoots declared)
                throws org.eclipse.core.runtime.CoreException {
            LoadedProject loaded = super.addProject(path, declared);
            Path file = path.resolve("src/main/java/com/example/" + ADDED + ".java");
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, "package com.example;\npublic class " + ADDED + " {\n}\n");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            wrote = true;
            return loaded;
        }
    }

    @Test
    @DisplayName("a .java file written while a project is being added is in the model after the next sync; a type never written is not")
    void aFileWrittenDuringTheAddIsInTheModelAfterTheNextSync() throws Exception {
        Path copy = helper.copyFixture("simple-maven");
        WritingAdd service = new WritingAdd();
        helper.disposeAfter(service);
        OwnedReconciler sync = new OwnedReconciler(() -> service);
        sync.syncBeforeCall(Set.of(".java"));   // the baseline, before the add

        service.addProject(copy);
        assertTrue(service.wrote, "the add wrote " + ADDED + ".java into " + copy + " (the override ran)");
        sync.syncBeforeCall(Set.of(".java"));

        assertTrue(service.projectsHoldingType(ADDED).size() == 1,
            "after the sync that follows the add, the type " + ADDED + " written during the add is in the model; holders: "
                + service.projectsHoldingType(ADDED));
        assertTrue(service.projectsHoldingType(NEVER).isEmpty(),
            "CONTROL: the type " + NEVER + " was never written, so no project holds it: " + service.projectsHoldingType(NEVER));
    }
}
