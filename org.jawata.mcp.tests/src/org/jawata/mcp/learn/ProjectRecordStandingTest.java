package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Sprint.Standing;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 28i R1.1 stage 2, P2: a sprint has a standing, its documents and the start-up document it was cut from, and the record makes it in one place. */
class ProjectRecordStandingTest {

    @TempDir
    Path scratch;

    @Test
    @DisplayName("1: a sprint made by addSprint(name) stands OPEN, holds no documents and was cut from nothing")
    void aSprintMadeByNameStandsOpenWithNoDocuments() {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);

        Sprint sprint = record.addSprint("28k");

        assertEquals(Standing.OPEN, sprint.standing());
        assertEquals(Documents.none(), sprint.documents());
        assertEquals("", sprint.cutFrom());
    }

    @Test
    @DisplayName("2: a sprint made with a folder holds its three made documents and the start-up document it was cut from, and a null start-up document is cut from nothing")
    void aSprintMadeWithAFolderHoldsItsDocumentsAndWhatItWasCutFrom() throws java.io.IOException {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        Path plans = Files.createDirectory(scratch.resolve("plans"));

        Sprint cut = record.addSprint("28k", plans, "/plans/startup-28k.md");
        Sprint plain = record.addSprint("28m", plans, null);

        assertEquals(Standing.OPEN, cut.standing());
        assertEquals(new Documents("", plans.resolve("28k").resolve("brainstorm.md").toString(), plans.resolve("28k").resolve("spec.md").toString(),
            plans.resolve("28k").resolve("plan.md").toString(), ""), cut.documents());
        assertEquals("/plans/startup-28k.md", cut.cutFrom());
        assertEquals(plans.resolve("28m").resolve("spec.md").toString(), plain.documents().spec());
        assertEquals("", plain.cutFrom());
    }

    @Test
    @DisplayName("3: a second addSprint of a held name answers the same sprint and changes nothing; a second addSprint with a folder still signals a change")
    void aSecondEntryOfAHeldNameChangesNothingUnlessDocumentsAreGiven() throws java.io.IOException {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        AtomicInteger heard = new AtomicInteger();
        record.onChanged(heard::incrementAndGet);
        Sprint first = record.addSprint("28k");
        heard.set(0);

        Sprint again = record.addSprint("28k");

        assertSame(first, again);
        assertEquals(Standing.OPEN, again.standing(), "the held sprint keeps its standing");
        assertEquals(0, heard.get(), "the held name is entered again: nothing changed, so nothing is heard");

        Path plans = Files.createDirectory(scratch.resolve("plans"));
        Sprint withFolder = record.addSprint("28k", plans, "/plans/startup-28k.md");

        assertSame(first, withFolder);
        assertEquals(1, heard.get(), "documents were given to the held sprint: that is a change, as before");
    }

    @Test
    @DisplayName("4: a record holding one sprint of each standing, saved and restored, keeps each sprint's standing, documents and start-up document")
    void eachStandingWithItsDocumentsSurvivesASaveAndARestore() {
        Path file = scratch.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        for (Standing standing : Standing.values()) {
            first.addSprint("s-" + standing).restoreStanding(standing,
                new Documents("raw-" + standing + ".md", "b-" + standing + ".md", "s-" + standing + ".md", "p-" + standing + ".md", "d-" + standing + ".md"),
                "startup-" + standing + ".md");
        }
        first.addSprint("last");

        ProjectRecord second = ProjectRecord.keptInFile(file, null);

        for (Standing standing : Standing.values()) {
            Sprint restored = second.sprint("s-" + standing).orElseThrow();
            assertEquals(standing, restored.standing(), "standing of " + standing);
            assertEquals(new Documents("raw-" + standing + ".md", "b-" + standing + ".md", "s-" + standing + ".md", "p-" + standing + ".md", "d-" + standing + ".md"),
                restored.documents(), "documents of " + standing);
            assertEquals("startup-" + standing + ".md", restored.cutFrom(), "cutFrom of " + standing);
        }
    }

    @Test
    @DisplayName("5: a file written before the standing existed restores its sprint OPEN, with no documents and cut from nothing")
    void aFileWrittenBeforeTheStandingExistedRestoresOpenWithNoDocuments() throws java.io.IOException {
        Path file = scratch.resolve("project-control.json");
        Files.writeString(file, """
            {
              "plans" : [ ],
              "sprints" : [ {
                "name" : "old",
                "phases" : {
                  "SPEC" : { "document" : "/plans/old/spec.md", "state" : "DONE" }
                },
                "stages" : [ ],
                "releaseStages" : [ ],
                "removed" : [ ]
              } ]
            }
            """);

        Sprint restored = ProjectRecord.keptInFile(file, null).sprint("old").orElseThrow();

        assertEquals(Standing.OPEN, restored.standing());
        assertEquals(Documents.none(), restored.documents());
        assertEquals("", restored.cutFrom());
        assertEquals("/plans/old/spec.md", restored.documentStep(ProjectRecord.DocumentStep.SPEC).document(), "CONTROL: the old file was read");
    }

    @Test
    @DisplayName("6: a sprint made with its folder keeps its three document paths and its start-up document after a save and a restore")
    void aFolderMadeSprintKeepsItsDocumentsAfterARestore() throws java.io.IOException {
        Path file = scratch.resolve("project-control.json");
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Documents made = first.addSprint("28k", plans, "/plans/startup-28k.md").documents();

        Sprint restored = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow();

        assertEquals(plans.resolve("28k").resolve("spec.md").toString(), made.spec(), "CONTROL: the sprint holds its made documents");
        assertEquals(made, restored.documents());
        assertEquals("/plans/startup-28k.md", restored.cutFrom());
    }

    @Test
    @DisplayName("7: the saved file's text holds the keys standing, documents and cutFrom for a sprint")
    void theSavedFileHoldsTheThreeKeys() throws java.io.IOException {
        Path file = scratch.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        record.addSprint("28k");

        String text = Files.readString(file);

        assertEquals(true, text.contains("\"standing\" : \"OPEN\""), text);
        assertEquals(true, text.contains("\"documents\" : {"), text);
        assertEquals(true, text.contains("\"cutFrom\" : \"\""), text);
    }
}
