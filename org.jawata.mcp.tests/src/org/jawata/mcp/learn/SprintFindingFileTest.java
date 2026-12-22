package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28i S2 2.1: what a sprint holds of its findings is written in the record's file under the sprint key {@code findings} and read back. */
class SprintFindingFileTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-12-22T10:15:30Z");
    private static final Instant T1 = Instant.parse("2026-12-23T09:00:00Z");

    @TempDir
    Path folder;

    private Path controlFile() {
        return folder.resolve("project-control.json");
    }

    /** A record kept in the control file whose clock stands at {@code at}; it restores whatever the file already holds. */
    private static ProjectRecord kept(Path file, Instant at) {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(at, ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(record, file);
        return record;
    }

    private static Sprint sprintWithStages(ProjectRecord record) {
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
        return sprint;
    }

    private JsonNode stored() throws IOException {
        return JSON.readTree(Files.readAllBytes(controlFile()));
    }

    private static GateOutcome cleanCompile() {
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("scope", "main");
        return new GateOutcome("compile_workspace", arguments, 0, true, null);
    }

    @Test
    @DisplayName("a record with one BUILT finding is restored from its file with an equal finding, the same state and the same history")
    void aBuiltFindingSurvivesARestart() throws IOException {
        ProjectRecord record = kept(controlFile(), T0);
        Sprint sprint = sprintWithStages(record);
        record.enterFinding(Channel.BRAIN, "28i", "S1", "tester", "audit", "the button does nothing");
        assertTrue(record.findingBuilt("28i", "f1", cleanCompile()).applied());

        ProjectRecord restored = kept(controlFile(), T1);

        Sprint back = restored.sprint("28i").orElseThrow();
        assertAll(
            () -> assertEquals(1, back.findings().size()),
            () -> assertEquals(sprint.findings(), back.findings()),
            () -> assertEquals(SprintFinding.State.BUILT, back.findings().get(0).state()),
            () -> assertEquals(2, back.findings().get(0).history().size()),
            () -> assertEquals(sprint.findings().get(0).history(), back.findings().get(0).history()));
    }

    @Test
    @DisplayName("a file with no findings key restores a sprint with no finding and no error")
    void aFileWithNoFindingsKeyRestoresEmpty() throws IOException {
        ProjectRecord record = kept(controlFile(), T0);
        sprintWithStages(record);
        record.enterFinding(Channel.BRAIN, "28i", "S1", "tester", "audit", "one");
        JsonNode root = stored();
        for (JsonNode sprint : root.path("sprints")) {
            ((ObjectNode) sprint).remove("findings");
        }
        Files.write(controlFile(), JSON.writeValueAsBytes(root));

        ProjectRecord restored = kept(controlFile(), T1);

        assertAll(
            () -> assertNotNull(restored.sprint("28i").orElse(null), "the sprint is restored"),
            () -> assertTrue(restored.sprint("28i").orElseThrow().findings().isEmpty()));
    }

    @Test
    @DisplayName("a sprint with no finding writes no findings key")
    void noFindingNoKey() throws IOException {
        ProjectRecord record = kept(controlFile(), T0);
        sprintWithStages(record);
        record.addSprint("28j");

        JsonNode root = stored();

        assertAll(
            () -> assertEquals(2, root.path("sprints").size()),
            () -> assertFalse(root.path("sprints").get(0).has("findings")),
            () -> assertFalse(root.path("sprints").get(1).has("findings")));
    }

    @Test
    @DisplayName("a finding entered through enterFinding is in the saved file under sprints[0].findings with its home stage id")
    void anEnteredFindingIsInTheFile() throws IOException {
        ProjectRecord record = kept(controlFile(), T0);
        sprintWithStages(record);
        assertTrue(record.enterFinding(Channel.BRAIN, "28i", "S1", "tester", "audit", "the button does nothing").applied());

        JsonNode findings = stored().path("sprints").get(0).path("findings");

        assertAll(
            () -> assertEquals(1, findings.size()),
            () -> assertEquals("f1", findings.get(0).path("id").asText()),
            () -> assertEquals("S1", findings.get(0).path("home").asText()),
            () -> assertEquals("tester", findings.get(0).path("sourceSeat").asText()),
            () -> assertEquals("audit", findings.get(0).path("sourceKind").asText()),
            () -> assertEquals("the button does nothing", findings.get(0).path("text").asText()),
            () -> assertEquals("OPEN", findings.get(0).path("state").asText()),
            () -> assertEquals(T0.toString(), findings.get(0).path("enteredAt").asText()),
            () -> assertEquals(1, findings.get(0).path("history").size()));
    }
}
