package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes 2b_2, B2: a failed test's stack trace reaches the run's answer shortened, its first 15 lines and each {@code Caused by:} line
 * with the 5 lines after it, and says how many lines it left out.
 */
class TestFailureTraceTest {

    /** A trace of {@code count} lines, "line 1" to "line count", the line {@code causedBy} (0 for none) reading "Caused by: X". */
    private static String trace(int count, int causedBy) {
        List<String> lines = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            lines.add(i == causedBy ? "Caused by: X" : "line " + i);
        }
        return String.join("\n", lines);
    }

    @Test
    @DisplayName("B2: a 100-line trace with Caused by at line 80 keeps lines 1-15, line 80 and lines 81-85, and says 79 lines were left out")
    void aLongTraceKeepsItsHeadAndItsCauses() {
        List<String> kept = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            kept.add("line " + i);
        }
        kept.add("Caused by: X");
        for (int i = 81; i <= 85; i++) {
            kept.add("line " + i);
        }
        kept.add("... 79 lines omitted");

        assertEquals(String.join("\n", kept), TestFailureTrace.shorten(trace(100, 80)));
    }

    @Test
    @DisplayName("B2: a Caused by line within 5 lines of the end keeps the lines that are there, without reading past the end")
    void aCauseNearTheEndKeepsOnlyWhatIsThere() {
        List<String> kept = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            kept.add("line " + i);
        }
        kept.add("Caused by: X");
        kept.add("line 29");
        kept.add("line 30");
        kept.add("... 12 lines omitted");

        assertEquals(String.join("\n", kept), TestFailureTrace.shorten(trace(30, 28)));
    }

    @Test
    @DisplayName("B2: a 10-line trace comes back unchanged")
    void aShortTraceIsUnchanged() {
        String ten = trace(10, 0);

        assertEquals(ten, TestFailureTrace.shorten(ten));
    }

    @Test
    @DisplayName("B2: no trace stays no trace")
    void nullStaysNull() {
        assertNull(TestFailureTrace.shorten(null));
    }

    @Test
    @DisplayName("B2: a trace of exactly 15 lines comes back unchanged, with no marker")
    void aTraceOfFifteenLinesIsUnchanged() {
        String fifteen = trace(15, 0);

        assertEquals(fifteen, TestFailureTrace.shorten(fifteen));
    }

    @Test
    @DisplayName("B2: a trace of 16 lines gives its first 15 lines and the marker '... 1 lines omitted'")
    void aTraceOfSixteenLinesLosesOneLine() {
        String expected = trace(15, 0) + "\n... 1 lines omitted";

        assertEquals(expected, TestFailureTrace.shorten(trace(16, 0)));
    }
}
