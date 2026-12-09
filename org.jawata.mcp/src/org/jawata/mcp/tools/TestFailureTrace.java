package org.jawata.mcp.tools;

import java.util.ArrayList;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shortens the stack trace of a failed test before a run's answer carries it: a trace of about a hundred frames costs the reader far more
 * than the lines that name where the test failed and why.
 */
public final class TestFailureTrace {

    /** How many lines from the top of a trace are always kept. */
    private static final int HEAD_LINES = 15;
    /** How many lines after a {@code Caused by:} line are kept with it. */
    private static final int CAUSE_LINES = 5;

    /** A stack frame's source position: group 1 the file name, group 2 the 1-based line. */
    private static final Pattern FRAME = Pattern.compile("\\(([A-Za-z0-9_$]+)\\.java:(\\d+)\\)");

    private TestFailureTrace() {
    }

    /**
     * The 1-based source line of the first frame in the test class's own source file that the text names.
     *
     * @param testClass the fully qualified name of the test class; may be null
     * @param text a stack trace or a part of one; may be null
     * @return the line, or empty when the text names no frame of that file or an argument is null
     */
    public static OptionalInt ownFileLine(String testClass, String text) {
        if (testClass == null || text == null) {
            return OptionalInt.empty();
        }
        String simple = testClass.substring(testClass.lastIndexOf('.') + 1);
        int nested = simple.indexOf('$');
        String file = nested < 0 ? simple : simple.substring(0, nested);
        Matcher frame = FRAME.matcher(text);
        while (frame.find()) {
            if (frame.group(1).equals(file)) {
                return OptionalInt.of(Integer.parseInt(frame.group(2)));
            }
        }
        return OptionalInt.empty();
    }

    /**
     * The trace as the answer carries it: its first lines and each {@code Caused by:} line with the lines after it, then a last line saying how
     * many lines were left out. When a test class is given, the first line that names a frame in that class's own source file is kept as well.
     *
     * @param trace the whole stack trace, its lines separated by {@code \n}; may be null
     * @param testClass the fully qualified name of the failed test's class; may be null for none
     * @return the shortened trace, the trace itself when nothing was left out, or null for null
     */
    public static String shorten(String trace, String testClass) {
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
        if (testClass != null) {
            for (int i = 0; i < count; i++) {
                if (ownFileLine(testClass, lines[i]).isPresent()) {
                    kept[i] = true;
                    break;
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
