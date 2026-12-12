package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 Stage 2 P3 instruction 2: {@link SprintFolders#untouched} says whether a document file still holds exactly the template text
 * {@link SprintFolders#create} wrote for its kind; the text decides, not the place.
 */
class SprintFoldersUntouchedTest {

    @TempDir
    Path plans;

    private static List<Path> documents(SprintFolders.Made made) {
        return List.of(made.brainstorm(), made.spec(), made.plan());
    }

    @Test
    @DisplayName("the brainstorm, spec and plan documents just made, with and without a start-up document, are untouched")
    void theDocumentsJustMadeAreUntouched() throws IOException {
        for (Path document : documents(SprintFolders.create(plans, "28j", null))) {
            assertTrue(SprintFolders.untouched(document), document.toString());
        }
        for (Path document : documents(SprintFolders.create(plans, "28k", "/plans/startup-28k.md"))) {
            assertTrue(SprintFolders.untouched(document), document.toString());
        }
    }

    @Test
    @DisplayName("a document with one character appended, a line added, its last line removed or its heading changed is not untouched")
    void aChangedDocumentIsNotUntouched() throws IOException {
        for (Path document : documents(SprintFolders.create(plans, "28j", "/plans/startup-28j.md"))) {
            String text = Files.readString(document);
            Files.writeString(document, text + "x");
            assertFalse(SprintFolders.untouched(document), "one character appended to " + document);
            Files.writeString(document, text + "a trailing line\n");
            assertFalse(SprintFolders.untouched(document), "a trailing line added to " + document);
            String withoutLastLine = text.substring(0, text.stripTrailing().lastIndexOf('\n') + 1);
            Files.writeString(document, withoutLastLine);
            assertFalse(SprintFolders.untouched(document), "the last line removed from " + document);
            Files.writeString(document, text.replace("# Sprint", "## Sprint"));
            assertFalse(SprintFolders.untouched(document), "the heading changed in " + document);
        }
    }

    @Test
    @DisplayName("a file that does not exist is not untouched")
    void aMissingFileIsNotUntouched() throws IOException {
        SprintFolders.Made made = SprintFolders.create(plans, "28j", null);
        Files.delete(made.spec());
        assertFalse(SprintFolders.untouched(made.spec()));
        assertFalse(SprintFolders.untouched(plans.resolve("nowhere").resolve("spec.md")));
    }

    @Test
    @DisplayName("an empty file is not untouched")
    void anEmptyFileIsNotUntouched() throws IOException {
        for (Path document : documents(SprintFolders.create(plans, "28j", null))) {
            Files.writeString(document, "");
            assertFalse(SprintFolders.untouched(document), document.toString());
        }
    }

    @Test
    @DisplayName("a file in a folder SprintFolders did not make but holding the template text is untouched: the text decides, not the place")
    void theTextDecidesNotThePlace() throws IOException {
        Path elsewhere = Files.createDirectories(plans.resolve("somewhere").resolve("else"));
        Path spec = Files.writeString(elsewhere.resolve("spec.md"), "# Sprint 29a - spec\n");
        Path plan = Files.writeString(elsewhere.resolve("plan.md"), "# Sprint 29a - plan\n");
        Path brainstorm = Files.writeString(elsewhere.resolve("brainstorm.md"),
            "# Sprint 29a - brainstorm\n\nCut from the start-up document: /plans/startup-29a.md\n");
        assertTrue(SprintFolders.untouched(spec));
        assertTrue(SprintFolders.untouched(plan));
        assertTrue(SprintFolders.untouched(brainstorm));
    }

    @Test
    @DisplayName("a file that is none of the three documents is not untouched, whatever it holds")
    void aFileOfAnotherKindIsNotUntouched() throws IOException {
        Path notes = Files.writeString(plans.resolve("notes.md"), "# Sprint 29a - spec\n");
        assertFalse(SprintFolders.untouched(notes));
    }

    @Test
    @DisplayName("create and untouched agree: whatever create writes for any of its documents, untouched says true")
    void createAndUntouchedAgree() throws IOException {
        int checked = 0;
        for (String startup : new String[] {null, "", "/plans/a b/startup.md"}) {
            for (String sprint : new String[] {"28j", "a - b", "spec"}) {
                SprintFolders.Made made = SprintFolders.create(plans, sprint + checked, startup);
                for (Path document : documents(made)) {
                    assertTrue(SprintFolders.untouched(document), sprint + " " + startup + " " + document);
                    checked++;
                }
            }
        }
        assertEquals(27, checked);
    }
}
