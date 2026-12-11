package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 1.5b-3 instruction 1: {@code run} is the tenth command of his; the {@code project} tool, which an agent calls, refuses it naming it as his
 * command, with the refusal code of the other nine, and applies nothing.
 */
class ProjectToolRunRefusalTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    @Test
    @DisplayName("a hire's run through the project tool is refused as his command, like mark, and the record's history stays as it was")
    void aHiresRunIsRefusedLikeTheOtherNine() throws IOException {
        ProjectRecord record = ProjectRecord.placed(scratch.resolve("engine"), Files.createDirectories(scratch.resolve("plans")).toString());
        int before = record.history().size();

        ToolResponse run = new ProjectTool(() -> null, null, record).execute(JSON.readTree("{\"action\":\"run\"}"));
        ToolResponse mark = new ProjectTool(() -> null, null, record).execute(JSON.readTree("{\"action\":\"mark\"}"));

        assertFalse(run.isSuccess(), "run must be refused");
        String why = run.getError().getMessage();
        assertTrue(why.contains("run") && why.contains("his command"), "run is refused naming it as his command: " + why);
        assertEquals(mark.getError().getCode(), run.getError().getCode(), "the refusal code of run is the one of the other nine");
        assertEquals(before, record.history().size(), "a refused run records nothing");
    }
}
