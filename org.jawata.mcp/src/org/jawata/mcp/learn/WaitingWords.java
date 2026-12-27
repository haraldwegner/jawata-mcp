package org.jawata.mcp.learn;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The words the project page draws on a row of {@code snapshot.waitingForYou[]} that waits for him: the gate it waits at ({@code gateWord}, such as
 * {@code Spec}) and what it needs from him ({@code needWord}, such as {@code sign-off}). The words are kept here, in one place, so that the row
 * builders of {@link ProjectSnapshot} only call this class and the page copies the words and does not work them out itself.
 */
public final class WaitingWords {

    private WaitingWords() {
    }

    /**
     * Puts the two words of a row of the given kind on the row: {@code signOff} gives Spec and sign-off, {@code approvePlan} gives Plan and plan
     * approval, or, when the row already holds a phase, {@code Plan of phase <phase>} and plan approval, so two plan approvals of one sprint
     * tell apart; {@code decisions} gives Brainstorm and decisions. Both keys are strings, never null and never empty.
     *
     * @param row  the waiting row
     * @param kind the kind of the row: signOff, approvePlan or decisions
     * @return the same row
     */
    public static ObjectNode put(ObjectNode row, String kind) {
        return switch (kind) {
            case "signOff" -> row.put("gateWord", "Spec").put("needWord", "sign-off");
            case "approvePlan" -> row.put("gateWord", planGate(row)).put("needWord", "plan approval");
            case "decisions" -> row.put("gateWord", "Brainstorm").put("needWord", "decisions");
            default -> throw new IllegalArgumentException("no words for a waiting row of the kind " + kind);
        };
    }

    /**
     * The gate word of a plan approval row: {@code Plan of phase <phase>} when the row names a phase, which a phase's own plan row does; the
     * sprint's own plan row names none and keeps {@code Plan}.
     */
    private static String planGate(ObjectNode row) {
        String phase = row.path("phase").asText("");
        return phase.isEmpty() ? "Plan" : "Plan of phase " + phase;
    }

    /**
     * Puts the two words of a showstopper row on the row: the need is {@code stopped}; the gate is Spec, Plan or Brainstorm for the document step the
     * showstopper stands on, and {@code Checkpoint <name>} for a showstopper of a checkpoint step.
     *
     * @param row          the showstopper row
     * @param documentStep the document step of the showstopper (SPEC, PLAN or BRAINSTORM), or null for a showstopper of a checkpoint
     * @param checkpoint   the name of the checkpoint of a checkpoint step; ignored when the document step is given
     * @return the same row
     */
    public static ObjectNode putForShowstopper(ObjectNode row, String documentStep, String checkpoint) {
        String gate = documentStep == null ? "Checkpoint " + checkpoint : switch (documentStep) {
            case "SPEC" -> "Spec";
            case "PLAN" -> "Plan";
            case "BRAINSTORM" -> "Brainstorm";
            default -> throw new IllegalArgumentException("no gate word for the document step " + documentStep);
        };
        return row.put("gateWord", gate).put("needWord", "stopped");
    }
}
