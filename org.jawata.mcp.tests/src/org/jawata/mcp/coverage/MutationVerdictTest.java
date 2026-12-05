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
    @DisplayName("28h-bugfixes H20 (d): survivors outside the changed lines are reported and not counted; one inside is counted")
    void onlySurvivorsInTheChangedLinesCount() {
        List<Map<String, Object>> survivors = List.of(
            survivor("org.example.Big#changed", 12),
            survivor("org.example.Big#untouched", 300),
            survivor("org.example.Big$Inner#alsoUntouched", 410));
        Map<String, Set<Integer>> changed = Map.of("src/org/example/Big.java", Set.of(11, 12, 13), "src/org/example/Other.java", Set.of(300));

        MutationVerdict verdict = MutationVerdict.of(survivors, List.of(), changed);

        assertAll(
            () -> assertEquals("changed lines", verdict.judged()),
            () -> assertEquals(1, verdict.errorCount(), "a survivor outside the change failed the gate, or the one inside did not"),
            () -> assertEquals(List.of(survivors.get(0)), verdict.inChangedLines()),
            () -> assertEquals(2, verdict.elsewhere()));
    }

    @Test
    @DisplayName("28h-bugfixes H20 (d): with no changed line in the target's file every survivor counts, as a whole-class judgement")
    void withNoChangeTheWholeClassIsJudged() {
        List<Map<String, Object>> survivors = List.of(survivor("org.example.Big#a", 5), survivor("org.example.Big#b", 9));

        MutationVerdict verdict = MutationVerdict.of(survivors, List.of(), Map.of("src/org/example/Other.java", Set.of(5)));

        assertAll(
            () -> assertEquals("whole class", verdict.judged()),
            () -> assertEquals(2, verdict.errorCount()),
            () -> assertEquals(0, verdict.elsewhere()));
    }

    @Test
    @DisplayName("28h-bugfixes H20 (d): an abort conversion in the changed lines counts like a survivor there")
    void anAbortConversionInTheChangeCounts() {
        MutationVerdict verdict = MutationVerdict.of(List.of(), List.of(survivor("org.example.Big#changed", 12)),
            Map.of("src/org/example/Big.java", Set.of(12)));

        assertEquals(1, verdict.errorCount());
    }
}
