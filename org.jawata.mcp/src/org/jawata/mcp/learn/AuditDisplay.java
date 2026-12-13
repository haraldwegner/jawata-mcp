package org.jawata.mcp.learn;

/**
 * How the project page shows the audit of one step (28i R1.1 P106): one of seven state words, a sentence for it, what the audit was held
 * against, where it came from, and whether he may override it. Plain data; the snapshot writes it as a json object whose keys are the
 * components, in this order.
 *
 * @param state       the state word the page draws
 * @param text        the sentence that says the state
 * @param against     the baseline document and sha the audit was held against, or the empty string when there is none
 * @param file        the file an imported audit was read from, or null for a hired audit or no audit
 * @param hireId      the id of the hire that gave the audit, or null for an imported audit or no audit
 * @param round       the round the audit took, or null when there is no audit
 * @param overridable whether he may override the step: true for missing, refused, otherVersion and importedUnsigned
 */
public record AuditDisplay(State state, String text, String against, String file, String hireId, Integer round, boolean overridable) {

    /** The seven state words of the page, spelled as the page spells them. */
    public enum State {
        /** The audit counts, signs off and saw the version now. */
        signed,
        /** The latest audit refused. */
        refused,
        /** There is no audit, or the auditor gave no verdict. */
        missing,
        /** The audit signed off another version than the one now. */
        otherVersion,
        /** An imported audit that he has not signed yet. */
        importedUnsigned,
        /** An imported audit that he has signed. */
        imported,
        /** He overrode the step on the version now (P105): his override is read before any audit, and the step is open whatever the audits say. */
        overridden
    }
}
