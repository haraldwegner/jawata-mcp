package org.jawata.mcp.learn;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Sprint;

/**
 * Test support (28i R1.1 P103): records audits on a sprint so that the tests that sign off a spec or approve a plan pass the audit lock.
 */
public final class AuditFixtures {

    /** The instant every fixture audit carries. */
    static final Instant AUDITED_AT = Instant.parse("2026-12-13T09:00:00Z");

    private AuditFixtures() {
    }

    /** Records on {@code sprint} a hired SIGN_OFF audit of the raw-to-spec gate whose audited sha is the SHA-256 of the SPEC phase's document now. */
    static void signOffRawSpec(Sprint sprint) {
        record(sprint, Audit.Gate.RAW_SPEC, "", Audit.Verdict.SIGN_OFF, shaOf(sprint.documentStep(DocumentStep.SPEC).document()), new Audit.Hired("fixture"));
    }

    /** Records on {@code sprint} a hired SIGN_OFF audit of the spec-to-plan gate whose audited sha is the SHA-256 of the PLAN phase's document now. */
    static void signOffSpecPlan(Sprint sprint) {
        record(sprint, Audit.Gate.SPEC_PLAN, "", Audit.Verdict.SIGN_OFF, shaOf(sprint.documentStep(DocumentStep.PLAN).document()), new Audit.Hired("fixture"));
    }

    /** Records on {@code sprint} a hired SIGN_OFF audit of the checkpoint gate for the checkpoint of that name, with the empty audited sha (28i R1.1 P104). */
    static void signOffCheckpoint(Sprint sprint, String checkpoint) {
        record(sprint, Audit.Gate.CHECKPOINT, checkpoint, Audit.Verdict.SIGN_OFF, "", new Audit.Hired("fixture"));
    }

    /**
     * Records on {@code sprint} a hired SIGN_OFF audit of the checkpoint gate for the checkpoint of that name, with the given audited sha: the
     * version of the stage's commits the audit saw (28i R1.1 P107a).
     */
    static void signOffCheckpoint(Sprint sprint, String checkpoint, String auditedSha) {
        record(sprint, Audit.Gate.CHECKPOINT, checkpoint, Audit.Verdict.SIGN_OFF, auditedSha, new Audit.Hired("fixture"));
    }

    /** Records one audit on {@code sprint} in the next round of its gate and checkpoint. */
    public static void record(Sprint sprint, Audit.Gate gate, String checkpoint, Audit.Verdict verdict, String auditedSha, Audit.Source source) {
        record(sprint, gate, checkpoint, verdict, "", auditedSha, source);
    }

    /** Records one audit on {@code sprint} in the next round of its gate and checkpoint, with the sha of the baseline it was held against (28i R1.1 P106). */
    static void record(Sprint sprint, Audit.Gate gate, String checkpoint, Audit.Verdict verdict, String baselineSha, String auditedSha,
        Audit.Source source) {
        int round = sprint.nextRound(gate, checkpoint);
        String id = gate + ":" + checkpoint + "#" + round;
        sprint.recordAudit(new Audit(id, gate, checkpoint, round, verdict, baselineSha, auditedSha, AUDITED_AT, source));
    }

    /** Runs git with the arguments in the folder (author and committer set, no signing) and answers its trimmed output; throws when git ends with a code other than 0. */
    static String git(Path folder, String... arguments) throws java.io.IOException, InterruptedException {
        java.util.List<String> command = new java.util.ArrayList<>(java.util.List.of("git", "-C", folder.toString(), "-c", "user.name=t", "-c",
            "user.email=t@t", "-c", "commit.gpgsign=false"));
        command.addAll(java.util.List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
        if (process.waitFor() != 0) {
            throw new java.io.IOException("git " + String.join(" ", arguments) + ": " + output);
        }
        return output;
    }

    /** The SHA-256 (hex) of the file's bytes, or the empty string for no document or one that cannot be read. */
    public static String shaOf(String document) {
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
