package org.jawata.mcp.learn;

/**
 * The short phrase the project page draws on a sprint's line to say where the sprint stands in its documents, such as {@code spec not signed off}.
 * The phrase is worked out from the sprint's document steps, its open sign-off wait and whether any of its stages has started, and nothing else, so
 * the page copies it and does not work it out itself. A sprint past its brainstorm that holds an open sign-off wait reads {@code spec not signed
 * off}, the same as the sign-off row drawn for it. A sprint any of whose stages has started (a plan attached under it, or the stage closed) says
 * no phrase at all, and {@code spec in audit} is said only while an audit of the spec exists and does not yet sign it off.
 */
public final class SprintStatePhrase {

    private SprintStatePhrase() {
    }

    /**
     * The state phrase of a sprint: the words for the first document step, in the order of {@link ProjectRecord.DocumentStep}, that is not DONE
     * ({@code back at its brainstorm}, {@code writing its spec}, {@code spec in audit}, {@code spec not signed off}, {@code in design},
     * {@code plan not approved}); the empty string when every step is DONE, the sprint is CLOSED, or any of its stages has started. The AUDIT step
     * is passed over while no audit exists, so {@code spec in audit} is said only when an audit exists and does not yet sign off the spec. Never null.
     * One exception to the first-step rule: when that step is not the BRAINSTORM and the sprint holds an open sign-off wait
     * ({@link ProjectRecord.Wait.Kind#SIGN_OFF}, the spec is written and waits for his sign-off), the phrase is {@code spec not signed off}, so it
     * agrees with the sign-off row the page draws for the sprint. A sprint at its brainstorm keeps {@code back at its brainstorm}.
     *
     * @param sprint the sprint whose document steps are read
     * @return the phrase, or the empty string when there is nothing to say
     */
    public static String of(ProjectRecord.Sprint sprint) {
        return sprint.waitsAt().map(SprintStatePhrase::wordsFor).orElse("");
    }

    /** The words for a document step that is not DONE yet. */
    private static String wordsFor(ProjectRecord.DocumentStep step) {
        return switch (step) {
            case BRAINSTORM -> "back at its brainstorm";
            case SPEC -> "writing its spec";
            case AUDIT -> "spec in audit";
            case SIGN_OFF -> "spec not signed off";
            case DESIGN -> "in design";
            case PLAN -> "plan not approved";
        };
    }
}
