package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28i S2 2.2: the snapshot's stage rows carry the findings whose home they are, in the order entered, and a bar of findings done and homed. */
class ProjectSnapshotFindingTest {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Sprint sprint;

    @BeforeEach
    void aRecordKeptInAFileWithAFixedClock() throws java.io.IOException {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(record, folder.resolve("project-control.json"));
        sprint = record.addSprint("28i");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
    }

    private void entered(String stage, String text) {
        assertTrue(record.enterFinding(Channel.BRAIN, "28i", stage, "tester", "audit", text).applied());
    }

    private void built(String id) {
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("scope", "main");
        assertTrue(record.findingBuilt("28i", id, new GateOutcome("compile_workspace", arguments, 0, true, null)).applied());
    }

    private JsonNode stageRow(String stage) {
        for (JsonNode row : ProjectSnapshot.of(record).path("sprints").get(0).path("stages")) {
            if (stage.equals(row.path("id").asText())) {
                return row;
            }
        }
        throw new AssertionError("no stage row " + stage);
    }

    @Test
    @DisplayName("a stage with one OPEN and one SEEN_LIVE finding shows two rows in the order entered with id, source, text, state and enteredAt, and findingsBar done 1 of homed 2")
    void aStageShowsItsFindingsAndTheirBar() {
        entered("S1", "the button does nothing");
        entered("S1", "the label is wrong");
        built("f2");
        assertTrue(record.findingSeenLive(Channel.HOST, "28i", "f2", "I saw it work").applied());

        JsonNode stage = stageRow("S1");
        JsonNode findings = stage.path("recordFindings");
        assertAll(
            () -> assertEquals(2, findings.size()),
            () -> assertEquals("f1", findings.get(0).path("id").asText()),
            () -> assertEquals("tester", findings.get(0).path("sourceSeat").asText()),
            () -> assertEquals("audit", findings.get(0).path("sourceKind").asText()),
            () -> assertEquals("the button does nothing", findings.get(0).path("text").asText()),
            () -> assertEquals("OPEN", findings.get(0).path("state").asText()),
            () -> assertEquals(NOW.toString(), findings.get(0).path("enteredAt").asText()),
            () -> assertEquals("f2", findings.get(1).path("id").asText()),
            () -> assertEquals("SEEN_LIVE", findings.get(1).path("state").asText()),
            () -> assertEquals(1, stage.path("findingsBar").path("done").asInt()),
            () -> assertEquals(2, stage.path("findingsBar").path("homed").asInt()));
    }

    @Test
    @DisplayName("a finding under another stage of the sprint does not appear under this stage")
    void aFindingOfAnotherStageDoesNotAppear() {
        entered("S2", "belongs to the second");

        JsonNode first = stageRow("S1");
        JsonNode second = stageRow("S2");
        assertAll(
            () -> assertEquals(0, first.path("recordFindings").size()),
            () -> assertEquals(0, first.path("findingsBar").path("homed").asInt()),
            () -> assertEquals(1, second.path("recordFindings").size()),
            () -> assertEquals("belongs to the second", second.path("recordFindings").get(0).path("text").asText()));
    }

    @Test
    @DisplayName("a stage with no finding shows an empty recordFindings array and findingsBar done 0 of homed 0")
    void aStageWithNoFindingShowsAnEmptyArray() {
        JsonNode stage = stageRow("S1");

        assertAll(
            () -> assertTrue(stage.path("recordFindings").isArray(), String.valueOf(stage.path("recordFindings"))),
            () -> assertEquals(0, stage.path("recordFindings").size()),
            () -> assertTrue(stage.path("findingsBar").isObject(), String.valueOf(stage.path("findingsBar"))),
            () -> assertEquals(0, stage.path("findingsBar").path("done").asInt()),
            () -> assertEquals(0, stage.path("findingsBar").path("homed").asInt()));
    }

    @Test
    @DisplayName("the stage's bar passed and entered are the same with and without findings")
    void theBarIsNotCountingFindings() {
        JsonNode before = stageRow("S1").path("bar").deepCopy();
        entered("S1", "one");
        entered("S1", "two");
        built("f1");

        JsonNode after = stageRow("S1").path("bar");
        assertAll(
            () -> assertTrue(before.has("passed") && before.has("entered"), String.valueOf(before)),
            () -> assertEquals(before.path("passed").asInt(), after.path("passed").asInt()),
            () -> assertEquals(before.path("entered").asInt(), after.path("entered").asInt()));
    }

    @Test
    @DisplayName("the snapshot's FORMAT is still 2")
    void theFormatIsStill2() {
        assertAll(
            () -> assertEquals(2, ProjectSnapshot.FORMAT),
            () -> assertEquals(2, ProjectSnapshot.of(record).path("format").asInt()));
    }

    @Test
    @DisplayName("a stage entered with the tool's stage_add and a finding entered under it with finding_enter show in the snapshot of the same record")
    void aFindingUnderAStageAddedByTheToolShows() {
        ProjectTool tool = new ProjectTool(() -> null, null, record);
        ObjectNode stage = PlanLedger.JSON.createObjectNode().put("action", "stage_add").put("sprint", "28i").put("id", "F1")
            .put("title", "fix the button").put("origin", "finding f1").put("releaseAdvice", "no").put("fix", true);
        ObjectNode finding = PlanLedger.JSON.createObjectNode().put("action", "finding_enter").put("sprint", "28i").put("stage", "F1")
            .put("sourceSeat", "tester").put("sourceKind", "audit").put("findingText", "the button does nothing");

        boolean stageAdded = tool.execute(stage).isSuccess();
        boolean findingEntered = tool.execute(finding).isSuccess();

        JsonNode row = stageRow("F1");
        assertAll(
            () -> assertTrue(stageAdded),
            () -> assertTrue(findingEntered),
            () -> assertEquals(1, row.path("recordFindings").size()),
            () -> assertEquals("the button does nothing", row.path("recordFindings").get(0).path("text").asText()),
            () -> assertEquals("OPEN", row.path("recordFindings").get(0).path("state").asText()),
            () -> assertEquals(1, row.path("findingsBar").path("homed").asInt()));
    }
}
