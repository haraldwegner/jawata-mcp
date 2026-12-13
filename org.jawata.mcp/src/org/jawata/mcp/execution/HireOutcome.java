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

    /**
     * How an ended hire ended, in six kinds (FX-E5): what it left decides the kind, not only whether its checks passed. A hire that left
     * work is never said to have failed; the word "failed" is in no words and no counted label of any kind.
     */
    public enum Kind {
        /** The hire ended well: it has no reason to be called anything else. */
        DONE("done", "done", "completed"),
        /** The hire's checks or its run did not prove the work, but it changed files and they were kept. */
        NOT_PROVEN("not proven, work kept", "not proven", "completed"),
        /** The hire was cut at its context or cost limit with files changed and kept. */
        LIMIT_KEPT("ended at its limit, work kept", "ended at its limit", "completed"),
        /** The hire was cut at its context or cost limit and had changed no file. */
        LIMIT_NOTHING("ended at its limit, nothing changed", "ended at its limit", "failed"),
        /** The hire ended with no proof and no file changed, and was not cut at a limit. */
        NOTHING_DONE("nothing done", "nothing done", "failed"),
        /** The hire's card was stored as running and its session ended without an answer, so how it ended is not known. */
        CUT_OFF("ended with its session, not known", "not known", "completed");

        private final String words;
        private final String counted;
        private final String acpStatus;

        Kind(String words, String counted, String acpStatus) {
            this.words = words;
            this.counted = counted;
            this.acpStatus = acpStatus;
        }

        /** What a row or a card title says of a hire that ended this way. */
        public String words() {
            return words;
        }

        /** The label this kind is counted under in the Done line; two kinds that ended at a limit are counted together. */
        public String counted() {
            return counted;
        }

        /** The status an ACP client is told for this kind: {@code failed} only for a hire that left nothing, {@code completed} for every other. */
        public String acpStatus() {
            return acpStatus;
        }
    }

    /**
     * Works out the kind of an ended hire from the three facts that decide it. No reasons is {@link Kind#DONE}. With reasons the kind
     * follows the limit and the changed files: at its limit {@link Kind#LIMIT_KEPT} or {@link Kind#LIMIT_NOTHING}, otherwise
     * {@link Kind#NOT_PROVEN} or {@link Kind#NOTHING_DONE}. A count that is missing is never read as nothing changed: it reads as work kept.
     *
     * @param reasons      why the hire ended badly, as {@link #reasons} gives them; empty when it did not
     * @param atItsLimit   whether the engine cut the hire at its context or cost limit
     * @param changedFiles how many files the hire changed, empty when its answer did not say
     * @return the kind that says how the hire ended
     */
    public static Kind kindOf(List<String> reasons, boolean atItsLimit, java.util.OptionalInt changedFiles) {
        if (reasons.isEmpty()) {
            return Kind.DONE;
        }
        boolean nothingChanged = changedFiles.isPresent() && changedFiles.getAsInt() == 0;
        if (atItsLimit) {
            return nothingChanged ? Kind.LIMIT_NOTHING : Kind.LIMIT_KEPT;
        }
        return nothingChanged ? Kind.NOTHING_DONE : Kind.NOT_PROVEN;
    }

    /**
     * The one place an ended hire's outcome is worked out from its answer: the reasons are {@link #reasons}, the hire is at its limit when its
     * answer carries a {@code limitReachedAt} or a {@code cutAt}, and the changed files are its {@code changedFileCount} when that is a number.
     *
     * @param answer the hire's answer data
     * @return the kind that says how the hire ended
     */
    public static Kind kindOf(JsonNode answer) {
        boolean atItsLimit = answer.hasNonNull("limitReachedAt") || answer.hasNonNull("cutAt");
        JsonNode count = answer.path("changedFileCount");
        return kindOf(reasons(answer), atItsLimit, count.isNumber() ? java.util.OptionalInt.of(count.asInt()) : java.util.OptionalInt.empty());
    }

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
