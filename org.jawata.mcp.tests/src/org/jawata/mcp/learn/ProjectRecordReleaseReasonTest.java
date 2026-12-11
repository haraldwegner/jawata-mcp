package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 1.4b instruction 1: the reason of a stage's release advice is kept in the record, saved in project-control.json and restored from it. */
class ProjectRecordReleaseReasonTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    @Test
    @DisplayName("a stage added with release advice and a reason keeps both after a save and a restore")
    void aStageKeepsItsAdviceAndReasonAcrossASaveAndARestore() {
        Path file = scratch.resolve("project-control.json");
        Sprint sprint = ProjectRecord.keptInFile(file, null).addSprint("28i");
        sprint.addStage("1.4", "", "The project tool", "from the plan", "", true, "the person sees the page");

        ProjectRecord.Stage restored = ProjectRecord.keptInFile(file, null).sprint("28i").orElseThrow().stage("1.4").orElseThrow();

        assertTrue(restored.releaseAdvice());
        assertEquals("the person sees the page", restored.releaseReason());
        assertEquals("the person sees the page", sprint.stage("1.4").orElseThrow().releaseReason());
    }

    @Test
    @DisplayName("an old file whose stages have no releaseReason restores with an empty reason")
    void anOldFileWithoutTheFieldRestoresWithAnEmptyReason() throws IOException {
        Path file = scratch.resolve("project-control.json");
        ProjectRecord.keptInFile(file, null).addSprint("28i").addStage("1.4", "", "T", "from the plan", "", true, "gone with the field");
        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        for (JsonNode stage : root.path("sprints").get(0).path("stages")) {
            ((ObjectNode) stage).remove("releaseReason");
        }
        Files.write(file, JSON.writeValueAsBytes(root));

        ProjectRecord.Stage restored = ProjectRecord.keptInFile(file, null).sprint("28i").orElseThrow().stage("1.4").orElseThrow();

        assertEquals("", restored.releaseReason());
        assertTrue(restored.releaseAdvice());
    }

    @Test
    @DisplayName("a stage with no reason has the empty string, and two saves of the same record are byte-equal")
    void twoSavesStayByteEqual() throws IOException {
        Path file = scratch.resolve("project-control.json");
        Sprint sprint = ProjectRecord.keptInFile(file, null).addSprint("28i");
        sprint.addStage("1.4", "", "T", "from the plan", "", true, "because");
        sprint.addStage("1.5", "1.4", "U", "from the plan", "", false, "");
        byte[] first = Files.readAllBytes(file);

        ProjectRecord again = ProjectRecord.keptInFile(file, null);
        byte[] second = Files.readAllBytes(file);

        assertEquals("", again.sprint("28i").orElseThrow().stage("1.5").orElseThrow().releaseReason());
        assertArrayEquals(first, second);
    }

    @Test
    @DisplayName("a stage without a reason writes no releaseReason key, a stage with one writes it")
    void aStageWithoutAReasonWritesNoExtraKey() throws IOException {
        Path file = scratch.resolve("project-control.json");
        Sprint sprint = ProjectRecord.keptInFile(file, null).addSprint("28i");
        sprint.addStage("1.4", "", "T", "from the plan", "", true, "because");
        sprint.addStage("1.5", "1.4", "U", "from the plan", "", false, "");

        JsonNode stages = JSON.readTree(Files.readAllBytes(file)).path("sprints").get(0).path("stages");

        assertTrue(stages.get(0).has("releaseReason"));
        assertEquals("because", stages.get(0).path("releaseReason").asText());
        assertEquals(false, stages.get(1).has("releaseReason"));
    }
}
