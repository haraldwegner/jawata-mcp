package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.learn.ProjectRecord.Serves;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * What a stage serves in the record's file (28i R1.1 C2c, step G4a, design 5.1 and 6): the stage object carries {@code deliverable} (a string,
 * only when it serves one) and {@code fix} (true, only when it is a fix); a file whose stage names a deliverable its sprint does not hold is
 * not restored, as a file whose stage names an unknown phase is not.
 */
class StageServesFileTest {

    @TempDir
    Path folder;

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A record kept in a file, with a sprint of two deliverables and three stages: one serving x, one a fix, one placed nowhere. */
    private ProjectRecord keptWithThreeStages(Path file) {
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Sprint sprint = record.addSprint("g4");
        sprint.holdDeliverables(List.of("x", "y"));
        sprint.addStage("A", "", "stage A", "from the plan", "", false, "", List.of(), "", Serves.deliverable("x"));
        sprint.addStage("B", "A", "stage B", "from the plan", "", false, "");
        sprint.placeStage("B", null, null, true);
        sprint.addStage("C", "B", "stage C", "from the plan", "", false, "");
        return record;
    }

    private static JsonNode storedStage(Path file, String id) throws IOException {
        for (JsonNode stage : JSON.readTree(Files.readAllBytes(file)).path("sprints").get(0).path("stages")) {
            if (id.equals(stage.path("id").asText())) {
                return stage;
            }
        }
        throw new AssertionError("the file holds no stage " + id);
    }

    @Test
    @DisplayName("a stage that serves a deliverable and a stage that is a fix, saved and loaded into a new record, serve the same afterwards")
    void whatAStageServesSurvivesASaveAndALoad() {
        Path file = folder.resolve("project-control.json");
        keptWithThreeStages(file);

        ProjectRecord second = ProjectRecord.keptInFile(file, null);
        Sprint sprint = second.sprint("g4").orElseThrow();

        assertAll(
            () -> assertEquals(new Serves("x", false), sprint.stage("A").orElseThrow().serves()),
            () -> assertEquals(new Serves("", true), sprint.stage("B").orElseThrow().serves()),
            () -> assertEquals(new Serves("", false), sprint.stage("C").orElseThrow().serves()),
            () -> assertEquals(List.of("A", "B", "C"), sprint.stages().stream().map(ProjectRecord.Stage::id).toList()));
    }

    @Test
    @DisplayName("the file writes deliverable only for a stage that serves one and fix only for a fix: a stage that serves nothing writes neither key")
    void aStageThatServesNothingWritesNeitherKey() throws IOException {
        Path file = folder.resolve("project-control.json");
        keptWithThreeStages(file);

        JsonNode serving = storedStage(file, "A");
        JsonNode fixing = storedStage(file, "B");
        JsonNode nothing = storedStage(file, "C");

        assertAll(
            () -> assertEquals("x", serving.path("deliverable").asText()),
            () -> assertFalse(serving.has("fix"), "a stage that serves a deliverable is no fix"),
            () -> assertTrue(fixing.path("fix").asBoolean()),
            () -> assertFalse(fixing.has("deliverable")),
            () -> assertFalse(nothing.has("deliverable")),
            () -> assertFalse(nothing.has("fix")));
    }

    @Test
    @DisplayName("a file whose stage names a deliverable the sprint does not hold is not restored, and the sentence says which stage, sprint and deliverable")
    void aStageNamingADeliverableTheSprintLacksFailsTheLoad() throws IOException {
        Path file = folder.resolve("project-control.json");
        keptWithThreeStages(file);
        ObjectNode root = (ObjectNode) JSON.readTree(Files.readAllBytes(file));
        ((ObjectNode) root.path("sprints").get(0).path("stages").get(0)).put("deliverable", "gone");
        Files.write(file, JSON.writeValueAsBytes(root));

        Optional<String> why = PlanRecordFile.whyNotReadable(file);
        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        assertAll(
            () -> assertTrue(why.isPresent(), "the file is refused"),
            () -> assertTrue(why.orElse("").contains("stage A of sprint g4 names the deliverable gone, which the sprint does not have"), why.orElse("")),
            () -> assertTrue(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was moved aside"),
            () -> assertTrue(restored.sprint("g4").isEmpty(), "the record starts empty"));
    }
}
