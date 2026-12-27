package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28i S2 2.2: his two commands on findings, finding_seen_live and finding_close, and closing a finding on his word. */
class ProjectRecordFindingCommandsTest {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Sprint sprint;

    @BeforeEach
    void aRecordWithASprintOfOneStage() throws IOException {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(record, folder.resolve("project-control.json"));
        sprint = record.addSprint("28i");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
    }

    private void entered() {
        assertTrue(record.enterFinding(Channel.BRAIN, "28i", "S1", "tester", "audit", "the button does nothing").applied());
    }

    private void built() {
        entered();
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("scope", "main");
        assertTrue(record.findingBuilt("28i", "f1", new GateOutcome("compile_workspace", arguments, 0, true, null)).applied());
    }

    private JsonNode asked(Channel from, String name, String words) {
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", "28i").put("finding", "f1").put("words", words);
        return record.command(from, name, arguments);
    }

    private SprintFinding only() {
        return sprint.findings().get(0);
    }

    private long timesInHistory(String name) {
        return record.history().stream().filter(entry -> entry.name().equals(name)).count();
    }

    @Test
    @DisplayName("finding_seen_live from him on a BUILT finding answers ok and the finding is SEEN_LIVE")
    void heSeesABuiltFindingLive() {
        built();

        JsonNode answer = asked(Channel.HOST, "finding_seen_live", "I saw it work");

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(SprintFinding.State.SEEN_LIVE, only().state()));
    }

    @Test
    @DisplayName("finding_seen_live from a hired agent is refused naming that it is his command, and the finding stays BUILT")
    void aHireCannotGiveHisCommand() {
        built();

        JsonNode answer = asked(Channel.BRAIN, "finding_seen_live", "I saw it work");

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean()),
            () -> assertTrue(answer.path("refused").asText().contains("his command"), answer.toString()),
            () -> assertEquals(SprintFinding.State.BUILT, only().state()));
    }

    @Test
    @DisplayName("finding_seen_live on an OPEN finding is refused")
    void anOpenFindingIsNotSeenLive() {
        entered();

        JsonNode answer = asked(Channel.HOST, "finding_seen_live", "I saw it work");

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean()),
            () -> assertEquals(SprintFinding.State.OPEN, only().state()));
    }

    @Test
    @DisplayName("finding_close from him on an OPEN finding sets SEEN_LIVE with the history row closedOnHisWord and his words")
    void heClosesAnOpenFinding() {
        entered();

        JsonNode answer = asked(Channel.HOST, "finding_close", "not worth a fix");

        SprintFinding.Row row = only().history().get(only().history().size() - 1);
        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(SprintFinding.State.SEEN_LIVE, only().state()),
            () -> assertEquals("closedOnHisWord", row.what()),
            () -> assertEquals("HOST", row.by()),
            () -> assertEquals("not worth a fix", row.words()));
    }

    @Test
    @DisplayName("finding_close from him on a BUILT finding sets SEEN_LIVE")
    void heClosesABuiltFinding() {
        built();

        JsonNode answer = asked(Channel.HOST, "finding_close", "enough");

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(SprintFinding.State.SEEN_LIVE, only().state()));
    }

    @Test
    @DisplayName("finding_close from a hired agent is refused and the finding stays OPEN")
    void aHireCannotCloseAFinding() {
        entered();

        JsonNode answer = asked(Channel.BRAIN, "finding_close", "enough");
        Answer direct = record.findingClosedOnHisWord(Channel.BRAIN, "28i", "f1", "enough");

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean()),
            () -> assertFalse(direct.applied()),
            () -> assertEquals(SprintFinding.State.OPEN, only().state()));
    }

    @Test
    @DisplayName("finding_close with blank words is refused")
    void blankWordsAreRefused() {
        entered();

        JsonNode answer = asked(Channel.HOST, "finding_close", "  ");

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean()),
            () -> assertEquals(SprintFinding.State.OPEN, only().state()));
    }

    @Test
    @DisplayName("finding_close on a SEEN_LIVE finding is refused")
    void aSeenLiveFindingIsNotClosedAgain() {
        built();
        assertTrue(record.findingSeenLive(Channel.HOST, "28i", "f1", "I saw it").applied());

        JsonNode answer = asked(Channel.HOST, "finding_close", "again");

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean()),
            () -> assertEquals(SprintFinding.State.SEEN_LIVE, only().state()),
            () -> assertEquals(3, only().history().size()));
    }

    @Test
    @DisplayName("each successful command appears once in the history by its name")
    void eachSuccessfulCommandIsRecordedOnce() {
        built();
        asked(Channel.HOST, "finding_seen_live", "I saw it work");
        assertTrue(record.enterFinding(Channel.BRAIN, "28i", "S1", "tester", "audit", "a second one").applied());
        ObjectNode second = PlanLedger.JSON.createObjectNode().put("sprint", "28i").put("finding", "f2").put("words", "enough");
        assertTrue(record.command(Channel.HOST, "finding_close", second).path("ok").asBoolean());
        asked(Channel.BRAIN, "finding_close", "refused, so not recorded");

        assertAll(
            () -> assertEquals(1, timesInHistory("finding_seen_live")),
            () -> assertEquals(1, timesInHistory("finding_close")));
    }
}
