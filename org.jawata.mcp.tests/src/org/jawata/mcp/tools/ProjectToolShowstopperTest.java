package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ShowstopperFixtures;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 C2c H2: the agents' action {@code showstopper} of the {@code project} tool raises a showstopper on the step of a sprint whose audits went
 * round; the record decides, a refusal is said in the record's sentence, and the action is refused on a record that cannot be written.
 */
@SuppressWarnings("unchecked")
class ProjectToolShowstopperTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private static ToolResponse call(ProjectRecord record, JsonNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    private static Map<String, Object> dataOf(ToolResponse answer) {
        return (Map<String, Object>) answer.getData();
    }

    /** Sprint 28p with a spec and a plan document and stage S1 of checkpoint C1; the spec's raw to spec audit refused {@code rounds} times. */
    private Sprint sprintWithRefusedSpec(ProjectRecord record, int rounds) throws IOException {
        Sprint sprint = record.addSprint("28p");
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = folder.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase);
            ShowstopperFixtures.document(sprint, phase, document.toString());
        }
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
        ShowstopperFixtures.refused(sprint, Gate.RAW_SPEC, "", rounds);
        return sprint;
    }

    /** A showstopper call on the spec of 28p; a text given as null is left out. */
    private ObjectNode raising(String requirement, String watch) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "showstopper").put("sprint", "28p").put("gate", "RAW_SPEC");
        if (requirement != null) {
            arguments.put("requirement", requirement);
        }
        if (watch != null) {
            arguments.put("watch", watch);
        }
        arguments.put("noErrorFound", false);
        ArrayNode choices = arguments.putArray("choices");
        choices.addObject().put("label", "Fix it").put("means", "the pm orders the fix").put("kind", "ORDER");
        choices.addObject().put("label", "Go on").put("means", "override the step").put("kind", "OVERRIDE");
        return arguments;
    }

    private String watchFile() throws IOException {
        return Files.writeString(folder.resolve("watch.txt"), "the lines the rounds changed").toString();
    }

    @Test
    @DisplayName("(1) the action raises a showstopper through the tool and answers its id, the sprint, the rounds the record counted and how many choices it holds")
    void theActionRaises() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithRefusedSpec(record, 2);

        ToolResponse answer = call(record, raising("decide whether the spec goes on", watchFile()));

        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals("x1", dataOf(answer).get("id")),
            () -> assertEquals("28p", dataOf(answer).get("sprint")),
            () -> assertEquals(2, dataOf(answer).get("rounds")),
            () -> assertEquals(2, dataOf(answer).get("choices")),
            () -> assertEquals(1, sprint.showstoppers().size()),
            () -> assertEquals(AuditStep.spec(), sprint.showstoppers().get(0).step()));
    }

    @Test
    @DisplayName("(2) a CHECKPOINT call that names the stage instead of the checkpoint raises on the checkpoint of that stage")
    void theStageGivesItsCheckpoint() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithRefusedSpec(record, 1);
        ShowstopperFixtures.refused(sprint, Gate.CHECKPOINT, "C1", 3);
        ObjectNode arguments = raising("decide the checkpoint", watchFile());
        arguments.put("gate", "CHECKPOINT").put("stage", "S1");

        ToolResponse answer = call(record, arguments);

        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals(3, dataOf(answer).get("rounds")),
            () -> assertEquals(AuditStep.checkpoint("C1"), sprint.showstoppers().get(0).step()));
    }

    @Test
    @DisplayName("(3) a refusal of the record answers the code SHOWSTOPPER_REFUSED with the record's sentence and holds nothing: no audit run, and a gate that is none")
    void aRefusalIsSaid() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithRefusedSpec(record, 0);
        String watch = watchFile();

        ToolResponse noAudit = call(record, raising("decide", watch));
        ObjectNode noGate = raising("decide", watch);
        noGate.put("gate", "FINAL");
        ToolResponse refusedGate = call(record, noGate);

        assertAll(
            () -> assertFalse(noAudit.isSuccess()),
            () -> assertEquals("SHOWSTOPPER_REFUSED", noAudit.getError().getReason()),
            () -> assertTrue(noAudit.getError().getMessage().contains("a showstopper follows the audits of its step; none was run"), noAudit.getError().getMessage()),
            () -> assertEquals("SHOWSTOPPER_REFUSED", refusedGate.getError().getReason()),
            () -> assertTrue(refusedGate.getError().getMessage().contains("no such gate FINAL; one of RAW_SPEC, SPEC_PLAN, CHECKPOINT"), refusedGate.getError().getMessage()),
            () -> assertEquals(List.of(), sprint.showstoppers()));
    }

    @Test
    @DisplayName("(4) a missing sprint, gate or requirement is an invalid parameter and holds nothing")
    void aMissingTextIsAnInvalidParameter() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithRefusedSpec(record, 2);
        String watch = watchFile();
        ObjectNode noSprint = raising("decide", watch);
        noSprint.remove("sprint");
        ObjectNode noGate = raising("decide", watch);
        noGate.remove("gate");

        ToolResponse withoutRequirement = call(record, raising(null, watch));
        ToolResponse withoutSprint = call(record, noSprint);
        ToolResponse withoutGate = call(record, noGate);

        assertAll(
            () -> assertFalse(withoutRequirement.isSuccess()),
            () -> assertEquals("INVALID_PARAMETER", withoutRequirement.getError().getCode()),
            () -> assertTrue(withoutRequirement.getError().getMessage().contains("requirement"), withoutRequirement.getError().getMessage()),
            () -> assertEquals("INVALID_PARAMETER", withoutSprint.getError().getCode()),
            () -> assertTrue(withoutSprint.getError().getMessage().contains("sprint"), withoutSprint.getError().getMessage()),
            () -> assertEquals("INVALID_PARAMETER", withoutGate.getError().getCode()),
            () -> assertTrue(withoutGate.getError().getMessage().contains("gate"), withoutGate.getError().getMessage()),
            () -> assertEquals(List.of(), sprint.showstoppers()));
    }

    @Test
    @DisplayName("(5) while the record cannot be written the action is refused with the file's sentence, as the other actions that change the record are")
    void anUnwritableRecordRefuses() throws IOException {
        Path file = folder.resolve("project-control.json");
        String newer = "{\"format\":3,\"sprints\":[{\"name\":\"28z\",\"somethingNewer\":true,\"stages\":[]}]}";
        Files.writeString(file, newer);
        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        ToolResponse answer = call(record, raising("decide", watchFile()));

        assertAll(
            () -> assertFalse(answer.isSuccess()),
            () -> assertEquals("RECORD_NOT_WRITABLE", answer.getError().getReason()),
            () -> assertTrue(answer.getError().getMessage().contains("newer jawata"), answer.getError().getMessage()),
            () -> assertEquals(newer, Files.readString(file), "the file is as the newer jawata wrote it"));
    }

    @Test
    @DisplayName("(6) showstopper is in the tool's published action list, in its ACTIONS line and has its schema properties gate, checkpoint, requirement, watch, noErrorFound and choices")
    void theActionIsPublished() {
        ProjectTool tool = new ProjectTool(() -> null, null, ProjectRecord.inMemory());
        Map<String, Object> properties = (Map<String, Object>) tool.getInputSchema().get("properties");
        List<String> actions = (List<String>) ((Map<String, Object>) properties.get("action")).get("enum");

        assertAll(
            () -> assertTrue(actions.contains("showstopper"), String.valueOf(actions)),
            () -> assertTrue(tool.getDescription().contains("unowned_decisions, sprint_found, order_done, showstopper, finding_enter, finding_built, sign_off_typed."), "the ACTIONS line"),
            () -> assertTrue(tool.getDescription().contains("- showstopper"), "a paragraph of the description"),
            () -> assertTrue(properties.keySet().containsAll(List.of("gate", "checkpoint", "requirement", "watch", "noErrorFound", "choices")), String.valueOf(properties.keySet())));
    }
}
