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
 */
public record AuditOrder(String sprint, Audit.Gate gate, String checkpoint, String baselinePath, String baselineSha, Instant baselineSignedAt,
    String auditedPath, String auditedSha, boolean composed) {

    /** An order that only asks: the sprint, the gate and the checkpoint, with no baseline, no audited version and not composed. */
    public AuditOrder(String sprint, Audit.Gate gate, String checkpoint) {
        this(sprint, gate, checkpoint, "", "", null, "", "", false);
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
            + (auditedPath == null || auditedPath.isEmpty() ? "none" : auditedPath) + " at " + sha12(auditedSha) + ".";
    }

    /** The first 12 characters of a SHA-256, or the word none when there is none. */
    private static String sha12(String sha) {
        if (sha == null || sha.isEmpty()) {
            return "none";
        }
        return sha.length() <= 12 ? sha : sha.substring(0, 12);
    }
}
