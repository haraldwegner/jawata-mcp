package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 1.4a instruction 2: the agent-side actions of the {@code project} tool, reached through the engine's project record: {@code sprint_add} makes
 * the sprint's folder and enters the sprint, {@code stage_add} enters an unmarked stage, {@code status} reads the record.
 */
class ProjectToolControlActionsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private Path plans() throws IOException {
        return Files.createDirectories(scratch.resolve("plans"));
    }

    private ProjectRecord recordWithAPlansFolder() throws IOException {
        return ProjectRecord.placed(scratch.resolve("engine"), plans().toString());
    }

    private static ToolResponse call(ProjectRecord record, String json) throws IOException {
        return new ProjectTool(() -> null, null, record).execute(JSON.readTree(json));
    }

    private static String refusal(ToolResponse response) {
        assertFalse(response.isSuccess(), "expected a refusal");
        return response.getError().getMessage();
    }

    @Test
    @DisplayName("sprint_add with a plans folder makes the sprint's folder from the template and enters the sprint in the record")
    void sprintAddMakesTheFolderAndEntersTheSprint() throws IOException {
        ProjectRecord record = recordWithAPlansFolder();

        ToolResponse answer = call(record, "{\"action\":\"sprint_add\",\"name\":\"28j\",\"startupDocument\":\"/plans/startup-28j.md\"}");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(Files.isRegularFile(plans().resolve("28j/spec.md")));
        assertTrue(Files.isDirectory(plans().resolve("28j/evidence")));
        assertTrue(Files.readString(plans().resolve("28j/brainstorm.md")).contains("/plans/startup-28j.md"));
        assertTrue(record.sprint("28j").isPresent());
        assertEquals(plans().resolve("28j/plan.md").toString(), record.sprint("28j").orElseThrow().documentStep(ProjectRecord.DocumentStep.PLAN).document());
        assertEquals(plans().resolve("28j").toString(), JSON.valueToTree(answer.getData()).path("folder").asText());
    }

    @Test
    @DisplayName("sprint_add on a record that has no plans folder is refused, names the missing plans folder, and enters no sprint")
    void sprintAddWithoutAPlansFolderIsRefused() throws IOException {
        ProjectRecord record = ProjectRecord.placed(scratch.resolve("engine"), null);

        String why = refusal(call(record, "{\"action\":\"sprint_add\",\"name\":\"28j\"}"));

        assertTrue(why.contains("plans folder"), why);
        assertTrue(record.sprint("28j").isEmpty());
    }

    @Test
    @DisplayName("sprint_add of a sprint whose folder already holds files is refused naming the folder, and the folder keeps what it held")
    void sprintAddNeverOverwritesAFolder() throws IOException {
        ProjectRecord record = recordWithAPlansFolder();
        Files.createDirectories(plans().resolve("28i"));
        Files.writeString(plans().resolve("28i/spec.md"), "# the signed spec\n");

        String why = refusal(call(record, "{\"action\":\"sprint_add\",\"name\":\"28i\"}"));

        assertTrue(why.contains("28i"), why);
        assertEquals("# the signed spec\n", Files.readString(plans().resolve("28i/spec.md")));
        assertTrue(record.sprint("28i").isEmpty());
    }

    @Test
    @DisplayName("stage_add enters a stage UNMARKED with the plan's release advice and its origin, and the stage is the record's")
    void stageAddEntersAnUnmarkedStage() throws IOException {
        ProjectRecord record = recordWithAPlansFolder();
        call(record, "{\"action\":\"sprint_add\",\"name\":\"28j\"}");

        ToolResponse answer = call(record, "{\"action\":\"stage_add\",\"sprint\":\"28j\",\"id\":\"1.4\",\"after\":\"\",\"title\":\"The project tool\","
            + "\"origin\":\"from the plan\",\"releaseAdvice\":\"yes\",\"releaseReason\":\"the person sees the page\"}");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        ProjectRecord.Stage stage = record.sprint("28j").orElseThrow().stage("1.4").orElseThrow();
        assertFalse(stage.toDo().marked());
        assertTrue(stage.releaseAdvice());
        assertEquals("from the plan", stage.origin());
        assertEquals("The project tool", stage.title());
    }

    @Test
    @DisplayName("a second stage_add of the same id is refused naming the id, and the first stage is unchanged")
    void aSecondUseOfAnIdIsRefused() throws IOException {
        ProjectRecord record = recordWithAPlansFolder();
        call(record, "{\"action\":\"sprint_add\",\"name\":\"28j\"}");
        call(record, "{\"action\":\"stage_add\",\"sprint\":\"28j\",\"id\":\"1.4\",\"title\":\"First\",\"origin\":\"from the plan\",\"releaseAdvice\":\"no\"}");

        String why = refusal(call(record, "{\"action\":\"stage_add\",\"sprint\":\"28j\",\"id\":\"1.4\",\"title\":\"Second\",\"origin\":\"from the plan\","
            + "\"releaseAdvice\":\"no\"}"));

        assertTrue(why.contains("1.4"), why);
        assertEquals(1, record.sprint("28j").orElseThrow().stages().size());
        assertEquals("First", record.sprint("28j").orElseThrow().stage("1.4").orElseThrow().title());
    }

    @Test
    @DisplayName("stage_add into a sprint the record does not hold is refused naming the sprint")
    void stageAddToAnUnknownSprintIsRefused() throws IOException {
        ProjectRecord record = recordWithAPlansFolder();

        String why = refusal(call(record, "{\"action\":\"stage_add\",\"sprint\":\"nope\",\"id\":\"1.4\",\"title\":\"T\",\"origin\":\"from the plan\","
            + "\"releaseAdvice\":\"no\"}"));

        assertTrue(why.contains("nope"), why);
    }

    @Test
    @DisplayName("the reason given with stage_add is kept in the record and the status answer shows it")
    void theReleaseReasonIsKeptAndShownByStatus() throws IOException {
        ProjectRecord record = recordWithAPlansFolder();
        call(record, "{\"action\":\"sprint_add\",\"name\":\"28j\"}");
        call(record, "{\"action\":\"stage_add\",\"sprint\":\"28j\",\"id\":\"1.4\",\"title\":\"The project tool\",\"origin\":\"from the plan\","
            + "\"releaseAdvice\":\"yes\",\"releaseReason\":\"the person sees the page\"}");

        JsonNode data = JSON.valueToTree(call(record, "{\"action\":\"status\"}").getData());

        assertEquals("the person sees the page", record.sprint("28j").orElseThrow().stage("1.4").orElseThrow().releaseReason());
        assertEquals("the person sees the page", data.path("sprints").get(0).path("stages").get(0).path("releaseReason").asText());
    }

    @Test
    @DisplayName("status reads the sprint, the stage with its unmarked mark and release advice, the plans not attached, the file state and the push state")
    void statusReadsTheRecord() throws IOException {
        ProjectRecord record = recordWithAPlansFolder();
        call(record, "{\"action\":\"sprint_add\",\"name\":\"28j\"}");
        call(record, "{\"action\":\"stage_add\",\"sprint\":\"28j\",\"id\":\"1.4\",\"title\":\"The project tool\",\"origin\":\"from the plan\","
            + "\"releaseAdvice\":\"yes\"}");
        var step = new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false);
        String plan = record.ledger().openSprint("a plan", "", List.of(step)).toString();

        ToolResponse answer = call(record, "{\"action\":\"status\"}");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        JsonNode data = JSON.valueToTree(answer.getData());
        assertEquals("28j", data.path("sprints").get(0).path("name").asText());
        JsonNode stage = data.path("sprints").get(0).path("stages").get(0);
        assertEquals("1.4", stage.path("id").asText());
        assertFalse(stage.path("marked").asBoolean(true));
        assertTrue(stage.path("releaseAdvice").asBoolean(false));
        assertEquals("from the plan", stage.path("origin").asText());
        assertEquals(List.of(plan), JSON.convertValue(data.path("notAttached"), List.class));
        assertEquals("plans folder", data.path("fileState").asText());
        assertEquals("not published: no plans repository handed over", data.path("pushState").asText());
    }
}
