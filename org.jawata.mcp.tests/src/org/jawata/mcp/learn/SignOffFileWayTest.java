package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The sign-off entries a person writes into the record file by hand, read by {@code PlanRecordFile#signOffEntriesOf}. A row with no {@code way},
 * or an empty one, is a line taken from a file, so it reads as the way FILE; a row with a way that is present and unknown, or with no {@code at},
 * still fails the read strictly and the file is moved aside.
 */
class SignOffFileWayTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    /** A record kept in {@code file} with its spec signed by him: the file holds the spec step's entries. */
    private ProjectRecord aSignedSpecKeptIn(Path file) throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Sprint sprint = record.addSprint("28x", Files.createDirectories(folder.resolve("plans")), null);
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28x, as signed");
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28x", DocumentStep.SPEC).applied(), "the spec is signed");
        return record;
    }

    /** Reads the record file, edits the first entry of its SPEC step as {@code edit} says, and writes the file back. */
    private void editSpecEntry(Path file, Consumer<ObjectNode> edit) throws IOException {
        ObjectNode root = (ObjectNode) JSON.readTree(Files.readAllBytes(file));
        ObjectNode row = (ObjectNode) root.path("sprints").get(0).path("documentSteps").path("SPEC").path("entries").get(0);
        edit.accept(row);
        Files.write(file, JSON.writeValueAsBytes(root));
    }

    @Test
    @DisplayName("a row of the entries written with way FILE loads as a signed step with the entry of way FILE")
    void aRowWithWayFileLoadsAsFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        aSignedSpecKeptIn(file);
        editSpecEntry(file, row -> row.put("way", "FILE"));

        ProjectRecord back = ProjectRecord.keptInFile(file, null);
        DocumentStepEntry spec = back.sprint("28x").orElseThrow().documentStep(DocumentStep.SPEC);
        assertAll(
            () -> assertEquals(DocumentStepState.DONE, spec.state(), "the step is signed"),
            () -> assertEquals(1, spec.entries().size(), "one entry"),
            () -> assertEquals(ProjectRecord.SignOffEntry.Way.FILE, spec.entries().get(0).way()));
    }

    @Test
    @DisplayName("a row a person wrote with no way key loads as an entry of way FILE, the step is signed and the file is not moved aside")
    void aRowWithNoWayLoadsAsFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        aSignedSpecKeptIn(file);
        editSpecEntry(file, row -> row.remove("way"));

        ProjectRecord back = ProjectRecord.keptInFile(file, null);
        DocumentStepEntry spec = back.sprint("28x").orElseThrow().documentStep(DocumentStep.SPEC);
        assertAll(
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside"),
            () -> assertEquals(DocumentStepState.DONE, spec.state(), "the step is signed"),
            () -> assertEquals(1, spec.entries().size(), "one entry"),
            () -> assertEquals(ProjectRecord.SignOffEntry.Way.FILE, spec.entries().get(0).way()));
    }

    @Test
    @DisplayName("a row with an empty way loads as an entry of way FILE, the step is signed and the file is not moved aside")
    void aRowWithEmptyWayLoadsAsFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        aSignedSpecKeptIn(file);
        editSpecEntry(file, row -> row.put("way", ""));

        ProjectRecord back = ProjectRecord.keptInFile(file, null);
        DocumentStepEntry spec = back.sprint("28x").orElseThrow().documentStep(DocumentStep.SPEC);
        assertAll(
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside"),
            () -> assertEquals(DocumentStepState.DONE, spec.state(), "the step is signed"),
            () -> assertEquals(1, spec.entries().size(), "one entry"),
            () -> assertEquals(ProjectRecord.SignOffEntry.Way.FILE, spec.entries().get(0).way()));
    }

    @Test
    @DisplayName("a row with an unknown way fails the read strictly and the file is moved aside")
    void aRowWithAnUnknownWayFailsStrictly() throws IOException {
        Path file = folder.resolve("project-control.json");
        aSignedSpecKeptIn(file);
        editSpecEntry(file, row -> row.put("way", "NONSENSE"));

        ProjectRecord.keptInFile(file, null);

        assertTrue(Files.exists(folder.resolve("project-control.json.corrupt")), "the unreadable file is moved aside");
    }

    @Test
    @DisplayName("a row with no at fails the read strictly and the file is moved aside")
    void aRowWithNoAtFailsStrictly() throws IOException {
        Path file = folder.resolve("project-control.json");
        aSignedSpecKeptIn(file);
        editSpecEntry(file, row -> row.remove("at"));

        ProjectRecord.keptInFile(file, null);

        assertTrue(Files.exists(folder.resolve("project-control.json.corrupt")), "the unreadable file is moved aside");
    }

    @Test
    @DisplayName("after a hand-written row with no way is loaded and the record saved, the file holds way FILE for that entry")
    void aHandWrittenRowIsSavedWithWayFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        aSignedSpecKeptIn(file);
        editSpecEntry(file, row -> row.remove("way"));

        ProjectRecord back = ProjectRecord.keptInFile(file, null);
        back.addSprint("28-after-the-load");

        JsonNode row = JSON.readTree(Files.readAllBytes(file)).path("sprints").get(0).path("documentSteps").path("SPEC").path("entries").get(0);
        assertEquals("FILE", row.path("way").asText(), "the saved entry names its way");
    }
}
