package org.jawata.mcp.tools;

import java.util.ArrayList;

/**
 * Shortens the stack trace of a failed test before a run's answer carries it: a trace of about a hundred frames costs the reader far more
 * than the lines that name where the test failed and why.
 */
public final class TestFailureTrace {

    /** How many lines from the top of a trace are always kept. */
    private static final int HEAD_LINES = 15;
    /** How many lines after a {@code Caused by:} line are kept with it. */
    private static final int CAUSE_LINES = 5;

    private TestFailureTrace() {
    }

    /**
     * The trace as the answer carries it: its first lines and each {@code Caused by:} line with the lines after it, then a last line saying how
     * many lines were left out.
     *
     * @param trace the whole stack trace, its lines separated by {@code \n}; may be null
     * @return the shortened trace, the trace itself when nothing was left out, or null for null
     */
    public static String shorten(String trace) {
        if (trace == null) {
            return null;
        }
        String[] lines = trace.split("\n", -1);
        // a final line separator ends the last line; it does not start an empty one
        int count = trace.endsWith("\n") ? lines.length - 1 : lines.length;
        boolean[] kept = new boolean[count];
        for (int i = 0; i < count; i++) {
            if (i < HEAD_LINES) {
                kept[i] = true;
            }
            if (lines[i].startsWith("Caused by:")) {
                for (int j = i; j <= i + CAUSE_LINES && j < count; j++) {
                    kept[j] = true;
                }
            }
        }
        ArrayList<String> shown = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (kept[i]) {
                shown.add(lines[i]);
            }
        }
        int omitted = count - shown.size();
        if (omitted == 0) {
            return trace;
        }
        shown.add("... " + omitted + " lines omitted");
        return String.join("\n", shown);
    }
}
