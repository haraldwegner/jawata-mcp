package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.FoundStage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 28i R1.2-2, the record file's side: after a retire the saved file, loaded again, holds no such sprint, still holds the other, and holds the history entry. */
class ProjectRecordSprintRetireFileTest {

    @TempDir
    Path folder;

    @Test
    @DisplayName("a retired sprint is not in the record file read again, the other sprint is, and the sprint_retire history entry is")
    void theRetireIsSavedInTheFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Path plan = Files.writeString(folder.resolve("plan-14.md"), "# Sprint 14\nStatus: closed\n");
        for (String name : List.of("14", "15")) {
            ProjectRecord.Answer entered = record.found(name, new Documents("", "", "", plan.toString(), ""),
                List.of(new FoundStage("1.1", "", "First", "found", "", false, "", List.of())), List.of(), List.of(), List.of(), null, null, null);
            assertTrue(entered.applied(), entered.reason());
        }

        ProjectRecord.Answer answer = record.retireSprint("14", "Status: closed");
        ProjectRecord back = ProjectRecord.keptInFile(file, null);

        List<ProjectRecord.CommandEntry> history = back.history();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertTrue(back.sprint("14").isEmpty(), "the loaded record holds no sprint 14"),
            () -> assertTrue(back.sprint("15").isPresent(), "the loaded record still holds sprint 15"),
            () -> assertEquals(1, history.stream().filter(entry -> entry.name().equals("sprint_retire")).count(), "one sprint_retire entry is loaded"),
            () -> assertEquals("14", history.stream().filter(entry -> entry.name().equals("sprint_retire")).findFirst()
                .map(entry -> entry.arguments().path("sprint").asText()).orElse("(none)"), "the entry names the sprint"));
    }
}
