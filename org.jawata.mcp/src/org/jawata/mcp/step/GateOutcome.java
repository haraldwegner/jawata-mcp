package org.jawata.mcp.step;

import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What a gate call actually did, as the ledger needs it (Sprint 28g S9a M2).
 *
 * <p>A value rather than three loose parameters because the three are ONE fact —
 * the evidence one gate call produced. A mutator taking them separately can be
 * handed a tool name from one call and an error count from another and has no
 * way to object; here they arrive together or not at all.</p>
 *
 * @param tool       the gate tool that was called
 * @param arguments  the arguments it was called WITH, as received — not as a step
 *     declared them. Keeping those two apart is the point: the ledger compares
 *     the declaration against the call, so whoever reports the call must not
 *     also be the one supplying the declaration. Null is allowed, because a tool
 *     can be called with none
 * @param errorCount how many errors the gate reported. Zero is NOT on its own a
 *     pass — see {@code succeeded}
 * @param succeeded  whether the gate call itself ran and answered. This is NOT
 *     redundant with a zero error count, and conflating the two is the defect
 *     this component exists to close: an error count is read out of a
 *     response's data, and a REFUSED call carries none, so a gate that never ran
 *     answers ZERO ERRORS. {@code compile_workspace} refusing with no projects
 *     loaded, an invalid parameter, a tool that failed before looking at
 *     anything — every one of them reports zero. {@code EventTap} guards exactly
 *     this with an {@code isSuccess()} check before its own gate branch, and
 *     nothing here did until this component was added
 * @param notAnsweredBecause WHY a gate that did not answer did not (Sprint 28g S16-10), or null.
 *     A gate can fail to answer four ways — no such tool, it threw, it refused, it succeeded in a
 *     shape nothing reads — and all four are {@code (tool, arguments, 0, false)}, so without this
 *     a record could say DID NOT ANSWER and never which, while each sends a reader somewhere
 *     different. Null on an answered gate, which the constructor enforces; null on an unanswered
 *     one means its producer gave no reason, which a record must say rather than invent
 * @param found      how many matches a search gate found, or null for a gate that is not a search
 * @param expected   the match count the step stated ({@code expect.matches}) for a search gate, or null when it stated none (K6): beside
 *     {@code found} it lets the verdict read as found N, expected M
 */
public record GateOutcome(String tool, JsonNode arguments, long errorCount, boolean succeeded, String notAnsweredBecause, String failures,
        Long found, Long expected) {

    /**
     * A gate outcome of a search answer that states no expected count (K6): the old seven-parameter form, kept so no caller changes.
     */
    public GateOutcome(String tool, JsonNode arguments, long errorCount, boolean succeeded, String notAnsweredBecause, String failures,
            Long found) {
        this(tool, arguments, errorCount, succeeded, notAnsweredBecause, failures, found, null);
    }

    /**
     * A gate outcome of a search answer (Q11b): {@code found} is how many matches the search returned, so a search that found none reads as
     * found no match and not as a count of errors; null for a gate that is not a search.
     */
    public GateOutcome(String tool, JsonNode arguments, long errorCount, boolean succeeded, String notAnsweredBecause, String failures) {
        this(tool, arguments, errorCount, succeeded, notAnsweredBecause, failures, null);
    }

    /**
     * A gate outcome with no failing lines named (28h-bugfixes H8 (b) added {@code failures}: the first failing tests of a failed
     * {@code run_tests} gate, one per line, so the hire's lead reads them without running the tests again; null where there are none).
     */
    public GateOutcome(String tool, JsonNode arguments, long errorCount, boolean succeeded, String notAnsweredBecause) {
        this(tool, arguments, errorCount, succeeded, notAnsweredBecause, null);
    }

    public GateOutcome {
        Objects.requireNonNull(tool, "a gate outcome with no tool names no gate");
        if (tool.isBlank()) {
            throw new IllegalArgumentException("a blank tool names no gate");
        }
        if (errorCount < 0) {
            throw new IllegalArgumentException(
                "a negative error count is not a count: " + errorCount);
        }
        if (succeeded && notAnsweredBecause != null) {
            throw new IllegalArgumentException("a gate that answered has no reason not to have"
                + " answered, and this one was given one: " + notAnsweredBecause);
        }
    }

    public GateOutcome(String tool, JsonNode arguments, long errorCount, boolean succeeded) {
        this(tool, arguments, errorCount, succeeded, null);
    }

    /** The verdict of a gate that passed. */
    public static final String PASSED = "passed";

    /** The start of the verdict of a gate that reported errors: {@code failed: N error(s)}. */
    public static final String FAILED_PREFIX = "failed: ";

    /** The verdict every reader prints (K6, architect Q5.2): see {@link #verdictOf(boolean, long, Long, Long, String)}. */
    public String verdict() {
        return verdictOf(succeeded, errorCount, found, expected, notAnsweredBecause);
    }

    /**
     * The one place a gate's raw facts become words (K6): {@code passed}; {@code failed: N error(s)}; {@code found no match} for a search that
     * found none and stated no count; {@code found N, expected M} for a search that stated {@code matches} M and found another count N (0
     * included); {@code did not answer: <reason>}, or {@code did not answer} when no reason was given.
     */
    public static String verdictOf(boolean answered, long errorCount, Long found, Long expected, String notAnsweredBecause) {
        if (!answered) {
            return notAnsweredBecause == null || notAnsweredBecause.isBlank() ? "did not answer" : "did not answer: " + notAnsweredBecause;
        }
        if (errorCount == 0) {
            return PASSED;
        }
        if (found != null && expected != null) {
            return "found " + found + ", expected " + expected;
        }
        if (found != null && found == 0) {
            return "found no match";
        }
        return FAILED_PREFIX + errorCount + " error(s)";
    }

    /**
     * The verdict of a gate row of a hire answer: its {@code verdict} field when the engine wrote one, and otherwise (an answer of an
     * engine from before the field) the same words from the row's raw fields, through {@link #verdictOf(boolean, long, Long, Long, String)}.
     */
    public static String verdictOf(JsonNode row) {
        if (row.hasNonNull("verdict")) {
            return row.get("verdict").asText();
        }
        return verdictOf(row.path("answered").asBoolean(false), row.path("errorCount").asLong(0),
            row.hasNonNull("found") ? row.get("found").asLong() : null, null,
            row.hasNonNull("notAnsweredBecause") ? row.get("notAnsweredBecause").asText() : null);
    }
}
