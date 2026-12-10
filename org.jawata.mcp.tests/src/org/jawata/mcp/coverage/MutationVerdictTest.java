package org.jawata.mcp.coverage;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes H20 (d) and H8: a mutation gate asks for no surviving mutant in the lines the change touched. A survivor elsewhere in a large
 * class is reported and does not fail the hire; with no changed line in the target's file the whole class is judged, as before.
 */
class MutationVerdictTest {

    private static Map<String, Object> survivor(String symbol, int line) {
        return Map.of("symbol", symbol, "line", line);
    }

    @Test
    @DisplayName("28h-bugfixes 28hb-225: a survivor on a changed line is a hint and never an error; survivors outside the changed lines are in neither, and elsewhere counts them")
    void onlySurvivorsInTheChangedLinesCount() {
        List<Map<String, Object>> survivors = List.of(
            survivor("org.example.Big#changed", 12),
            survivor("org.example.Big#untouched", 300),
            survivor("org.example.Big$Inner#alsoUntouched", 410));
        Map<String, Set<Integer>> changed = Map.of("src/org/example/Big.java", Set.of(11, 12, 13), "src/org/example/Other.java", Set.of(300));

        MutationVerdict verdict = MutationVerdict.of(survivors, List.of(), changed);

        assertAll(
            () -> assertEquals("changed lines", verdict.judged()),
            () -> assertEquals(0, verdict.errorCount(), "a survivor was counted as an error; a survivor is a hint"),
            () -> assertEquals(List.of(survivors.get(0)), verdict.hints(), "only the survivor on the changed line is a hint"),
            () -> assertEquals(List.of(), verdict.inChangedLines(), "inChangedLines holds counted abort rows only"),
            () -> assertEquals(2, verdict.elsewhere()));
    }

    @Test
    @DisplayName("28h-bugfixes 28hb-225: with no changed line in the target's file every survivor is a hint and none is counted, judged as the whole class")
    void withNoChangeTheWholeClassIsJudged() {
        List<Map<String, Object>> survivors = List.of(survivor("org.example.Big#a", 5), survivor("org.example.Big#b", 9));

        MutationVerdict verdict = MutationVerdict.of(survivors, List.of(), Map.of("src/org/example/Other.java", Set.of(5)));

        assertAll(
            () -> assertEquals("whole class", verdict.judged()),
            () -> assertEquals(0, verdict.errorCount(), "a survivor was counted as an error; a survivor is a hint"),
            () -> assertEquals(survivors, verdict.hints(), "every survivor of the whole class is a hint"),
            () -> assertEquals(List.of(), verdict.inChangedLines()),
            () -> assertEquals(0, verdict.elsewhere()));
    }

    @Test
    @DisplayName("28h-bugfixes H20 (d): an abort conversion in the changed lines counts like a survivor there")
    void anAbortConversionInTheChangeCounts() {
        MutationVerdict verdict = MutationVerdict.of(List.of(), List.of(survivor("org.example.Big#changed", 12)),
            Map.of("src/org/example/Big.java", Set.of(12)));

        assertEquals(1, verdict.errorCount());
    }

    @Test
    @DisplayName("28h-bugfixes 28hb-225: a survivor on a changed line is a hint, with errorCount 0 and nothing in inChangedLines")
    void aSurvivorInTheChangeIsAHintAndNeverCounts() {
        Map<String, Object> row = survivor("org.example.Big#changed", 12);

        MutationVerdict verdict = MutationVerdict.of(List.of(row), List.of(), Map.of("src/org/example/Big.java", Set.of(12)));

        assertAll(
            () -> assertEquals("changed lines", verdict.judged()),
            () -> assertEquals(List.of(row), verdict.hints()),
            () -> assertEquals(0, verdict.errorCount(), "a survivor was counted as an error; a survivor is a hint"),
            () -> assertEquals(List.of(), verdict.inChangedLines()),
            () -> assertEquals(0, verdict.elsewhere()));
    }

    @Test
    @DisplayName("28h-bugfixes 28hb-225: an abort conversion on a changed line is counted, listed in inChangedLines and not among the hints")
    void anAbortConversionInTheChangeIsCountedAndNoHint() {
        Map<String, Object> abort = survivor("org.example.Big#changed", 12);

        MutationVerdict verdict = MutationVerdict.of(List.of(), List.of(abort), Map.of("src/org/example/Big.java", Set.of(12)));

        assertAll(
            () -> assertEquals(1, verdict.errorCount()),
            () -> assertEquals(List.of(abort), verdict.inChangedLines()),
            () -> assertEquals(List.of(), verdict.hints(), "an abort conversion was listed as a hint"));
    }

    @Test
    @DisplayName("28h-bugfixes 28hb-225: an abort conversion outside the changed lines of a file with changed lines is not counted")
    void anAbortConversionOutsideTheChangeIsNotCounted() {
        Map<String, Object> hint = survivor("org.example.Big#changed", 12);
        Map<String, Object> abort = survivor("org.example.Big#untouched", 300);

        MutationVerdict verdict = MutationVerdict.of(List.of(hint), List.of(abort), Map.of("src/org/example/Big.java", Set.of(12)));

        assertAll(
            () -> assertEquals(0, verdict.errorCount(), "an abort conversion outside the change was counted"),
            () -> assertEquals(List.of(), verdict.inChangedLines()),
            () -> assertEquals(List.of(hint), verdict.hints(), "the survivor on the changed line is the only hint"),
            () -> assertEquals(1, verdict.elsewhere(), "the abort conversion outside the change is counted as elsewhere"));
    }
}
