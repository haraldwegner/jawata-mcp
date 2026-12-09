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

        assertEquals(String.join("\n", kept), TestFailureTrace.shorten(trace(100, 80), null));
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

        assertEquals(String.join("\n", kept), TestFailureTrace.shorten(trace(30, 28), null));
    }

    @Test
    @DisplayName("B2: a 10-line trace comes back unchanged")
    void aShortTraceIsUnchanged() {
        String ten = trace(10, 0);

        assertEquals(ten, TestFailureTrace.shorten(ten, null));
    }

    @Test
    @DisplayName("B2: no trace stays no trace")
    void nullStaysNull() {
        assertNull(TestFailureTrace.shorten(null, null));
    }

    @Test
    @DisplayName("B2: a trace of exactly 15 lines comes back unchanged, with no marker")
    void aTraceOfFifteenLinesIsUnchanged() {
        String fifteen = trace(15, 0);

        assertEquals(fifteen, TestFailureTrace.shorten(fifteen, null));
    }

    @Test
    @DisplayName("B2fix: a frame in the test class's own file below line 15 is kept: 40 lines, frame at 30, gives lines 1-15, the frame, and '... 24 lines omitted'")
    void theOwnFileFrameBelowTheHeadIsKept() {
        String[] lines = trace(40, 0).split("\n");
        lines[29] = "at org.example.FooTest.bar(FooTest.java:77)";
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            kept.add(lines[i]);
        }
        kept.add(lines[29]);
        kept.add("... 24 lines omitted");

        assertEquals(String.join("\n", kept), TestFailureTrace.shorten(String.join("\n", lines), "org.example.FooTest"));
    }

    /** A trace of {@code count} lines with line {@code at} replaced by {@code frame} and line {@code causedBy} (0 for none) reading "Caused by: X". */
    private static String traceWithFrame(int count, int causedBy, int at, String frame) {
        String[] lines = trace(count, causedBy).split("\n");
        lines[at - 1] = frame;
        return String.join("\n", lines);
    }

    /** The first 15 lines of a "line n" trace, then {@code more}, then the marker for {@code omitted} lines. */
    private static String headThen(List<String> more, int omitted) {
        List<String> kept = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            kept.add("line " + i);
        }
        kept.addAll(more);
        kept.add("... " + omitted + " lines omitted");
        return String.join("\n", kept);
    }

    @Test
    @DisplayName("B2fix: no test class given, the own-file frame is not kept: the 100-line Caused by at 80 case gives its 79 lines omitted")
    void withoutATestClassNoOwnFileFrameIsKept() {
        String whole = traceWithFrame(100, 80, 30, "at org.example.FooTest.bar(FooTest.java:77)");
        List<String> more = new ArrayList<>();
        more.add("Caused by: X");
        for (int i = 81; i <= 85; i++) {
            more.add("line " + i);
        }

        assertEquals(headThen(more, 79), TestFailureTrace.shorten(whole, null));
    }

    @Test
    @DisplayName("B2fix: a frame of another file (BarTest.java) at line 30 is not kept")
    void aFrameOfAnotherFileIsNotKept() {
        String whole = traceWithFrame(40, 0, 30, "at org.example.BarTest.bar(BarTest.java:77)");

        assertEquals(headThen(List.of(), 25), TestFailureTrace.shorten(whole, "org.example.FooTest"));
    }

    @Test
    @DisplayName("B2fix: an own-file frame inside a Caused by block that is kept anyway is not kept twice: 40 lines, cause at 20, frame at 22 gives 19 lines omitted")
    void aFrameInAKeptCauseBlockIsNotKeptTwice() {
        String whole = traceWithFrame(40, 20, 22, "at org.example.FooTest.bar(FooTest.java:77)");
        List<String> more = new ArrayList<>();
        more.add("Caused by: X");
        more.add("line 21");
        more.add("at org.example.FooTest.bar(FooTest.java:77)");
        more.add("line 23");
        more.add("line 24");
        more.add("line 25");

        assertEquals(headThen(more, 19), TestFailureTrace.shorten(whole, "org.example.FooTest"));
    }

    @Test
    @DisplayName("B2fix: a nested class name org.example.FooTest$Inner keeps the frame of FooTest.java at line 30")
    void aNestedClassKeepsTheFrameOfItsOuterFile() {
        String whole = traceWithFrame(40, 0, 30, "at org.example.FooTest$Inner.bar(FooTest.java:77)");

        assertEquals(headThen(List.of("at org.example.FooTest$Inner.bar(FooTest.java:77)"), 24), TestFailureTrace.shorten(whole, "org.example.FooTest$Inner"));
    }

    @Test
    @DisplayName("B2fix: ownFileLine gives the 1-based line of the first frame in the test class's file, a nested class's frames being in its outer file")
    void ownFileLineIsOneBased() {
        String text = "x\n\tat a.Other.run(Other.java:7)\n\tat com.x.FooTest$Inner.t(FooTest.java:15)\n\tat com.x.FooTest.u(FooTest.java:99)\n";

        assertEquals(15, TestFailureTrace.ownFileLine("com.x.FooTest$Inner", text).getAsInt());
        assertEquals(java.util.OptionalInt.empty(), TestFailureTrace.ownFileLine("com.x.BarTest", text));
    }

    @Test
    @DisplayName("B2fix: a class name whose simple name starts with '$' has an empty file name, so no frame is its own")
    void aNameStartingWithADollarHasNoFile() {
        assertEquals(java.util.OptionalInt.empty(), TestFailureTrace.ownFileLine("x.$Inner", "at x.$Inner.t($Inner.java:5)"));
    }

    @Test
    @DisplayName("B2fix: ownFileLine is empty for a null text and for a null test class")
    void ownFileLineIsEmptyForNull() {
        assertEquals(java.util.OptionalInt.empty(), TestFailureTrace.ownFileLine("com.x.FooTest", null));
        assertEquals(java.util.OptionalInt.empty(), TestFailureTrace.ownFileLine(null, "at com.x.FooTest.t(FooTest.java:15)"));
    }

    @Test
    @DisplayName("B2: a trace of 16 lines gives its first 15 lines and the marker '... 1 lines omitted'")
    void aTraceOfSixteenLinesLosesOneLine() {
        String expected = trace(15, 0) + "\n... 1 lines omitted";

        assertEquals(expected, TestFailureTrace.shorten(trace(16, 0), null));
    }
}
