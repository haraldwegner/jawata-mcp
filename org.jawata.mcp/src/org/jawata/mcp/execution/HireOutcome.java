package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What a hire left, worked out once from its answer: the reasons it ended badly (2d-235, design S2). It is the one place that reads an answer's ended-badly facts; the card, the report and the registry ask here and derive nothing of their own.
 */
public final class HireOutcome {

    /** The word {@link #stateOf} answers for a hire that ended well. */
    public static final String DONE = "done";

    /** The word {@link #stateOf} answers for a hire that ended badly. */
    public static final String FAILED = "failed";

    /** The reason {@link #reasons} gives for an answer that carries neither an answer text nor an error text. */
    public static final String EMPTY_ANSWER = "the answer was empty";

    private HireOutcome() {
    }

    /** True when the answer carries neither an answer text nor an error text. */
    private static boolean isEmptyAnswer(JsonNode answer) {
        return HireReport.textOf(answer.path("answer")).isBlank() && HireReport.textOf(answer.path("error")).isBlank();
    }

    /**
     * 28h z90, z100, z87: why a hire ended badly, in the order stopped, timed out, brain exit code, empty answer, checks; empty when it did not
     * end badly. A hire that did not end cleanly and has none of those reasons says so in one more.
     */
    public static List<String> reasons(JsonNode answer) {
        List<String> reasons = new java.util.ArrayList<>();
        boolean notClean = answer.path("cleanExit").asText("true").equals("false");
        String stoppedBy = HireReport.textOf(answer.path("stoppedBy"));
        if (!stoppedBy.isBlank()) {
            reasons.add("stopped: " + stoppedBy);
        }
        if (answer.path("timedOut").asBoolean(false)) {
            reasons.add("timed out");
        }
        JsonNode exitCode = answer.path("exitCode");
        if (exitCode.isNumber() && exitCode.asInt() != 0 && notClean) {
            reasons.add("brain exited with code " + exitCode.asInt());
        }
        if (isEmptyAnswer(answer)) {
            reasons.add(EMPTY_ANSWER);
        }
        JsonNode passed = answer.path("stepsPassed");
        JsonNode declared = answer.path("stepsDeclared");
        if (passed.isNumber() && declared.isNumber() && passed.asInt() != declared.asInt()) {
            reasons.add("checks: " + passed.asInt() + " of " + declared.asInt() + " passed");
        }
        if (reasons.isEmpty() && notClean) {
            reasons.add("the run did not end cleanly");
        }
        return reasons;
    }

    /**
     * The word an ended hire carries: "done" for no reasons and "failed" for any. It is the one place this word is worked out, so the report, the
     * card of the hire and the engine's list of ended hires say the same for the same answer.
     */
    public static String stateOf(List<String> reasons) {
        return reasons.isEmpty() ? DONE : FAILED;
    }
}
