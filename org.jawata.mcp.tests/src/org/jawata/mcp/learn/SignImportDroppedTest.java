package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.3 S4 group C1b: the command {@code sign_import} is dropped. A found sprint is taken open by the Import order in one call
 * ({@link ProjectRecord#importedByOrder}), his {@code import_sprint} stays, and a record file written by an engine that still had
 * {@code sign_import} loads all the same.
 */
class SignImportDroppedTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private static void aFoundSprint(ProjectRecord record) {
        ProjectRecord.Answer found = record.found("s", ProjectRecord.Documents.none(), List.of(), List.of(), List.of(), List.of(), null, null, null);
        assertTrue(found.applied(), found.reason());
    }

    @SuppressWarnings("unchecked")
    private static List<String> published() {
        Map<String, Object> action = (Map<String, Object>) ((Map<String, Object>) new ProjectTool(() -> null, null, ProjectRecord.inMemory())
            .getInputSchema().get("properties")).get("action");
        return (List<String>) action.get("enum");
    }

    @Test
    @DisplayName("the project tool refuses the action sign_import as an unknown action, and the record is equal after the refusal")
    void theToolRefusesSignImportAsUnknown() {
        ProjectRecord record = ProjectRecord.inMemory();
        aFoundSprint(record);
        String before = ProjectSnapshot.of(record).toString();
        int historyBefore = record.history().size();

        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(JSON.createObjectNode().put("action", "sign_import").put("sprint", "s"));

        assertAll(
            () -> assertFalse(answer.isSuccess(), "CONTROL: the call did not succeed"),
            () -> assertTrue(String.valueOf(answer.getError()).contains("Unknown action 'sign_import'"), String.valueOf(answer.getError())),
            () -> assertEquals(before, ProjectSnapshot.of(record).toString(), "the record is as it was"),
            () -> assertEquals(historyBefore, record.history().size(), "no command was entered"),
            () -> assertEquals(Sprint.Standing.FOUND, record.sprint("s").orElseThrow().standing()));
    }

    @Test
    @DisplayName("ProjectRecord.HIS_COMMANDS does not list sign_import, and the published action list of the project tool does not name it; import_sprint stays in both")
    void noListNamesSignImport() {
        assertAll(
            () -> assertFalse(ProjectRecord.HIS_COMMANDS.contains("sign_import"), String.valueOf(ProjectRecord.HIS_COMMANDS)),
            () -> assertFalse(published().contains("sign_import"), String.valueOf(published())),
            () -> assertTrue(ProjectRecord.HIS_COMMANDS.contains("import_sprint")),
            () -> assertTrue(published().contains("import_sprint")));
    }

    @Test
    @DisplayName("a record file written by the old engine whose history holds a sign_import entry loads without refusal and keeps its other contents")
    void anOldFileWithASignImportEntryStillLoads() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        aFoundSprint(first);
        assertTrue(first.importSprint(Channel.HOST, "s").applied(), "CONTROL: import_sprint is applied and enters a history entry");
        ObjectNode asTheOldEngineWroteIt = (ObjectNode) JSON.readTree(file.toFile());
        boolean renamed = false;
        for (JsonNode entry : asTheOldEngineWroteIt.path("history")) {
            if (entry.path("name").asText().equals("import_sprint")) {
                ((ObjectNode) entry).put("name", "sign_import");
                renamed = true;
            }
        }
        assertTrue(renamed, "CONTROL: the file held the history entry");
        Files.writeString(file, JSON.writeValueAsString(asTheOldEngineWroteIt));

        ProjectRecord back = ProjectRecord.keptInFile(file, null);

        assertAll(
            () -> assertEquals(Sprint.Standing.IMPORTED, back.sprint("s").orElseThrow().standing(), "the sprint is kept as the file held it"),
            () -> assertTrue(back.history().stream().anyMatch(entry -> entry.name().equals("sign_import")), "the old entry is kept in the history"),
            () -> assertTrue(Files.isRegularFile(file), "the file was not set aside"));
    }
}
