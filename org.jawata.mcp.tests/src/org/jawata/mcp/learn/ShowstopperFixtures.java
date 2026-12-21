package org.jawata.mcp.learn;

import org.jawata.mcp.learn.ProjectRecord.Sprint;

/** Test support (28i R1.1 C2c H2): lets a test of another package record refusing audits on a sprint, which {@link AuditFixtures} does for this package only. */
public final class ShowstopperFixtures {

    private ShowstopperFixtures() {
    }

    /** Gives the sprint the document of the phase, not started. */
    public static void document(Sprint sprint, ProjectRecord.DocumentStep phase, String path) {
        sprint.setDocumentStep(phase, path, ProjectRecord.DocumentStepState.NOT_STARTED);
    }

    /** Records {@code times} hired REFUSE audits of the gate and checkpoint on the sprint, each in the next round. */
    public static void refused(Sprint sprint, Audit.Gate gate, String checkpoint, int times) {
        for (int round = 0; round < times; round++) {
            AuditFixtures.record(sprint, gate, checkpoint, Audit.Verdict.REFUSE, "", new Audit.Hired("fixture"));
        }
    }
}
