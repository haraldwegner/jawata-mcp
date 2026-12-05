package org.jawata.mcp.execution;

import java.util.List;
import java.util.regex.Pattern;

/**
 * A lead's figures come from the evidence file, never from a report line (28h-bugfixes H19, his word 2026-12-05). A lead that accepts a piece
 * on test figures it took from a worker's last message accepted an intention: the worker may have written "figures stand" and run nothing
 * (seen 2026-12-04, k4c-red-proof). Its seat says to read them from the evidence file the brief named; this gate refuses an answer that quotes
 * test figures and names no such file.
 *
 * <p><b>It reads one thing: the lead's answer.</b> A test figure is a count of tests or mutants that passed, failed or survived ("12 of 12",
 * "3 failed", "SPIKE-TESTS total=9", "5 survivors"). An answer with none quotes no figure and passes. An answer with one passes when it names a
 * file in an evidence folder (a folder whose name ends in {@code -evidence}), which is where the brief told the worker to write them.</p>
 */
public final class FiguresFromFileGate {

    /** The step name a seat's {@code answer_gates} entry runs under, in the run's record. */
    public static final String STEP = "answer_gate:figures_from_file";

    /** The name a seat declares it by in {@code answer_gates}. */
    public static final String NAME = "figures_from_file";

    private static final Pattern FIGURE = Pattern.compile(
        "(?i)\\b\\d+\\s*(?:of|/)\\s*\\d+\\s*(?:tests?|passed|green|red|failed|survived|mutants?)\\b"
            + "|\\b\\d+\\s+(?:tests?\\s+)?(?:passed|failed|survived|survivors?)\\b"
            + "|SPIKE-TESTS\\s+total=\\d+");

    private static final Pattern EVIDENCE_FILE = Pattern.compile("[\\w.-]+-evidence/[\\w./-]+");

    private FiguresFromFileGate() {
    }

    /** Why the answer is refused: empty when it quotes no test figure or names the evidence file they were read from. */
    public static List<String> refusals(String answer) {
        String text = answer == null ? "" : answer;
        if (!FIGURE.matcher(text).find() || EVIDENCE_FILE.matcher(text).find()) {
            return List.of();
        }
        return List.of("the answer quotes test figures and names no evidence file they were read from: read them with files from the file the"
            + " brief named (a folder ending in -evidence) and name it, or the piece stays open");
    }
}
