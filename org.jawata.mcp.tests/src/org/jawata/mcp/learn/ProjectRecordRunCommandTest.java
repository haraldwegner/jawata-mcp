package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 1.5b-3 instruction 1: {@code run} ("Run the marked stages") is the tenth command of his on the project record. It takes no argument, is
 * refused from any channel but HOST with nothing recorded, and applied from HOST with one history entry that carries the time and the
 * SHA-256 of the saved project-control.json (without its history), as the nine commands of 1.4b do.
 */
class ProjectRecordRunCommandTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private Path file;
    private ProjectRecord record;

    @BeforeEach
    void aRecordWithASprint() {
        file = scratch.resolve("project-control.json");
        record = ProjectRecord.keptInFile(file, null);
        record.addSprint("28i");
    }

    @Test
    @DisplayName("run from HOST is accepted and answers ok like the other commands of his")
    void runFromHostIsAccepted() {
        ObjectNode answer = record.command(Channel.HOST, "run", null);

        assertTrue(answer.path("ok").asBoolean(), "run from HOST is accepted: " + answer);
        assertFalse(answer.has("refused"), "an accepted command carries no refusal: " + answer);
    }

    @Test
    @DisplayName("run from HOST adds one history entry with its name, the channel, the time and the SHA-256 of the saved file without its history")
    void runFromHostIsRecordedWithTimeAndHash() throws IOException {
        int before = record.history().size();

        record.command(Channel.HOST, "run", JSON.createObjectNode());

        List<CommandEntry> after = record.history();
        assertEquals(before + 1, after.size(), "an accepted run adds one history entry");
        CommandEntry entry = after.get(after.size() - 1);
        assertEquals("run", entry.name());
        assertEquals("HOST", entry.channel());
        assertNotNull(entry.at());
        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        ((ObjectNode) root).remove("history");
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(root)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        assertEquals(hash, entry.hash(), "the entry holds the SHA-256 of the saved file");
    }

    @Test
    @DisplayName("run from BRAIN is refused as his command with nothing recorded and the saved file unchanged")
    void runFromBrainIsRefusedAndNothingIsRecorded() throws IOException {
        byte[] before = Files.readAllBytes(file);
        List<CommandEntry> historyBefore = record.history();

        ObjectNode answer = record.command(Channel.BRAIN, "run", JSON.createObjectNode());

        assertFalse(answer.path("ok").asBoolean(), "run from BRAIN must be refused: " + answer);
        assertTrue(answer.path("refused").asText().contains("run is his command"), "the same refusal as the other nine: " + answer);
        assertEquals(historyBefore, record.history(), "a refused run adds no history entry");
        assertArrayEquals(before, Files.readAllBytes(file), "a refused run changes nothing in the saved file");
    }
}
