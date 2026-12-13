package org.jawata.mcp.learn;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import org.jawata.mcp.learn.ProjectRecord.Phase;
import org.jawata.mcp.learn.ProjectRecord.Sprint;

/**
 * Test support (28i R1.1 P103): records audits on a sprint so that the tests that sign off a spec or approve a plan pass the audit lock.
 */
final class AuditFixtures {

    /** The instant every fixture audit carries. */
    static final Instant AUDITED_AT = Instant.parse("2026-12-13T09:00:00Z");

    private AuditFixtures() {
    }

    /** Records on {@code sprint} a hired SIGN_OFF audit of the raw-to-spec gate whose audited sha is the SHA-256 of the SPEC phase's document now. */
    static void signOffRawSpec(Sprint sprint) {
        record(sprint, Audit.Gate.RAW_SPEC, "", Audit.Verdict.SIGN_OFF, shaOf(sprint.phase(Phase.SPEC).document()), new Audit.Hired("fixture"));
    }

    /** Records on {@code sprint} a hired SIGN_OFF audit of the spec-to-plan gate whose audited sha is the SHA-256 of the PLAN phase's document now. */
    static void signOffSpecPlan(Sprint sprint) {
        record(sprint, Audit.Gate.SPEC_PLAN, "", Audit.Verdict.SIGN_OFF, shaOf(sprint.phase(Phase.PLAN).document()), new Audit.Hired("fixture"));
    }

    /** Records on {@code sprint} a hired SIGN_OFF audit of the checkpoint gate for the checkpoint of that name, with the empty audited sha (28i R1.1 P104). */
    static void signOffCheckpoint(Sprint sprint, String checkpoint) {
        record(sprint, Audit.Gate.CHECKPOINT, checkpoint, Audit.Verdict.SIGN_OFF, "", new Audit.Hired("fixture"));
    }

    /** Records one audit on {@code sprint} in the next round of its gate and checkpoint. */
    static void record(Sprint sprint, Audit.Gate gate, String checkpoint, Audit.Verdict verdict, String auditedSha, Audit.Source source) {
        record(sprint, gate, checkpoint, verdict, "", auditedSha, source);
    }

    /** Records one audit on {@code sprint} in the next round of its gate and checkpoint, with the sha of the baseline it was held against (28i R1.1 P106). */
    static void record(Sprint sprint, Audit.Gate gate, String checkpoint, Audit.Verdict verdict, String baselineSha, String auditedSha,
        Audit.Source source) {
        int round = sprint.nextRound(gate, checkpoint);
        String id = gate + ":" + checkpoint + "#" + round;
        sprint.recordAudit(new Audit(id, gate, checkpoint, round, verdict, baselineSha, auditedSha, AUDITED_AT, source));
    }

    /** The SHA-256 (hex) of the file's bytes, or the empty string for no document or one that cannot be read. */
    static String shaOf(String document) {
        if (document == null || document.isEmpty()) {
            return "";
        }
        try {
            return PlanRecordFile.sha256Hex(Files.readAllBytes(Path.of(document)));
        } catch (java.io.IOException | RuntimeException unreadable) {
            return "";
        }
    }
}
