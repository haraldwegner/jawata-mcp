package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 step E11, the tool's side: {@code sprint_found} takes his phases, the deliverables and the headings not placed, answers them back,
 * and fills them from the old plan and the spec through the reader when the call gives none; what a call gives wins.
 */
class ProjectToolSprintFoundPhasesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String OLD_PLAN = "# Old plan\n\n### Stage 2e — x\n\n- **W1 first**\n\n## Traceability\n\ntext\n";
    private static final String SPEC = "# Spec\n\n## Deliverables\n\n### A. One\n\n### B. Two\n";

    @TempDir
    Path scratch;

    private String written(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    private static ToolResponse call(ProjectRecord record, JsonNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    private static ObjectNode foundCall(String name) {
        return JSON.createObjectNode().put("action", "sprint_found").put("name", name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ToolResponse answer) {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        return (Map<String, Object>) answer.getData();
    }

    private static Map<String, Object> phaseRow(String name, String plan, List<String> stages) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", name);
        row.put("plan", plan);
        row.put("stages", stages);
        return row;
    }

    @Test
    @DisplayName("sprint_found given phases, deliverables, not-placed headings and a stage with a phase answers them back, each phase with its plan and its stage ids")
    void theCallGivesThemAndTheAnswerReturnsThem() {
        ProjectRecord record = ProjectRecord.inMemory();
        ObjectNode call = foundCall("28k");
        call.withArray("phases").addObject().put("name", "2e").put("plan", "plans/p.md");
        call.withArray("phases").addObject().put("name", "2f").put("plan", "");
        call.withArray("deliverables").add("A. One");
        call.withArray("unplaced").add("Traceability");
        call.withArray("stages").addObject().put("id", "W1").put("title", "First").put("origin", "from the plan").put("releaseAdvice", "no").put("phase", "2e");

        Map<String, Object> data = dataOf(call(record, call));

        assertAll(
            () -> assertEquals(List.of(phaseRow("2e", "plans/p.md", List.of("W1")), phaseRow("2f", "", List.of())), data.get("phases")),
            () -> assertEquals(List.of("A. One"), data.get("deliverables")),
            () -> assertEquals(List.of("Traceability"), data.get("unplaced")),
            () -> assertEquals("2e", record.sprint("28k").orElseThrow().stage("W1").orElseThrow().phase()));
    }

    @Test
    @DisplayName("given only documents.plan and documents.spec, the tool fills the phases, the not-placed headings and the deliverables from the reader")
    void theToolFillsThemFromTheReader() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        String plan = written("plan.md", OLD_PLAN);
        ObjectNode call = foundCall("28k");
        call.putObject("documents").put("plan", plan).put("spec", written("spec.md", SPEC));

        Map<String, Object> data = dataOf(call(record, call));

        assertAll(
            () -> assertEquals(List.of(phaseRow("2e", plan, List.of())), data.get("phases"), "name and plan only: the phase holds no stage"),
            () -> assertEquals(List.of(), data.get("unplaced"), "R1.2-1: the headings that are no stage are a count (otherHeadings), no longer a list"),
            () -> assertEquals(List.of("A. One", "B. Two"), data.get("deliverables")));
    }

    @Test
    @DisplayName("an argument that is given wins over the reader's: given deliverables and given not-placed headings replace what the files would give")
    void aGivenArgumentWinsOverTheReader() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        String plan = written("plan.md", OLD_PLAN);
        ObjectNode call = foundCall("28k");
        call.putObject("documents").put("plan", plan).put("spec", written("spec.md", SPEC));
        call.withArray("deliverables").add("Z. mine");
        call.withArray("unplaced").add("mine");

        Map<String, Object> data = dataOf(call(record, call));

        assertAll(
            () -> assertEquals(List.of("Z. mine"), data.get("deliverables")),
            () -> assertEquals(List.of("mine"), data.get("unplaced")),
            () -> assertEquals(List.of(phaseRow("2e", plan, List.of())), data.get("phases"), "the phases were not given: they are read"));
    }

    @Test
    @DisplayName("a phase name the old plan holds twice is entered once, and the second heading is listed as not placed")
    void aPhaseNameTwiceInTheOldPlanIsEnteredOnce() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        String plan = written("plan.md", "# P\n\n### Stage 2e — x\n\n- **W1 a**\n\n### Stage 2e — again\n\n- **W1 b**\n");
        ObjectNode call = foundCall("28k");
        call.putObject("documents").put("plan", plan);

        Map<String, Object> data = dataOf(call(record, call));

        assertAll(
            () -> assertEquals(List.of(phaseRow("2e", plan, List.of())), data.get("phases")),
            () -> assertEquals(List.of("Stage 2e — again — phase name already taken, not placed"), data.get("unplaced")));
    }

    @Test
    @DisplayName("a plan file that cannot be read fills nothing and the call still succeeds")
    void anUnreadablePlanFillsNothing() {
        ProjectRecord record = ProjectRecord.inMemory();
        ObjectNode call = foundCall("28k");
        call.putObject("documents").put("plan", scratch.resolve("missing.md").toString()).put("spec", scratch.resolve("none.md").toString());

        Map<String, Object> data = dataOf(call(record, call));

        assertAll(
            () -> assertEquals(List.of(), data.get("phases")),
            () -> assertEquals(List.of(), data.get("unplaced")),
            () -> assertEquals(List.of(), data.get("deliverables")),
            () -> assertEquals("found", data.get("standing")));
    }

    @Test
    @DisplayName("the old call shape, with no phases, deliverables or unplaced, still works and answers empty lists; the published schema names the new properties")
    void theOldCallShapeStillWorksAndTheSchemaNamesTheNewOnes() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectTool tool = new ProjectTool(() -> null, null, record);

        Map<String, Object> data = dataOf(tool.execute(foundCall("28k")));

        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) tool.getInputSchema().get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> stageItems = (Map<String, Object>) ((Map<String, Object>) properties.get("stages")).get("items");
        @SuppressWarnings("unchecked")
        Map<String, Object> stageProperties = (Map<String, Object>) stageItems.get("properties");
        assertAll(
            () -> assertEquals(List.of(), data.get("phases")),
            () -> assertEquals(List.of(), data.get("deliverables")),
            () -> assertEquals(List.of(), data.get("unplaced")),
            () -> assertTrue(properties.containsKey("phases"), "the schema names phases"),
            () -> assertTrue(properties.containsKey("unplaced"), "the schema names unplaced"),
            () -> assertTrue(properties.containsKey("deliverables"), "the schema names deliverables"),
            () -> assertTrue(stageProperties.containsKey("phase"), "a stage of sprint_found names its phase"),
            () -> assertTrue(((String) ((Map<?, ?>) properties.get("deliverables")).get("description")).contains("sprint_found"),
                "the deliverables description names sprint_found"));
    }
}
