package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The sentence that refuses a phase given with a gate other than SPEC_PLAN is written once, in {@link AuditStep}, and both doors that take
 * an audit with a phase (the record's add_audit_from_file and a hire's audit argument) build it from there with their own door name.
 */
class PhaseGateRefusalTest {

    @Test
    @DisplayName("the door add_audit_from_file names the phase with gate RAW_SPEC: the sentence of the record stays as it was")
    void theSentenceOfAddAuditFromFile() {
        assertEquals(
            "add_audit_from_file names the phase 2e with gate RAW_SPEC: only the plan of a phase is audited, so a phase goes with gate SPEC_PLAN",
            AuditStep.phaseWithOtherGateRefusal("add_audit_from_file", "2e", Gate.RAW_SPEC));
    }

    @Test
    @DisplayName("the door audit names the phase with gate CHECKPOINT: the same tail, the door's own name in front")
    void theSentenceOfTheAuditArgument() {
        assertEquals(
            "audit names the phase 2e with gate CHECKPOINT: only the plan of a phase is audited, so a phase goes with gate SPEC_PLAN",
            AuditStep.phaseWithOtherGateRefusal("audit", "2e", Gate.CHECKPOINT));
    }
}
