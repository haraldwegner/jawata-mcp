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

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.2-2, the record's side: a sprint that was only entered by {@code found} is taken out of the record by {@code retireSprint}, one history
 * entry holds what was removed, and nothing else changes.
 */
class ProjectRecordSprintRetireTest {

    @TempDir
    Path folder;

    private static ProjectRecord.Answer found(ProjectRecord record, String name, Path plan) {
        return record.found(name, new Documents("", "", "", plan.toString(), ""),
            List.of(new FoundStage("1.1", "", "First", "found", "", false, "", List.of())), List.of(), List.of(), List.of(), null, null, null);
    }

    @Test
    @DisplayName("retiring a sprint entered by found removes it, leaves another sprint alone, and the history gains one sprint_retire entry that holds the sprint's text")
    void aFoundSprintIsRetiredAndOneEntryHoldsItsText() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Path plan = Files.writeString(folder.resolve("sprint-14-plan.md"), "# Sprint 14\n> **Status: closed 2026-06-04** with manager v0.14.0 shipped.\n");
        found(record, "14", plan);
        found(record, "15", Files.writeString(folder.resolve("sprint-15-plan.md"), "# Sprint 15\n"));
        int before = record.history().size();

        ProjectRecord.Answer answer = record.retireSprint("14", "> **Status: closed   2026-06-04** with manager v0.14.0 shipped.");

        List<ProjectRecord.CommandEntry> history = record.history();
        ProjectRecord.CommandEntry entry = history.isEmpty()
            ? new ProjectRecord.CommandEntry("(no entry)", PlanLedger.JSON.createObjectNode(), "", java.time.Instant.EPOCH, "")
            : history.get(history.size() - 1);
        JsonNode arguments = entry.arguments();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertTrue(record.sprint("14").isEmpty(), "sprint 14 is out of the record"),
            () -> assertTrue(record.sprint("15").isPresent(), "sprint 15 is untouched"),
            () -> assertEquals(1, record.sprint("15").orElseThrow().stages().size(), "sprint 15 keeps its stage"),
            () -> assertEquals(before + 1, history.size(), "exactly one history entry more"),
            () -> assertEquals("sprint_retire", entry.name()),
            () -> assertEquals("BRAIN", entry.channel()),
            () -> assertEquals("14", arguments.path("sprint").asText()),
            () -> assertEquals("> **Status: closed   2026-06-04** with manager v0.14.0 shipped.", arguments.path("evidence").asText()),
            () -> assertTrue(arguments.path("verified").asBoolean(), "the evidence is in the sprint's plan, whitespace folded"),
            () -> assertTrue(arguments.path("removed").toString().contains("\"name\":\"14\""), "the removed text names the sprint: " + arguments.path("removed")),
            () -> assertTrue(arguments.path("removed").toString().contains("sprint-14-plan.md"), "the removed text holds the sprint's documents"));
    }
}
