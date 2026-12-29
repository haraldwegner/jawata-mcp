package org.jawata.mcp.learn;

import java.time.Instant;

/**
 * What a spec-auditor hire was ordered to audit: the sprint, the gate, and for a CHECKPOINT gate the checkpoint; and, once the record composed
 * the order (28i R1.1 P107a, {@link ProjectRecord#auditOrder}), the baseline and the audited version the auditor is handed. An order that was only
 * asked for (the three-argument constructor) is not composed and holds none of them.
 *
 * @param sprint           the name of the sprint
 * @param gate             the gate the audit stands at
 * @param checkpoint       the checkpoint of a CHECKPOINT gate; the empty string (or null) for any other gate
 * @param baselinePath     the path of the document the audit is measured against, or the empty string when there is none
 * @param baselineSha      the SHA-256 of the baseline: its signed version for the plan and checkpoint gates, its bytes now for the spec gate; empty when none
 * @param baselineSignedAt when the baseline was signed, or null when it was not signed (the spec gate)
 * @param auditedPath      the path of the document the audit audits, or for a checkpoint the stage's repositories joined with ", "
 * @param auditedSha       the version of what is audited: a document's SHA-256 now, or for a checkpoint the version of the stage's commits
 * @param composed         whether the record composed these values; the writer of the audit takes the shas from a composed order only
 * @param entryWay         the way of the sign-off entry that governs the spec (VIEW, CHAT or FILE; the name of {@link ProjectRecord.SignOffEntry.Way}), or the
 *                         empty string when the order names no entry (the raw to spec gate, whose spec is not signed yet)
 * @param entryCommit      the commit of the plans repository the governing entry holds, or the empty string when none
 * @param specChangeNote   the sentence that says the spec changed after its sign-off, or the empty string when it did not (or when the order has no entry)
 */
public record AuditOrder(String sprint, Audit.Gate gate, String checkpoint, String baselinePath, String baselineSha, Instant baselineSignedAt,
    String auditedPath, String auditedSha, boolean composed, String entryWay, String entryCommit, String specChangeNote) {

    /** An order that only asks: the sprint, the gate and the checkpoint, with no baseline, no audited version and not composed. */
    public AuditOrder(String sprint, Audit.Gate gate, String checkpoint) {
        this(sprint, gate, checkpoint, "", "", null, "", "", false);
    }

    /** An order that names no sign-off entry and no change of the spec: the nine values the order held before the entry was named. */
    public AuditOrder(String sprint, Audit.Gate gate, String checkpoint, String baselinePath, String baselineSha, Instant baselineSignedAt,
        String auditedPath, String auditedSha, boolean composed) {
        this(sprint, gate, checkpoint, baselinePath, baselineSha, baselineSignedAt, auditedPath, auditedSha, composed, "", "", "");
    }

    /**
     * The audit a spec-auditor hire stands for, read from the hire's {@code audit} argument (28i R1.1 P7): the one place the object is read, for
     * the refusal of a malformed one before the hire starts and for the write into the project record when it ends; the inverse of
     * {@link ProjectRecord.AuditStep#asArgument}.
     *
     * @param audit the value of the {@code audit} argument, which is not null
     * @return the order, whose checkpoint is the empty string for the gates RAW_SPEC and SPEC_PLAN
     * @throws IllegalArgumentException when the value is no object, its sprint is blank, its gate is not the exact name of a gate, or its gate is
     *     CHECKPOINT and its checkpoint is blank; the message is the sentence that names what is wrong
     */
    public static AuditOrder from(com.fasterxml.jackson.databind.JsonNode audit) {
        if (!audit.isObject()) {
            throw new IllegalArgumentException("audit is not an object: give {sprint, gate, checkpoint}, for example {\"sprint\":\"28k\",\"gate\":\"RAW_SPEC\"}");
        }
        String sprint = audit.path("sprint").asText("");
        if (sprint.isBlank()) {
            throw new IllegalArgumentException("audit has no sprint: name the sprint the audit is of");
        }
        String gateName = audit.path("gate").asText("");
        Audit.Gate gate;
        try {
            gate = Audit.Gate.valueOf(gateName);
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("audit gate '" + gateName + "' is not a gate: it is one of " + java.util.Arrays.toString(Audit.Gate.values()));
        }
        boolean atCheckpoint = gate == Audit.Gate.CHECKPOINT;
        String checkpoint = audit.path("checkpoint").asText("");
        if (atCheckpoint && checkpoint.isBlank()) {
            throw new IllegalArgumentException("audit gate CHECKPOINT needs its checkpoint: name it, for example {\"checkpoint\":\"C1\"}");
        }
        String phase = audit.path("phase").asText("");
        if (!phase.isBlank() && gate != Audit.Gate.SPEC_PLAN) {
            throw new IllegalArgumentException(ProjectRecord.AuditStep.phaseWithOtherGateRefusal("audit", phase, gate));
        }
        // the subject of a plan audit of one phase is built by the record's own key, never taken from the checkpoint argument
        String subject = atCheckpoint ? checkpoint : ProjectRecord.AuditStep.plan(phase).checkpoint();
        return new AuditOrder(sprint, gate, phase.isBlank() && !atCheckpoint ? "" : subject);
    }

    /**
     * What the record answered to a request for a composed order.
     *
     * @param order   the composed order, or null when the record refused
     * @param refusal the sentence that says why it refused, or the empty string when it composed
     */
    public record Result(AuditOrder order, String refusal) {

        /** Whether the record refused: there is no order. */
        public boolean refused() {
            return order == null;
        }
    }

    /**
     * The one line the hire's brief starts with: the baseline and the audit with their versions.
     *
     * @return the line
     */
    public String briefLines() {
        return "Baseline: " + (baselinePath == null || baselinePath.isEmpty() ? "none" : baselinePath) + " at " + sha12(baselineSha)
            + (baselineSignedAt == null ? "" : ", signed " + baselineSignedAt) + ". Audit: "
            + (auditedPath == null || auditedPath.isEmpty() ? "none" : auditedPath) + " at " + sha12(auditedSha) + "."
            + (specChangeNote == null || specChangeNote.isEmpty() ? "" : " " + specChangeNote + ".");
    }

    /** The first 12 characters of a SHA-256, or the word none when there is none. */
    private static String sha12(String sha) {
        if (sha == null || sha.isEmpty()) {
            return "none";
        }
        return sha.length() <= 12 ? sha : sha.substring(0, 12);
    }
}
