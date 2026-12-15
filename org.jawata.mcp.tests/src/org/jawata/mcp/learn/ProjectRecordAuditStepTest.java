package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Hired;
import org.jawata.mcp.learn.Audit.Imported;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 28i R1.1 stage 2, P4b: the AUDIT phase of a sprint is worked out from its audits, never from the state stored for it. */
class ProjectRecordAuditStepTest {

    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");
    private static final String SIGN_OFF = "The spec holds.\nVERDICT: SIGN-OFF\n";
    private static final String REFUSE = "Clauses are open.\nVERDICT: REFUSE\n";

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** A sprint whose spec file holds some text. */
    private Sprint sprintWithSpec(Path scratch) throws Exception {
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        Sprint sprint = record.addSprint("28k", plans, null);
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k");
        return sprint;
    }

    private static String shaOf(Sprint sprint) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(sprint.documents().spec())));
        return HexFormat.of().formatHex(digest);
    }

    private void hiredAudit(String hireId, Gate gate, String answer) {
        record.auditHireEnded(hireId, "spec-auditor", new AuditOrder("28k", gate, ""), answer);
    }

    private static Audit importedRaw(int round, Verdict verdict, String auditedSha, Instant signedAt) {
        return new Audit("RAW_SPEC#" + round, Gate.RAW_SPEC, "", round, verdict, "", auditedSha, AT, new Imported("audit.md", "f" + round, signedAt));
    }

    private static DocumentStepState auditState(Sprint sprint) {
        return sprint.documentStep(DocumentStep.AUDIT).state();
    }

    @Test
    @DisplayName("a sprint with no audits has its AUDIT phase not started")
    void noAuditsIsNotStarted(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);

        assertEquals(DocumentStepState.NOT_STARTED, auditState(sprint));
    }

    @Test
    @DisplayName("a hired RAW_SPEC sign-off of the spec as it is now makes AUDIT done")
    void aHiredSignOffOfTheCurrentSpecIsDone(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);

        hiredAudit("h1", Gate.RAW_SPEC, SIGN_OFF);

        assertEquals(DocumentStepState.DONE, auditState(sprint));
    }

    @Test
    @DisplayName("the same sign-off after the spec file was changed leaves AUDIT in progress")
    void aSpecChangedAfterTheSignOffIsInProgress(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);
        hiredAudit("h1", Gate.RAW_SPEC, SIGN_OFF);

        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k, edited after the audit");

        assertEquals(DocumentStepState.IN_PROGRESS, auditState(sprint));
    }

    @Test
    @DisplayName("a hired REFUSE leaves AUDIT in progress")
    void aHiredRefuseIsInProgress(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);

        hiredAudit("h1", Gate.RAW_SPEC, REFUSE);

        assertEquals(DocumentStepState.IN_PROGRESS, auditState(sprint));
    }

    @Test
    @DisplayName("a hired audit with no readable verdict leaves AUDIT in progress")
    void aHiredAuditWithNoVerdictIsInProgress(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);

        hiredAudit("h1", Gate.RAW_SPEC, "I looked at it and have thoughts.");

        assertEquals(Verdict.NONE, sprint.audits().get(0).verdict());
        assertEquals(DocumentStepState.IN_PROGRESS, auditState(sprint));
    }

    @Test
    @DisplayName("the latest audit decides: sign-off then refuse is in progress")
    void signOffThenRefuseIsInProgress(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);

        hiredAudit("h1", Gate.RAW_SPEC, SIGN_OFF);
        hiredAudit("h2", Gate.RAW_SPEC, REFUSE);

        assertEquals(DocumentStepState.IN_PROGRESS, auditState(sprint));
    }

    @Test
    @DisplayName("the latest audit decides: refuse then sign-off is done")
    void refuseThenSignOffIsDone(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);

        hiredAudit("h1", Gate.RAW_SPEC, REFUSE);
        hiredAudit("h2", Gate.RAW_SPEC, SIGN_OFF);

        assertEquals(DocumentStepState.DONE, auditState(sprint));
    }

    @Test
    @DisplayName("an imported sign-off counts once signed and only for the spec it saw (one sprint, the latest decides)")
    void anImportedSignOffNeedsHisSignatureAndTheSameSpec(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);
        String sha = shaOf(sprint);

        sprint.recordAudit(importedRaw(1, Verdict.SIGN_OFF, sha, null));
        assertEquals(DocumentStepState.IN_PROGRESS, auditState(sprint), "unsigned: it does not count");

        sprint.recordAudit(importedRaw(2, Verdict.SIGN_OFF, sha, AT));
        assertEquals(DocumentStepState.DONE, auditState(sprint), "signed, the spec as it was audited");

        sprint.recordAudit(importedRaw(3, Verdict.SIGN_OFF, "another-sha", AT));
        assertEquals(DocumentStepState.IN_PROGRESS, auditState(sprint), "signed, but of another spec");
    }

    @Test
    @DisplayName("a SPEC_PLAN audit and a CHECKPOINT audit do not move the AUDIT phase")
    void otherGatesDoNotMoveTheAuditStep(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);
        String sha = shaOf(sprint);

        sprint.recordAudit(new Audit("SPEC_PLAN#1", Gate.SPEC_PLAN, "", 1, Verdict.SIGN_OFF, "", sha, AT, new Hired("h1")));
        sprint.recordAudit(new Audit("CHECKPOINT:C1#1", Gate.CHECKPOINT, "C1", 1, Verdict.SIGN_OFF, "", sha, AT, new Hired("h2")));

        assertEquals(DocumentStepState.NOT_STARTED, auditState(sprint));
    }

    @Test
    @DisplayName("a stored DONE of AUDIT with no audits answers not started and keeps the document given")
    void theStoredStateOfAuditIsIgnored(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);

        sprint.setDocumentStep(DocumentStep.AUDIT, "the-audit.md", DocumentStepState.DONE);

        assertEquals(new DocumentStepEntry("the-audit.md", DocumentStepState.NOT_STARTED), sprint.documentStep(DocumentStep.AUDIT));
    }

    @Test
    @DisplayName("a sign-off whose audited sha is empty (the spec file is missing) is never done")
    void anEmptyAuditedShaIsNeverDone(@TempDir Path scratch) throws Exception {
        Sprint sprint = sprintWithSpec(scratch);
        Files.delete(Path.of(sprint.documents().spec()));

        hiredAudit("h1", Gate.RAW_SPEC, SIGN_OFF);

        assertEquals("", sprint.audits().get(0).auditedSha());
        assertEquals(DocumentStepState.IN_PROGRESS, auditState(sprint));
    }
}
