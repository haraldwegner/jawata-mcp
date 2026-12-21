package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Before each write, each report and each command the record compares its file with what the engine wrote last: a readable change made
 * outside the engine is taken up and the history says so; a file that cannot be read is left as it is, every command is refused with the
 * reason, and the report says {@code unreadable}.
 */
class ProjectRecordOutsideChangeTest {

    private static final String OUTSIDE = "changed outside the engine";

    private static final String A_GIT_CONFLICT = "<<<<<<< HEAD\n{\"sprints\":[]}\n=======\n{\"sprints\":[{\"name\":\"28z\"}]}\n>>>>>>> other\n";

    private static final String BROKEN_CONTENT = "this is not json {{{ at all";

    @TempDir
    Path folder;

    private ProjectRecord started(Path file) {
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        record.addSprint("28a").addStage("1.1", "", "First", "from the plan", "", false, "");
        return record;
    }

    private static ObjectNode mark() {
        return PlanLedger.JSON.createObjectNode().put("sprint", "28a").put("stage", "1.1");
    }

    private static void addASprintByHand(Path file, String name) throws IOException {
        ObjectNode root = (ObjectNode) PlanLedger.JSON.readTree(Files.readAllBytes(file));
        ((ArrayNode) root.path("sprints")).addObject().put("name", name).put("standing", "OPEN").putObject("phases");
        Files.writeString(file, PlanLedger.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root));
    }

    private static List<String> historyNames(ProjectRecord record) {
        return record.history().stream().map(ProjectRecord.CommandEntry::name).toList();
    }

    private static String noteOfReport(ProjectRecord record) {
        JsonNode report = ProjectSnapshot.of(record);
        assertTrue(report.has("fileNote"), "the report carries fileNote");
        return report.path("fileNote").asText();
    }

    @Test
    @DisplayName("(1) a sprint added by hand to the file is taken up before the next command and the history says it changed outside the engine")
    void aReadableEditIsTakenUp() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = started(file);
        addASprintByHand(file, "28b");

        ObjectNode answer = record.command(Channel.HOST, "mark", mark());

        assertTrue(answer.path("ok").asBoolean(), "the command is applied: " + answer);
        assertTrue(record.sprints().stream().anyMatch(sprint -> sprint.name().equals("28b")), "the sprint added by hand is in the record");
        assertTrue(historyNames(record).contains(OUTSIDE), "the history says so: " + historyNames(record));
        assertTrue(Files.readString(file).contains("28b"), "the sprint added by hand is still in the file");
        assertEquals("none", noteOfReport(record));
    }

    @Test
    @DisplayName("(2) the engine's own writes are never taken for an outside change")
    void theEnginesOwnWriteIsNoOutsideChange() {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = started(file);

        ObjectNode first = record.command(Channel.HOST, "mark", mark());
        ObjectNode second = record.command(Channel.HOST, "unmark", mark());
        String report = noteOfReport(record);

        assertTrue(first.path("ok").asBoolean() && second.path("ok").asBoolean(), "both commands are applied: " + first + second);
        assertFalse(historyNames(record).contains(OUTSIDE), "no outside change in the history: " + historyNames(record));
        assertTrue(historyNames(record).containsAll(List.of("mark", "unmark")), "the two commands are in the history: " + historyNames(record));
        assertEquals("none", report);
    }

    @Test
    @DisplayName("(3) a file with a git conflict mark is left byte for byte, the command answers the reason, the report says unreadable")
    void aGitConflictIsLeftAsItIs() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = started(file);
        Files.writeString(file, A_GIT_CONFLICT);
        byte[] before = Files.readAllBytes(file);
        String reason = PlanRecordFile.whyNotReadable(file).orElseThrow();

        ObjectNode answer = record.command(Channel.HOST, "mark", mark());
        String note = noteOfReport(record);

        assertFalse(answer.path("ok").asBoolean(), "the command is refused: " + answer);
        assertEquals(reason, answer.path("refused").asText());
        assertArrayEquals(before, Files.readAllBytes(file), "the file is byte for byte unchanged");
        assertEquals("unreadable", note);
        assertEquals(reason, ProjectSnapshot.of(record).path("fileState").asText());
        assertEquals(reason, record.fileState());
        assertTrue(record.sprints().stream().anyMatch(sprint -> sprint.name().equals("28a")), "the record keeps what it held");
        try (java.util.stream.Stream<Path> beside = Files.list(folder)) {
            assertEquals(1, beside.count(), "nothing is kept aside or added beside the file");
        }
    }

    @Test
    @DisplayName("(4) a file with broken content is left byte for byte after a refused command, and the report says unreadable")
    void brokenContentIsLeftAsItIs() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = started(file);
        Files.writeString(file, BROKEN_CONTENT);
        byte[] before = Files.readAllBytes(file);

        ObjectNode answer = record.command(Channel.HOST, "mark", mark());

        assertFalse(answer.path("ok").asBoolean(), "the command is refused: " + answer);
        assertTrue(answer.path("refused").asText().contains("cannot be read as a project record"), answer.toString());
        assertArrayEquals(before, Files.readAllBytes(file), "the file is byte for byte unchanged");
        assertEquals("unreadable", noteOfReport(record));
        assertArrayEquals(before, Files.readAllBytes(file), "the report changed nothing either");
    }

    @Test
    @DisplayName("(5) a start on an unreadable file keeps it aside as before and reports unreadable")
    void aStartOnAnUnreadableFileReportsUnreadable() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, BROKEN_CONTENT);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        assertEquals("project-control.json could not be read, kept as .corrupt", record.fileState());
        assertEquals("unreadable", record.fileNote());
        assertEquals("unreadable", noteOfReport(record));
        assertEquals(BROKEN_CONTENT, Files.readString(folder.resolve("project-control.json.corrupt")));
    }

    @Test
    @DisplayName("(6) after the file is repaired by hand the next command takes it up and the report no longer says unreadable")
    void aRepairedFileIsTakenUp() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = started(file);
        byte[] good = Files.readAllBytes(file);
        Files.writeString(file, A_GIT_CONFLICT);
        assertFalse(record.command(Channel.HOST, "mark", mark()).path("ok").asBoolean(), "refused while it is broken");
        assertEquals("unreadable", noteOfReport(record));
        Files.write(file, good);
        addASprintByHand(file, "28c");

        ObjectNode answer = record.command(Channel.HOST, "mark", mark());

        assertTrue(answer.path("ok").asBoolean(), "the command is applied: " + answer);
        assertTrue(record.sprints().stream().anyMatch(sprint -> sprint.name().equals("28c")), "the repaired file's sprint is in the record");
        assertTrue(historyNames(record).contains(OUTSIDE), "the history says so: " + historyNames(record));
        assertEquals("none", noteOfReport(record));
        assertFalse(record.fileState().contains("cannot be read"), record.fileState());
    }
}
