package org.jawata.mcp.learn;

/**
 * What a spec-auditor hire was ordered to audit: the sprint, the gate, and for a CHECKPOINT gate the checkpoint.
 *
 * @param sprint     the name of the sprint
 * @param gate       the gate the audit stands at
 * @param checkpoint the checkpoint of a CHECKPOINT gate; the empty string (or null) for any other gate
 */
public record AuditOrder(String sprint, Audit.Gate gate, String checkpoint) {
}
