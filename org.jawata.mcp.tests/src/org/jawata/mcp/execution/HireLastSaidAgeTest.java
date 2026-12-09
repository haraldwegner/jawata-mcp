package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h-bugfixes row 28hb-172: the facts of a running hire say how long ago its brain wrote the last sentence they show, in whole seconds
 * ({@code lastSaidSeconds}), so a person reading {@code lastSaid} can tell a sentence from a minute ago from one of this second. The age is
 * read at a chosen time with {@code factsAt}, and the text is placed at a chosen time with the two-argument {@code noteText}, so no test waits.
 */
class HireLastSaidAgeTest {

    private static final String LINE = "I read the failing test. Red as expected.\n";

    @Test
    @DisplayName("28hb-172: a hire that wrote a line at t0 answers lastSaidSeconds 12 when asked at t0 + 12 s, with that line's last sentence as lastSaid")
    void aLineWrittenTwelveSecondsAgoIsTwelveSecondsOld() {
        HireRegistry hires = HireRegistry.shared();
        long t0 = System.currentTimeMillis();
        Map<String, Object> facts;
        try (HireRegistry.Registration developer = hires.begin("developer", "28hb172 age", "", "28hb172-age-lead", Optional.empty())) {
            hires.planOpened("plan-28hb172-age");
            hires.noteText(LINE, t0);
            facts = hires.factsAt("plan-28hb172-age", t0 + 12_000).orElseThrow();
        }

        assertAll(
            () -> assertEquals("Red as expected.", facts.get("lastSaid"), "the last sentence is not the one written: " + facts),
            () -> assertTrue(facts.get("lastSaidSeconds") instanceof Number, "the last sentence came without its age: " + facts),
            () -> assertEquals(12L, ((Number) facts.get("lastSaidSeconds")).longValue(), "the age is not 12 seconds: " + facts));
    }

    @Test
    @DisplayName("28hb-172: the age moves with the clock: the same hire asked at t0 + 75 s answers 75, not the first answer")
    void theAgeMovesWithTheClock() {
        HireRegistry hires = HireRegistry.shared();
        long t0 = System.currentTimeMillis();
        Map<String, Object> early;
        Map<String, Object> late;
        try (HireRegistry.Registration developer = hires.begin("developer", "28hb172 moves", "", "28hb172-moves-lead", Optional.empty())) {
            hires.planOpened("plan-28hb172-moves");
            hires.noteText(LINE, t0);
            early = hires.factsAt("plan-28hb172-moves", t0 + 12_000).orElseThrow();
            late = hires.factsAt("plan-28hb172-moves", t0 + 75_000).orElseThrow();
        }

        assertAll(
            () -> assertEquals(12L, ((Number) early.get("lastSaidSeconds")).longValue(), "CONTROL: the first answer: " + early),
            () -> assertTrue(late.get("lastSaidSeconds") instanceof Number, "the later answer has no age: " + late),
            () -> assertEquals(75L, ((Number) late.get("lastSaidSeconds")).longValue(), "the age did not move with the clock: " + late));
    }

    @Test
    @DisplayName("28hb-172: a later line resets the age: a second line at t0 + 30 s, the hire asked at t0 + 40 s, answers 10")
    void aLaterLineResetsTheAge() {
        HireRegistry hires = HireRegistry.shared();
        long t0 = System.currentTimeMillis();
        Map<String, Object> facts;
        try (HireRegistry.Registration developer = hires.begin("developer", "28hb172 reset", "", "28hb172-reset-lead", Optional.empty())) {
            hires.planOpened("plan-28hb172-reset");
            hires.noteText("The first line.\n", t0);
            hires.noteText("The second line.\n", t0 + 30_000);
            facts = hires.factsAt("plan-28hb172-reset", t0 + 40_000).orElseThrow();
        }

        assertAll(
            () -> assertEquals("The second line.", facts.get("lastSaid"), "CONTROL: the last sentence is not the second line: " + facts),
            () -> assertTrue(facts.get("lastSaidSeconds") instanceof Number, "the last sentence came without its age: " + facts),
            () -> assertEquals(10L, ((Number) facts.get("lastSaidSeconds")).longValue(), "the second line did not reset the age: " + facts));
    }

    @Test
    @DisplayName("28hb-172: a hire that wrote nothing has neither lastSaid nor lastSaidSeconds")
    void aHireThatWroteNothingHasNoAge() {
        HireRegistry hires = HireRegistry.shared();
        long t0 = System.currentTimeMillis();
        Map<String, Object> facts;
        try (HireRegistry.Registration developer = hires.begin("developer", "28hb172 silent", "", "28hb172-silent-lead", Optional.empty())) {
            hires.planOpened("plan-28hb172-silent");
            facts = hires.factsAt("plan-28hb172-silent", t0 + 12_000).orElseThrow();
        }

        assertAll(
            () -> assertTrue(!facts.containsKey("lastSaid"), "a hire that wrote nothing shows a last sentence: " + facts),
            () -> assertTrue(!facts.containsKey("lastSaidSeconds"), "a hire that wrote nothing shows an age: " + facts));
    }

    @Test
    @DisplayName("28hb-172: a hire whose only text is a blank chunk has neither lastSaid nor lastSaidSeconds")
    void aHireWhoseOnlyTextIsBlankHasNoAge() {
        HireRegistry hires = HireRegistry.shared();
        long t0 = System.currentTimeMillis();
        Map<String, Object> facts;
        try (HireRegistry.Registration developer = hires.begin("developer", "28hb172 blank", "", "28hb172-blank-lead", Optional.empty())) {
            hires.planOpened("plan-28hb172-blank");
            hires.noteText("\n", t0);
            facts = hires.factsAt("plan-28hb172-blank", t0 + 12_000).orElseThrow();
        }

        assertAll(
            () -> assertTrue(!facts.containsKey("lastSaid"), "a blank chunk shows a last sentence: " + facts),
            () -> assertTrue(!facts.containsKey("lastSaidSeconds"), "a blank chunk shows an age: " + facts));
    }

    @Test
    @DisplayName("28hb-172: a blank chunk written after a sentence leaves the age running: sentence at t0, blank at t0 + 20 s, asked at t0 + 25 s answers 25")
    void aBlankChunkAfterASentenceDoesNotMoveItsTime() {
        HireRegistry hires = HireRegistry.shared();
        long t0 = System.currentTimeMillis();
        Map<String, Object> facts;
        try (HireRegistry.Registration developer = hires.begin("developer", "28hb172 blank after", "", "28hb172-blankafter-lead", Optional.empty())) {
            hires.planOpened("plan-28hb172-blankafter");
            hires.noteText(LINE, t0);
            hires.noteText("\n", t0 + 20_000);
            facts = hires.factsAt("plan-28hb172-blankafter", t0 + 25_000).orElseThrow();
        }

        assertAll(
            () -> assertEquals("Red as expected.", facts.get("lastSaid"), "CONTROL: the sentence is gone after a blank chunk: " + facts),
            () -> assertTrue(facts.get("lastSaidSeconds") instanceof Number, "the sentence came without its age: " + facts),
            () -> assertEquals(25L, ((Number) facts.get("lastSaidSeconds")).longValue(), "a blank chunk moved the time of the sentence: " + facts));
    }

    @Test
    @DisplayName("28hb-172: a clock earlier than the line reads 0, not a negative number: line at t0, asked at t0 - 5 s answers 0")
    void aClockBeforeTheLineReadsZero() {
        HireRegistry hires = HireRegistry.shared();
        long t0 = System.currentTimeMillis();
        Map<String, Object> facts;
        try (HireRegistry.Registration developer = hires.begin("developer", "28hb172 early", "", "28hb172-early-lead", Optional.empty())) {
            hires.planOpened("plan-28hb172-early");
            hires.noteText(LINE, t0);
            facts = hires.factsAt("plan-28hb172-early", t0 - 5_000).orElseThrow();
        }

        assertAll(
            () -> assertTrue(facts.get("lastSaidSeconds") instanceof Number, "the sentence came without its age: " + facts),
            () -> assertEquals(0L, ((Number) facts.get("lastSaidSeconds")).longValue(), "a clock before the line did not read 0: " + facts));
    }
}
