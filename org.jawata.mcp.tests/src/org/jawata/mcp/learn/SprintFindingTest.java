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

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i S2 2.1: a finding is entered into a sprint under a stage of it, is BUILT only when the engine saw a clean check run for it, and is SEEN_LIVE
 * only on his word.
 */
class SprintFindingTest {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Sprint sprint;

    @BeforeEach
    void aRecordWithASprintOfTwoStages() throws IOException {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(record, folder.resolve("project-control.json"));
        sprint = record.addSprint("28i");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
    }

    private static GateOutcome check(String tool, long errors, boolean succeeded) {
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("scope", "main");
        return new GateOutcome(tool, arguments, errors, succeeded, succeeded ? null : "the tool refused");
    }

    private Answer entered(String text) {
        return record.enterFinding(Channel.BRAIN, "28i", "S1", "tester", "audit", text);
    }

    private SprintFinding only() {
        return sprint.findings().get(0);
    }

    @Test
    @DisplayName("a finding entered under a stage of the sprint is f1, OPEN, with its source seat, source kind, text and home")
    void aFindingEntersAsF1Open() {
        Answer answer = entered("the button does nothing");

        SprintFinding finding = only();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(1, sprint.findings().size()),
            () -> assertEquals("f1", finding.id()),
            () -> assertEquals(SprintFinding.State.OPEN, finding.state()),
            () -> assertEquals("tester", finding.sourceSeat()),
            () -> assertEquals("audit", finding.sourceKind()),
            () -> assertEquals("the button does nothing", finding.text()),
            () -> assertEquals("S1", finding.home()),
            () -> assertEquals(NOW, finding.enteredAt()));
    }

    @Test
    @DisplayName("a second finding gets the id f2")
    void aSecondFindingIsF2() {
        entered("one");
        Answer second = record.enterFinding(Channel.BRAIN, "28i", "S2", "tester", "audit", "two");

        assertAll(
            () -> assertTrue(second.applied(), second.reason()),
            () -> assertEquals(2, sprint.findings().size()),
            () -> assertEquals("f2", sprint.findings().get(1).id()),
            () -> assertEquals("S2", sprint.findings().get(1).home()));
    }

    @Test
    @DisplayName("a finding entered under a stage the sprint does not hold is refused and the sprint holds no finding")
    void aStageTheSprintDoesNotHoldIsRefused() {
        Answer answer = record.enterFinding(Channel.BRAIN, "28i", "S9", "tester", "audit", "lost");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertFalse(answer.reason().isBlank()),
            () -> assertTrue(sprint.findings().isEmpty()));
    }

    @Test
    @DisplayName("a finding with a blank text, a blank source seat or a blank source kind is refused")
    void aBlankPartIsRefused() {
        Answer noText = record.enterFinding(Channel.BRAIN, "28i", "S1", "tester", "audit", " ");
        Answer noSeat = record.enterFinding(Channel.BRAIN, "28i", "S1", "", "audit", "text");
        Answer noKind = record.enterFinding(Channel.BRAIN, "28i", "S1", "tester", "  ", "text");

        assertAll(
            () -> assertFalse(noText.applied()),
            () -> assertFalse(noSeat.applied()),
            () -> assertFalse(noKind.applied()),
            () -> assertTrue(sprint.findings().isEmpty()));
    }

    @Test
    @DisplayName("a succeeded gate outcome of zero errors sets the finding BUILT, and the history row names the outcome's tool")
    void aCleanCheckBuildsTheFinding() {
        entered("one");

        Answer answer = record.findingBuilt("28i", "f1", check("compile_workspace", 0, true));

        SprintFinding finding = only();
        SprintFinding.Row row = finding.history().get(finding.history().size() - 1);
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(SprintFinding.State.BUILT, finding.state()),
            () -> assertEquals("built", row.what()),
            () -> assertTrue(row.words().contains("compile_workspace"), row.words()));
    }

    @Test
    @DisplayName("a null outcome, an outcome that did not succeed and an outcome of one error are each refused and the finding stays OPEN")
    void noCleanCheckNoBuilt() {
        entered("one");

        Answer none = record.findingBuilt("28i", "f1", null);
        Answer unanswered = record.findingBuilt("28i", "f1", check("compile_workspace", 0, false));
        Answer oneError = record.findingBuilt("28i", "f1", check("compile_workspace", 1, true));

        assertAll(
            () -> assertFalse(none.applied()),
            () -> assertFalse(unanswered.applied()),
            () -> assertFalse(oneError.applied()),
            () -> assertEquals(SprintFinding.State.OPEN, only().state()));
    }

    @Test
    @DisplayName("a finding that is already BUILT is not built again")
    void builtOnlyOnce() {
        entered("one");
        record.findingBuilt("28i", "f1", check("compile_workspace", 0, true));

        Answer again = record.findingBuilt("28i", "f1", check("run_tests", 0, true));

        assertAll(
            () -> assertFalse(again.applied()),
            () -> assertEquals(SprintFinding.State.BUILT, only().state()));
    }

    @Test
    @DisplayName("seen live from a hired agent on a BUILT finding is refused, naming that only he sees a finding live, and the finding stays BUILT")
    void aHireCannotSeeALiveFinding() {
        entered("one");
        record.findingBuilt("28i", "f1", check("compile_workspace", 0, true));

        Answer answer = record.findingSeenLive(Channel.BRAIN, "28i", "f1", "looks fine to me");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertTrue(answer.reason().contains("only he"), answer.reason()),
            () -> assertEquals(SprintFinding.State.BUILT, only().state()));
    }

    @Test
    @DisplayName("seen live from him on an OPEN finding is refused")
    void anOpenFindingIsNotSeenLive() {
        entered("one");

        Answer answer = record.findingSeenLive(Channel.HOST, "28i", "f1", "I saw it");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(SprintFinding.State.OPEN, only().state()));
    }

    @Test
    @DisplayName("seen live from him with words on a BUILT finding sets SEEN_LIVE")
    void heSeesABuiltFindingLive() {
        entered("one");
        record.findingBuilt("28i", "f1", check("compile_workspace", 0, true));

        Answer answer = record.findingSeenLive(Channel.HOST, "28i", "f1", "I saw it work");

        SprintFinding finding = only();
        SprintFinding.Row row = finding.history().get(finding.history().size() - 1);
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(SprintFinding.State.SEEN_LIVE, finding.state()),
            () -> assertEquals("seenLive", row.what()),
            () -> assertEquals("I saw it work", row.words()));
    }

    @Test
    @DisplayName("seen live from him with blank words is refused")
    void blankWordsAreRefused() {
        entered("one");
        record.findingBuilt("28i", "f1", check("compile_workspace", 0, true));

        Answer answer = record.findingSeenLive(Channel.HOST, "28i", "f1", "   ");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(SprintFinding.State.BUILT, only().state()));
    }
}
