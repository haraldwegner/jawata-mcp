package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 1.4a instruction 1: a new sprint's folder is made from the one template, an existing non-empty folder is refused and left as it is, and the
 * record holds the paths of the documents as the sprint's phase documents.
 */
class SprintFoldersTest {

    @TempDir
    Path plans;

    private List<String> everythingUnder(Path folder) throws IOException {
        try (Stream<Path> found = Files.walk(folder)) {
            return found.filter(path -> !path.equals(folder)).map(path -> {
                StringBuilder joined = new StringBuilder();
                folder.relativize(path).forEach(element -> {
                    if (joined.length() > 0) {
                        joined.append('/');
                    }
                    joined.append(element);
                });
                return joined.toString();
            }).sorted().toList();
        }
    }

    @Test
    @DisplayName("a new sprint makes exactly the template: three files that start with a heading naming the sprint, the evidence folder and no other file")
    void aNewSprintMakesExactlyTheTemplate() throws IOException {
        SprintFolders.Made made = SprintFolders.create(plans, "28j", null);

        assertEquals(List.of("28j", "28j/brainstorm.md", "28j/evidence", "28j/plan.md", "28j/spec.md"), everythingUnder(plans));
        assertTrue(Files.isDirectory(made.evidence()));
        assertEquals(plans.resolve("28j"), made.folder());
        for (Path document : List.of(made.brainstorm(), made.spec(), made.plan())) {
            String first = Files.readAllLines(document).get(0);
            assertTrue(first.startsWith("# ") && first.contains("28j"), first);
        }
        assertEquals(plans.resolve("28j").resolve("spec.md"), made.spec());
    }

    @Test
    @DisplayName("the start-up document a sprint was cut from is named in its brainstorm document and in no other")
    void theStartupDocumentIsNamedInTheBrainstorm() throws IOException {
        SprintFolders.Made made = SprintFolders.create(plans, "28j", "/plans/startup-28j.md");

        assertTrue(Files.readString(made.brainstorm()).contains("/plans/startup-28j.md"));
        assertFalse(Files.readString(made.spec()).contains("startup-28j"));
    }

    @Test
    @DisplayName("an existing sprint folder that is not empty is refused and nothing in it changes")
    void aNonEmptyFolderIsRefused() throws IOException {
        Path existing = Files.createDirectories(plans.resolve("28i"));
        Files.writeString(existing.resolve("spec.md"), "# the signed spec\n");
        List<String> before = everythingUnder(plans);

        assertThrows(DirectoryNotEmptyException.class, () -> SprintFolders.create(plans, "28i", null));

        assertEquals(before, everythingUnder(plans));
        assertEquals("# the signed spec\n", Files.readString(existing.resolve("spec.md")));
    }

    @Test
    @DisplayName("an existing sprint folder that is empty is filled with the template")
    void anEmptyFolderIsFilled() throws IOException {
        Files.createDirectories(plans.resolve("28j"));

        SprintFolders.create(plans, "28j", null);

        assertEquals(List.of("28j", "28j/brainstorm.md", "28j/evidence", "28j/plan.md", "28j/spec.md"), everythingUnder(plans));
    }

    @Test
    @DisplayName("a sprint name that is blank or would leave the plans folder is refused and nothing is made")
    void aNameThatLeavesThePlansFolderIsRefused() throws IOException {
        for (String name : List.of("", " ", "..", "../out", "a/b", "a\\b")) {
            assertThrows(IllegalArgumentException.class, () -> SprintFolders.create(plans, name, null), "name '" + name + "'");
        }

        assertEquals(List.of(), everythingUnder(plans));
    }

    @Test
    @DisplayName("a sprint added with a plans folder holds the brainstorm, spec and plan document paths in its phases, not started, and no other phase has one")
    void theSprintsDocumentStepsHoldTheThreeDocumentPaths() {
        ProjectRecord record = ProjectRecord.inMemory();

        ProjectRecord.Sprint sprint = record.addSprint("28j", plans, null);

        assertEquals(new ProjectRecord.DocumentStepEntry(plans.resolve("28j/brainstorm.md").toString(), ProjectRecord.DocumentStepState.NOT_STARTED),
            sprint.documentStep(ProjectRecord.DocumentStep.BRAINSTORM));
        assertEquals(new ProjectRecord.DocumentStepEntry(plans.resolve("28j/spec.md").toString(), ProjectRecord.DocumentStepState.NOT_STARTED),
            sprint.documentStep(ProjectRecord.DocumentStep.SPEC));
        assertEquals(new ProjectRecord.DocumentStepEntry(plans.resolve("28j/plan.md").toString(), ProjectRecord.DocumentStepState.NOT_STARTED),
            sprint.documentStep(ProjectRecord.DocumentStep.PLAN));
        assertEquals("", sprint.documentStep(ProjectRecord.DocumentStep.AUDIT).document());
        assertTrue(record.sprint("28j").isPresent());
    }

    @Test
    @DisplayName("a sprint added with no plans folder makes no folder and holds no document path")
    void withNoPlansFolderNothingIsMade() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();

        ProjectRecord.Sprint sprint = record.addSprint("28j", null, null);

        assertEquals("", sprint.documentStep(ProjectRecord.DocumentStep.BRAINSTORM).document());
        assertEquals(List.of(), everythingUnder(plans));
        assertTrue(record.sprint("28j").isPresent());
    }

    @Test
    @DisplayName("a sprint whose folder is refused is not entered in the record, and the folder keeps what it held")
    void aRefusedFolderEntersNoSprint() throws IOException {
        Files.createDirectories(plans.resolve("28i"));
        Files.writeString(plans.resolve("28i/spec.md"), "# the signed spec\n");
        ProjectRecord record = ProjectRecord.inMemory();

        java.io.UncheckedIOException refused = assertThrows(java.io.UncheckedIOException.class, () -> record.addSprint("28i", plans, null));

        assertTrue(refused.getCause() instanceof DirectoryNotEmptyException, String.valueOf(refused.getCause()));
        assertTrue(record.sprint("28i").isEmpty());
        assertEquals("# the signed spec\n", Files.readString(plans.resolve("28i/spec.md")));
    }
}
