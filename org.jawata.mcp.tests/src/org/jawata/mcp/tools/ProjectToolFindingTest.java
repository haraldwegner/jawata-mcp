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

import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.SprintFinding;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i S2 2.2: the agents' actions {@code finding_enter} and {@code finding_built} of the {@code project} tool. A finding enters under a stage of the
 * sprint; it is built only on a check the engine's own plan ledger saw pass; his two commands on findings are refused for agents.
 */
@SuppressWarnings("unchecked")
class ProjectToolFindingTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir
    Path folder;

    private ProjectRecord record;
    private ProjectTool tool;
    private Sprint sprint;

    @BeforeEach
    void aRecordKeptInAFileAndATool() {
        record = ProjectRecord.keptInFile(controlFile(), null);
        tool =new ProjectTool(() -> null, null, record);
        sprint = record.addSprint("28i");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
    }

    private Path controlFile() {
        return folder.resolve("project-control.json");
    }

    private ToolResponse call(ObjectNode arguments) {
        return tool.execute(arguments);
    }

    private static Map<String, Object> dataOf(ToolResponse answer) {
        return (Map<String, Object>) answer.getData();
    }

    private static ObjectNode entering(String stage) {
        return JSON.createObjectNode().put("action", "finding_enter").put("sprint", "28i").put("stage", stage).put("sourceSeat", "tester")
            .put("sourceKind", "audit").put("findingText", "the button does nothing");
    }

    private static ObjectNode building(String planId, int checkStep) {
        return JSON.createObjectNode().put("action", "finding_built").put("sprint", "28i").put("findingId", "f1").put("planId", planId)
            .put("checkStep", checkStep);
    }

    /** A plan in the record's own ledger with one step whose gate (compile_workspace) passed. */
    private String aPlanWithOnePassedCheck() {
        PlanLedger ledger = record.ledger();
        JsonNode none = JSON.createObjectNode();
        PlanId id = ledger.openSprint("28i", "", List.of(new PlannedStep("compile", "compile_workspace", none, null, false, false),
            new PlannedStep("person", null, null, null, false, true)));
        ledger.advanceIfGatePassed(id, new GateOutcome("compile_workspace", none, 0, true));
        assertEquals(1, ledger.passedOutcomes(id).size());
        return id.value();
    }

    private SprintFinding only() {
        return sprint.findings().get(0);
    }

    @Test
    @DisplayName("finding_enter under an existing stage answers the finding f1 in state OPEN and the sprint holds it")
    void aFindingIsEntered() {
        ToolResponse answer = call(entering("S1"));

        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals("28i", dataOf(answer).get("sprint")),
            () -> assertEquals("S1", dataOf(answer).get("stage")),
            () -> assertEquals("f1", dataOf(answer).get("finding")),
            () -> assertEquals("OPEN", dataOf(answer).get("state")),
            () -> assertEquals(1, sprint.findings().size()),
            () -> assertEquals("S1", only().home()),
            () -> assertEquals("the button does nothing", only().text()));
    }

    @Test
    @DisplayName("finding_enter under a stage the sprint does not hold is refused and the sprint holds no finding")
    void anUnknownStageIsRefused() {
        ToolResponse answer = call(entering("S9"));

        assertAll(
            () -> assertFalse(answer.isSuccess()),
            () -> assertTrue(answer.getError().getMessage().contains("S9"), answer.getError().getMessage()),
            () -> assertTrue(sprint.findings().isEmpty()));
    }

    @Test
    @DisplayName("finding_enter missing a required argument is refused naming it")
    void aMissingArgumentIsRefusedByName() {
        for (String required : List.of("sprint", "stage", "sourceSeat", "sourceKind", "findingText")) {
            ObjectNode arguments = entering("S1");
            arguments.remove(required);

            ToolResponse answer = call(arguments);

            assertAll(required,
                () -> assertFalse(answer.isSuccess()),
                () -> assertTrue(answer.getError().getMessage().contains(required), answer.getError().getMessage()),
                () -> assertTrue(sprint.findings().isEmpty()));
        }
    }

    @Test
    @DisplayName("finding_built with a plan that has a passed gate outcome and checkStep 1 sets the finding BUILT and its history row names that outcome's tool")
    void aPassedCheckBuildsTheFinding() {
        call(entering("S1"));
        String planId = aPlanWithOnePassedCheck();

        ToolResponse answer = call(building(planId, 1));

        SprintFinding finding = only();
        SprintFinding.Row row = finding.history().get(finding.history().size() - 1);
        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals("f1", dataOf(answer).get("finding")),
            () -> assertEquals("BUILT", dataOf(answer).get("state")),
            () -> assertEquals(SprintFinding.State.BUILT, finding.state()),
            () -> assertTrue(row.words().contains("compile_workspace"), row.words()));
    }

    @Test
    @DisplayName("finding_built with an unknown planId is refused, saying the engine saw no such check run, and the finding stays OPEN")
    void anUnknownPlanIsRefused() {
        call(entering("S1"));

        ToolResponse answer = call(building("plan-nobody", 1));

        assertAll(
            () -> assertFalse(answer.isSuccess()),
            () -> assertTrue(answer.getError().getMessage().contains("saw no such check"), answer.getError().getMessage()),
            () -> assertEquals(SprintFinding.State.OPEN, only().state()));
    }

    @Test
    @DisplayName("finding_built with checkStep 0 or beyond the number of passed outcomes is refused and the finding stays OPEN")
    void aCheckStepOutsideTheOutcomesIsRefused() {
        call(entering("S1"));
        String planId = aPlanWithOnePassedCheck();

        ToolResponse zero = call(building(planId, 0));
        ToolResponse beyond = call(building(planId, 2));

        assertAll(
            () -> assertFalse(zero.isSuccess()),
            () -> assertTrue(zero.getError().getMessage().contains("saw no such check"), zero.getError().getMessage()),
            () -> assertFalse(beyond.isSuccess()),
            () -> assertTrue(beyond.getError().getMessage().contains("saw no such check"), beyond.getError().getMessage()),
            () -> assertEquals(SprintFinding.State.OPEN, only().state()));
    }

    @Test
    @DisplayName("a call of finding_seen_live and a call of finding_close through the tool are each refused and change nothing")
    void hisCommandsAreRefusedForAgents() {
        call(entering("S1"));
        ObjectNode arguments = JSON.createObjectNode().put("sprint", "28i").put("finding", "f1").put("words", "I saw it");

        ToolResponse seen = call(arguments.deepCopy().put("action", "finding_seen_live"));
        ToolResponse closed = call(arguments.deepCopy().put("action", "finding_close"));

        assertAll(
            () -> assertFalse(seen.isSuccess()),
            () -> assertTrue(seen.getError().getMessage().contains("his command"), seen.getError().getMessage()),
            () -> assertFalse(closed.isSuccess()),
            () -> assertTrue(closed.getError().getMessage().contains("his command"), closed.getError().getMessage()),
            () -> assertEquals(SprintFinding.State.OPEN, only().state()),
            () -> assertEquals(1, only().history().size()));
    }

    @Test
    @DisplayName("the new actions are in the tool's published action list and its description's ACTIONS line, with their schema properties")
    void theActionsArePublished() {
        Map<String, Object> properties = (Map<String, Object>) tool.getInputSchema().get("properties");
        List<String> actions = (List<String>) ((Map<String, Object>) properties.get("action")).get("enum");

        assertAll(
            () -> assertTrue(actions.containsAll(List.of("finding_enter", "finding_built", "finding_seen_live", "finding_close")), String.valueOf(actions)),
            () -> assertTrue(tool.getDescription().contains("order_done, showstopper, finding_enter, finding_built, sign_off_typed."), "the ACTIONS line"),
            () -> assertTrue(tool.getDescription().contains("- finding_enter"), "a paragraph of the description"),
            () -> assertTrue(tool.getDescription().contains("- finding_built"), "a paragraph of the description"),
            () -> assertTrue(properties.keySet().containsAll(List.of("findingId", "sourceSeat", "sourceKind", "findingText", "planId", "checkStep")),
                String.valueOf(properties.keySet())));
    }

    @Test
    @DisplayName("a finding entered with finding_enter under a stage that stage_add entered is in the saved record file under sprints[0].findings with that stage as its home")
    void aFindingUnderANewFixStageIsInTheFile() throws IOException {
        ObjectNode stage = JSON.createObjectNode().put("action", "stage_add").put("sprint", "28i").put("id", "F1").put("title", "fix the button")
            .put("origin", "finding f1").put("releaseAdvice", "no").put("fix", true);
        ToolResponse added = call(stage);

        ToolResponse answer = call(entering("F1"));

        JsonNode findings = JSON.readTree(Files.readAllBytes(controlFile())).path("sprints").get(0).path("findings");
        assertAll(
            () -> assertTrue(added.isSuccess(), String.valueOf(added.getError())),
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals(1, findings.size()),
            () -> assertEquals("F1", findings.get(0).path("home").asText()),
            () -> assertEquals("f1", findings.get(0).path("id").asText()));
    }
}
