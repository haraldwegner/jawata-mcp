package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 E10b, Decision 6 in what the project tool takes and answers: the sign-off files of {@code sprint_found} name their step as
 * {@code documentStep}, the refusal says {@code Unknown documentStep '...'}, the published schema says the same, and the action {@code status}
 * answers each sprint's six document steps under {@code documentSteps}. {@code phase} and {@code phases} name his phases only.
 */
class ProjectToolDocumentStepsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> STEPS = Set.of("AUDIT", "BRAINSTORM", "DESIGN", "PLAN", "SIGN_OFF", "SPEC");

    @TempDir
    Path scratch;

    private String file(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    private static ToolResponse call(ProjectRecord record, JsonNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    private ObjectNode foundCall(String name) {
        return JSON.createObjectNode().put("action", "sprint_found").put("name", name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> signOffItems() {
        Map<String, Object> properties = (Map<String, Object>) new ProjectTool(() -> null, null, ProjectRecord.inMemory()).getInputSchema().get("properties");
        return (Map<String, Object>) ((Map<String, Object>) properties.get("signOffs")).get("items");
    }

    /** A record, restored from a file of format 2, with one sprint: its spec signed, one of his phases with a plan, one stage in that phase. */
    private ProjectRecord recordOfOneSprint() throws IOException {
        ObjectNode root = JSON.createObjectNode().put("format", 2);
        ObjectNode sprint = root.putArray("sprints").addObject().put("name", "28h");
        sprint.putObject("documentSteps").putObject("SPEC").put("document", file("spec.md", "the spec")).put("state", "DONE");
        sprint.putArray("phases").addObject().put("name", "2e").put("planDocument", file("plan-2e.md", "the plan of 2e"));
        sprint.putArray("stages").addObject().put("id", "W1").put("title", "First").put("origin", "from the plan").put("checkpoint", "")
            .put("order", 0).put("releaseAdvice", false).put("phase", "2e");
        Path control = scratch.resolve("project-control.json");
        Files.writeString(control, JSON.writeValueAsString(root));
        return ProjectRecord.keptInFile(control, null);
    }

    @Test
    @DisplayName("(f) sprint_found with signOffs [{documentStep: SPEC, file}] holds the sign-off file of the spec")
    void aSignOffFileNamesItsDocumentStep() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        ObjectNode call = foundCall("28k");
        call.withArray("signOffs").addObject().put("documentStep", "SPEC").put("file", file("spec-signoff.md", "signed"));

        ToolResponse answer = call(record, call);

        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals(1, record.sprint("28k").orElseThrow().importedSignOffs().size()),
            () -> assertEquals(DocumentStep.SPEC, record.sprint("28k").orElseThrow().importedSignOffs().get(0).step()));
    }

    @Test
    @DisplayName("(g) sprint_found with signOffs [{phase: SPEC, file}] only is refused as an invalid parameter: Unknown documentStep ''")
    void theOldNameIsRefused() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        ObjectNode call = foundCall("28k");
        call.withArray("signOffs").addObject().put("phase", "SPEC").put("file", file("spec-signoff.md", "signed"));

        ToolResponse answer = call(record, call);

        assertAll(
            () -> assertFalse(answer.isSuccess()),
            () -> assertEquals("INVALID_PARAMETER", answer.getError().getCode(), answer.getError().getMessage()),
            () -> assertTrue(answer.getError().getMessage().contains("Unknown documentStep ''"), answer.getError().getMessage()),
            () -> assertTrue(record.sprints().isEmpty(), "nothing is entered"));
    }

    @Test
    @DisplayName("(h) the published schema of signOffs has the item properties documentStep, file, date and words, not phase, required documentStep and file")
    @SuppressWarnings("unchecked")
    void theSchemaNamesDocumentStep() {
        Map<String, Object> items = signOffItems();
        Map<String, Object> itemProperties = (Map<String, Object>) items.get("properties");

        assertAll(
            () -> assertEquals(Set.of("documentStep", "file", "date", "words"), itemProperties.keySet()),
            () -> assertEquals(List.of("documentStep", "file"), items.get("required")),
            () -> assertEquals(STEPS, Set.copyOf((List<String>) ((Map<String, Object>) itemProperties.get("documentStep")).get("enum"))));
    }

    @Test
    @DisplayName("(i) the action status answers each sprint with the key documentSteps, a map of the six steps each with document and state, and no key phases")
    @SuppressWarnings("unchecked")
    void statusAnswersDocumentSteps() throws IOException {
        ProjectRecord record = recordOfOneSprint();

        ToolResponse answer = call(record, JSON.createObjectNode().put("action", "status"));

        Map<String, Object> data = (Map<String, Object>) answer.getData();
        Map<String, Object> row = (Map<String, Object>) ((List<Object>) data.get("sprints")).get(0);
        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertTrue(row.containsKey("documentSteps"), row.keySet().toString()),
            () -> assertFalse(row.containsKey("phases"), row.keySet().toString()),
            () -> assertEquals(STEPS, ((Map<String, Object>) row.get("documentSteps")).keySet()),
            () -> assertEquals(Set.of("document", "state"), ((Map<String, Object>) ((Map<String, Object>) row.get("documentSteps")).get("SPEC")).keySet()),
            () -> assertEquals("DONE", ((Map<String, Object>) ((Map<String, Object>) row.get("documentSteps")).get("SPEC")).get("state")));
    }

    @Test
    @DisplayName("(j) the description of the sign-off argument says the document step the file signs off and does not call it a phase")
    @SuppressWarnings("unchecked")
    void theSignOffArgumentIsDescribedAsADocumentStep() {
        Map<String, Object> itemProperties = (Map<String, Object>) signOffItems().get("properties");
        String description = (String) ((Map<String, Object>) itemProperties.get("documentStep")).get("description");

        assertAll(
            () -> assertEquals("the document step the file signs off.", description),
            () -> assertFalse(description.contains("phase"), description));
    }

    @Test
    @DisplayName("(k) over a record with a signed document step, his phase with a plan and a stage in it: the snapshot holds phase and phases for his phases only, documentSteps and documentStep for the steps, and the status holds documentSteps")
    @SuppressWarnings("unchecked")
    void theSnapshotAndStatusNameHisPhasesOnly() throws IOException {
        ProjectRecord record = recordOfOneSprint();

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode sprint = snapshot.path("sprints").get(0);
        List<String> phaseValues = new ArrayList<>();
        List<String> phasesNames = new ArrayList<>();
        collect(snapshot, phaseValues, phasesNames);
        Map<String, Object> status = (Map<String, Object>) ((List<Object>) ((Map<String, Object>) call(record, JSON.createObjectNode().put("action", "status")).getData()).get("sprints")).get(0);

        assertAll(
            () -> assertEquals(List.of("2e"), phasesNames, "the rows of phases name his phase only"),
            () -> assertFalse(phaseValues.isEmpty(), "the stage names its phase"),
            () -> assertTrue(STEPS.stream().noneMatch(phaseValues::contains), "no phase value is a document step: " + phaseValues),
            () -> assertTrue(sprint.path("documentSteps").isArray() && sprint.path("documentSteps").size() == 6, sprint.path("documentSteps").toString()),
            () -> assertEquals(STEPS, steps(sprint.path("documentSteps"))),
            () -> assertTrue(status.containsKey("documentSteps") && !status.containsKey("phases"), status.keySet().toString()));
    }

    private static Set<String> steps(JsonNode rows) {
        Set<String> names = new java.util.HashSet<>();
        rows.forEach(row -> names.add(row.path("documentStep").asText()));
        return names;
    }

    /** Collects every value of a key {@code phase} and the {@code name} of every row under a key {@code phases} anywhere in the tree; {@code phases} must be an array. */
    private static void collect(JsonNode node, List<String> phaseValues, List<String> phasesNames) {
        node.fields().forEachRemaining(field -> {
            if (field.getKey().equals("phase")) {
                phaseValues.add(field.getValue().asText());
            }
            if (field.getKey().equals("phases")) {
                assertTrue(field.getValue().isArray(), "phases is an array of his phases: " + field.getValue());
                field.getValue().forEach(row -> phasesNames.add(row.path("name").asText()));
            }
            collect(field.getValue(), phaseValues, phasesNames);
        });
        if (node.isArray()) {
            node.forEach(item -> collect(item, phaseValues, phasesNames));
        }
    }
}
