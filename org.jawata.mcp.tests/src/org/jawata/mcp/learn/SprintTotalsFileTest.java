package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28i R1.1 C2c G6 (design 5.4): what a sprint keeps of its rows' totals is written in the record's file under the sprint key {@code totals} and read back. */
class SprintTotalsFileTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-12-20T10:15:30Z");
    private static final Instant T1 = Instant.parse("2026-12-22T09:00:00Z");

    @TempDir
    Path folder;

    private Path controlFile() {
        return folder.resolve("project-control.json");
    }

    /** A record kept in the control file whose clock stands at {@code at}. */
    private static ProjectRecord kept(Path file, Instant at) {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(at, ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(record, file);
        return record;
    }

    /** Sprint 28p of the record with the deliverable D, whose stage S1 holds one plan of 3 checks, 2 of them passed; saved. */
    private void sprintWithPlan(ProjectRecord record) {
        Sprint sprint = record.addSprint("28p");
        sprint.holdDeliverables(List.of("D"));
        ApprovedPlan.heldBy(sprint, folder);
        sprint.addStage("S1", "", "stage S1", "from the plan", "", false, "");
        sprint.placeStage("S1", null, "D", null);
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < 3; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("plan", "", chain);
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        record.attach(plan, "28p", "S1");
        record.run(Channel.HOST);
    }

    private static JsonNode rowOf(ProjectRecord record, String kind, String name) {
        for (JsonNode sprint : ProjectSnapshot.of(record).get("sprints")) {
            if ("28p".equals(sprint.get("name").asText())) {
                if (kind.equals("whole")) {
                    return sprint.get("whole");
                }
                for (JsonNode row : sprint.get("progress")) {
                    if (kind.equals(row.get("row").asText()) && name.equals(row.get("name").asText())) {
                        return row;
                    }
                }
            }
        }
        throw new AssertionError("no row " + kind + " " + name);
    }

    private JsonNode stored() throws IOException {
        return JSON.readTree(Files.readAllBytes(controlFile()));
    }

    @Test
    @DisplayName("(1) a record with kept totals is restored from its file with the same changedAt, changedBy and said on the row of D and on the whole")
    void keptTotalsSurviveARestart() {
        sprintWithPlan(kept(controlFile(), T0));

        ProjectRecord restored = kept(controlFile(), T1);

        JsonNode row = rowOf(restored, "deliverable", "D");
        JsonNode whole = rowOf(restored, "whole", "");
        assertAll(
            () -> assertEquals(3, row.get("changedBy").asInt(), row.toString()),
            () -> assertEquals(T0.toString(), row.get("changedAt").asText(), row.toString()),
            () -> assertEquals("2 of 3 steps; 3 added on 2026-12-20", row.get("said").asText(), row.toString()),
            () -> assertEquals(3, whole.get("changedBy").asInt(), whole.toString()),
            () -> assertEquals(T0.toString(), whole.get("changedAt").asText(), whole.toString()),
            () -> assertEquals("2 of 3 steps; 3 added on 2026-12-20", whole.get("said").asText(), whole.toString()));
    }

    @Test
    @DisplayName("(2) a file with no totals key restores without error and the sprint keeps no totals")
    void aFileWithNoTotalsRestoresEmpty() throws IOException {
        sprintWithPlan(kept(controlFile(), T0));
        JsonNode root = stored();
        for (JsonNode sprint : root.path("sprints")) {
            ((ObjectNode) sprint).remove("totals");
        }
        Files.write(controlFile(), JSON.writeValueAsBytes(root));

        ProjectRecord restored = kept(controlFile(), T1);

        Sprint sprint = restored.sprint("28p").orElseThrow();
        assertEquals(java.util.Map.of(), sprint.totals());
    }

    @Test
    @DisplayName("(3) the file written holds the sprint key totals with the row keys deliverable:D and whole, each with total, changedAt and by")
    void theFileHoldsTheTotals() throws IOException {
        sprintWithPlan(kept(controlFile(), T0));

        JsonNode totals = stored().path("sprints").get(0).path("totals");

        assertTrue(totals.isObject(), "the sprint holds the key totals: " + stored().path("sprints").get(0));
        JsonNode row = totals.path("deliverable:D");
        JsonNode whole = totals.path("whole");
        assertAll(
            () -> assertEquals(3, row.path("total").asInt(), row.toString()),
            () -> assertEquals(T0.toString(), row.path("changedAt").asText(), row.toString()),
            () -> assertEquals(3, row.path("by").asInt(), row.toString()),
            () -> assertEquals(3, whole.path("total").asInt(), whole.toString()),
            () -> assertEquals(T0.toString(), whole.path("changedAt").asText(), whole.toString()),
            () -> assertEquals(3, whole.path("by").asInt(), whole.toString()));
    }

    @Test
    @DisplayName("(4) a hand edit of the file, the stored total of the row of D, is noted at the next save: changedBy is the difference and one steps_changed entry is added")
    void aHandEditIsNotedAtTheNextSave() throws IOException {
        sprintWithPlan(kept(controlFile(), T0));
        JsonNode root = stored();
        JsonNode rowOfD = root.path("sprints").get(0).path("totals").path("deliverable:D");
        assertNotNull(rowOfD.get("total"), "the file holds the stored total of D: " + root.path("sprints").get(0));
        ((ObjectNode) rowOfD).put("total", 1);
        Files.write(controlFile(), JSON.writeValueAsBytes(root));
        ProjectRecord restored = kept(controlFile(), T1);
        List<CommandEntry> before = restored.history().stream().filter(entry -> entry.name().equals("steps_changed")).toList();

        assertTrue(restored.run(Channel.HOST).applied());

        List<CommandEntry> after = restored.history().stream().filter(entry -> entry.name().equals("steps_changed")).toList();
        JsonNode row = rowOf(restored, "deliverable", "D");
        assertAll(
            () -> assertEquals(before.size() + 1, after.size(), after.toString()),
            () -> assertEquals("deliverable:D", after.get(after.size() - 1).arguments().get("row").asText()),
            () -> assertEquals(1, after.get(after.size() - 1).arguments().get("from").asInt()),
            () -> assertEquals(3, after.get(after.size() - 1).arguments().get("to").asInt()),
            () -> assertEquals(2, row.get("changedBy").asInt(), row.toString()),
            () -> assertEquals(T1.toString(), row.get("changedAt").asText(), row.toString()),
            () -> assertEquals("2 of 3 steps; 2 added on 2026-12-22", row.get("said").asText(), row.toString()));
    }
}
