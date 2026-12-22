package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Wait;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28i S2 2.1: a BUILT finding waits for him to see it live: the sprint holds it among its waits and the snapshot draws it as a seeLive row. */
class SprintFindingWaitsTest {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Sprint sprint;

    @BeforeEach
    void aRecordKeptInAFileWithAFixedClock() throws IOException {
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

    private List<Wait> seeLiveWaits() {
        return sprint.waits().stream().filter(wait -> wait.kind() == Wait.Kind.SEE_LIVE).toList();
    }

    private List<JsonNode> seeLiveRows() {
        List<JsonNode> rows = new ArrayList<>();
        for (JsonNode row : ProjectSnapshot.of(record).path("waitingForYou")) {
            if ("seeLive".equals(row.path("kind").asText())) {
                rows.add(row);
            }
        }
        return rows;
    }

    @Test
    @DisplayName("a BUILT finding gives one wait of kind SEE_LIVE with its sentence and one waitingForYou row of kind seeLive with sprint, stage, finding and text")
    void aBuiltFindingWaitsForHim() {
        entered("S1", "the button does nothing");
        built("f1");

        List<Wait> waits = seeLiveWaits();
        List<JsonNode> rows = seeLiveRows();
        assertAll(
            () -> assertEquals(1, waits.size()),
            () -> assertEquals("finding f1 is built and waits for you to see it live: the button does nothing", waits.get(0).sentence()),
            () -> assertEquals(1, rows.size()),
            () -> assertEquals("28i", rows.get(0).path("sprint").asText()),
            () -> assertEquals("S1", rows.get(0).path("stage").asText()),
            () -> assertEquals("f1", rows.get(0).path("finding").asText()),
            () -> assertEquals("the button does nothing", rows.get(0).path("text").asText()));
    }

    @Test
    @DisplayName("an OPEN finding gives no wait and no row")
    void anOpenFindingDoesNotWait() {
        entered("S1", "one");

        assertAll(
            () -> assertTrue(seeLiveWaits().isEmpty()),
            () -> assertTrue(seeLiveRows().isEmpty()));
    }

    @Test
    @DisplayName("a SEEN_LIVE finding gives no wait and no row")
    void aSeenLiveFindingDoesNotWait() {
        entered("S1", "one");
        built("f1");
        assertTrue(record.findingSeenLive(Channel.HOST, "28i", "f1", "I saw it work").applied());

        assertAll(
            () -> assertTrue(seeLiveWaits().isEmpty()),
            () -> assertTrue(seeLiveRows().isEmpty()));
    }

    @Test
    @DisplayName("two BUILT findings give two waits and two rows in the order entered")
    void twoBuiltFindingsGiveTwoRowsInOrder() {
        entered("S2", "second stage finding");
        entered("S1", "first stage finding");
        built("f2");
        built("f1");

        List<JsonNode> rows = seeLiveRows();
        assertAll(
            () -> assertEquals(2, seeLiveWaits().size()),
            () -> assertEquals(2, rows.size()),
            () -> assertEquals("f1", rows.get(0).path("finding").asText()),
            () -> assertEquals("S2", rows.get(0).path("stage").asText()),
            () -> assertEquals("f2", rows.get(1).path("finding").asText()),
            () -> assertEquals("S1", rows.get(1).path("stage").asText()));
    }

    @Test
    @DisplayName("a BUILT finding in a sprint that is then closed gives no SEE_LIVE wait, no waitsForHim sentence and no seeLive row")
    void aClosedSprintWaitsForNobody() {
        entered("S1", "the button does nothing");
        built("f1");
        assertEquals(1, seeLiveWaits().size());
        assertTrue(record.closeSprint(Channel.HOST, "28i").applied());

        assertAll(
            () -> assertTrue(seeLiveWaits().isEmpty()),
            () -> assertTrue(sprint.waitsForHim().isEmpty(), "waitsForHim: " + sprint.waitsForHim()),
            () -> assertTrue(seeLiveRows().isEmpty()));
    }

    @Test
    @DisplayName("a snapshot of a record with no finding, and one with only an OPEN finding, hold the same waitingForYou rows")
    void noFindingChangesNothing() {
        JsonNode without = ProjectSnapshot.of(record).path("waitingForYou").deepCopy();
        entered("S1", "one");

        JsonNode withOpen = ProjectSnapshot.of(record).path("waitingForYou");

        assertEquals(without, withOpen);
    }
}
