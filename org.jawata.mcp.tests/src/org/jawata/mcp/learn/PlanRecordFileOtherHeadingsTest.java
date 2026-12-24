package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * R1.2-1 (b): the count of the headings of an old plan that fit nowhere is stored in the sprint of the record's file only when it is not 0,
 * and read back; a file without the key reads 0.
 */
class PlanRecordFileOtherHeadingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private static JsonNode sprintNamed(JsonNode root, String name) {
        for (JsonNode sprint : root.path("sprints")) {
            if (name.equals(sprint.path("name").asText())) {
                return sprint;
            }
        }
        throw new AssertionError("no sprint " + name + " in " + root);
    }

    @Test
    @DisplayName("otherHeadings 7 of a found sprint survives a save and a load, and a sprint with 0 stores no such key")
    void otherHeadingsSurviveTheFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        assertTrue(record.found("28s", ProjectRecord.Documents.none(), List.of(), List.of(), List.of(), List.of(), null, null, null, 7, null).applied(),
            "the sprint with seven other headings is found");
        assertTrue(record.found("28n", ProjectRecord.Documents.none(), List.of(), List.of(), List.of(), List.of(), null, null, null).applied(),
            "the sprint with none is found");

        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        ProjectRecord back = ProjectRecord.keptInFile(file, null);

        assertAll(
            () -> assertEquals(7, sprintNamed(root, "28s").path("otherHeadings").asInt(-1), "the count is stored"),
            () -> assertFalse(sprintNamed(root, "28n").has("otherHeadings"), "a sprint with 0 stores no such key"),
            () -> assertEquals(7, back.sprint("28s").orElseThrow().otherHeadings(), "the count is read back"),
            () -> assertEquals(0, back.sprint("28n").orElseThrow().otherHeadings(), "an absent key reads 0"));
    }
}
