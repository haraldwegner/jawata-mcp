package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 28h-bugfixes Phase 2a_2 P2: what a main agent that cannot reload its own session is given of the conversation, within the budget. */
class HandoverTest {

    private static AgentRecorder.Turn turn(String his, String agent) {
        return new AgentRecorder.Turn(List.of(his), List.of(agent), List.of());
    }

    @Test
    @DisplayName("2a_2 P2 (b2): many small turns are given newest first up to the budget, cut on a turn boundary, in their order; nothing is clipped")
    void aTailOfSmallTurnsStopsAtTheBudgetOnATurnBoundary() {
        List<AgentRecorder.Turn> turns = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            turns.add(turn("question " + i + " " + "x".repeat(80), "answer " + i + " " + "y".repeat(80)));
        }
        Handover.Recent recent = Handover.recent(turns, 2_000);

        assertAll(
            () -> assertTrue(recent.text().length() <= 2_000, "the text is over the budget: " + recent.text().length()),
            () -> assertTrue(recent.text().contains("question 50"), "the newest turn is not given"),
            () -> assertFalse(recent.text().contains("question 1 "), "the oldest turn was given although the budget is full"),
            () -> assertTrue(recent.text().indexOf("question 49") < recent.text().indexOf("question 50"), "the turns are not in their order"),
            () -> assertTrue(recent.text().startsWith("The person: question "), "the text does not start on a turn boundary"),
            () -> assertEquals(50, recent.total()),
            () -> assertTrue(recent.given() > 0 && recent.given() < 50),
            () -> assertFalse(recent.clipped()));
    }

    @Test
    @DisplayName("2a_2 P2 (b2): one turn larger than the budget is clipped, and the handover says so")
    void anOversizedTurnIsClippedAndSaid() {
        Handover.Recent recent = Handover.recent(List.of(turn("a short question", "z".repeat(10_000))), 2_000);

        assertAll(
            () -> assertTrue(recent.clipped(), "THE CLAIM: the oversized turn was not marked clipped"),
            () -> assertTrue(recent.text().length() <= 2_000, "the clipped turn is over the budget: " + recent.text().length()),
            () -> assertTrue(recent.text().contains("a short question")),
            () -> assertEquals(1, recent.given()));
    }

    @Test
    @DisplayName("2a_2 P3 (b): turns left out of the handover come with their summary, or with the word that no summary of them was made")
    void leftOutTurnsComeWithASummaryOrTheWordThatNoneWasMade() {
        List<AgentRecorder.Turn> turns = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            turns.add(turn("question " + i + " " + "x".repeat(80), "answer " + i + " " + "y".repeat(80)));
        }
        Handover.Recent recent = Handover.recent(turns, 2_000);
        int older = recent.total() - recent.given();

        assertAll(
            () -> assertTrue(Handover.note(Handover.Case.GIVEN, recent, "").contains("The " + older + " earlier turn(s) of this conversation are not given here, and no summary"),
                "THE CLAIM: the left-out turns were not said"),
            () -> assertTrue(Handover.note(Handover.Case.GIVEN, recent, "they spoke of the stream").contains("A summary of the conversation before these turns:\nthey spoke of the stream")),
            () -> assertFalse(Handover.note(Handover.Case.GIVEN, Handover.recent(turns.subList(0, 2), 2_000), "").contains("no summary"),
                "CONTROL: a conversation given whole needs no summary and says nothing of one"));
    }

    @Test
    @DisplayName("2a_2 P2: the agent's first prompt says which of the three cases it got, and for a failed reload that the reload failed")
    void theOpeningSaysWhichCase() {
        Handover.Recent recent = Handover.recent(List.of(turn("hello", "hi")), Handover.BUDGET);

        assertAll(
            () -> assertTrue(Handover.note(Handover.Case.RELOADED, recent, "").contains("your own earlier session of this conversation was reloaded")),
            () -> assertTrue(Handover.note(Handover.Case.RELOADED_AFTER_DETOUR, recent, "").contains("reloaded, and since it the conversation went on with another")),
            () -> assertTrue(Handover.note(Handover.Case.GIVEN, recent, "").contains("was not reloaded")),
            () -> assertTrue(Handover.note(Handover.Case.RELOAD_FAILED, recent, "").contains("the reload of your earlier session failed")),
            () -> assertTrue(Handover.note(Handover.Case.GIVEN, recent, "").contains("The person: hello")));
    }
}
