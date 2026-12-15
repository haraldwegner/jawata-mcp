package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 Stage 2 repair R-E2 (finding F7): an imported checkpoint audit of a stage that names a repository counts after his {@code sign_import}
 * for the commits it was imported on, and for no other commits.
 */
class AuditLockImportedCheckpointRepositoryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** A git repository with one commit, created in the test's own temporary folder. */
    private Path repositoryWithACommit() throws Exception {
        Path folder = Files.createDirectory(scratch.resolve("stage-repository"));
        AuditFixtures.git(folder, "init");
        AuditFixtures.git(folder, "commit", "--allow-empty", "-m", "x");
        return folder;
    }

    /** Sprint 28p with stage S1 of checkpoint C1 that names the repository, its two plan checks passed. */
    private Sprint sprintWhoseStageNames(Path repository) {
        return stageNamingTheRepository(record.addSprint("28p"), repository);
    }

    /** The given sprint, 28p, with stage S1 of checkpoint C1 that names the repository, its two plan checks passed. */
    private Sprint stageNamingTheRepository(Sprint sprint, Path repository) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < 2; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("work", "", chain);
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "", List.of(repository.toString()));
        record.attach(plan, "28p", "S1");
        return sprint;
    }

    /** His command add_audit_from_file: imports a SIGN-OFF audit file of checkpoint C1 into sprint 28p. */
    private boolean importASignOffOfC1() throws Exception {
        Path file = Files.writeString(scratch.resolve("checkpoint-audit.md"), "VERDICT: SIGN-OFF\n");
        return record.addAuditFromFile(Channel.HOST, "28p", Gate.CHECKPOINT, "C1", file.toString(), 0).applied();
    }

    private AuditDisplay.State rowOfTheCheckpointAudit() {
        return record.stageAudit("28p", "S1").orElseThrow().state();
    }

    @Test
    void anImportedCheckpointAuditOfAStageWithARepositoryCountsOnceHeSignedIt() throws Exception {
        sprintWhoseStageNames(repositoryWithACommit());
        boolean imported = importASignOffOfC1();
        boolean closedUnsigned = record.stageClosed("28p", "S1");
        AuditDisplay.State rowUnsigned = rowOfTheCheckpointAudit();
        boolean signed = record.signImport(Channel.HOST, "28p").applied();
        boolean closedSigned = record.stageClosed("28p", "S1");
        AuditDisplay.State rowSigned = rowOfTheCheckpointAudit();

        assertAll(
            () -> assertTrue(imported, "the audit file is imported"),
            () -> assertFalse(closedUnsigned, "unsigned import: not closed"),
            () -> assertEquals(AuditDisplay.State.importedUnsigned, rowUnsigned, "unsigned import: row"),
            () -> assertTrue(signed, "sign_import applied"),
            () -> assertTrue(closedSigned, "signed import: closed"),
            () -> assertEquals(AuditDisplay.State.imported, rowSigned, "signed import: row"));
    }

    @Test
    void anotherCommitAfterTheSignedImportMakesItAnAuditOfAnotherVersion() throws Exception {
        Path repository = repositoryWithACommit();
        sprintWhoseStageNames(repository);
        importASignOffOfC1();
        record.signImport(Channel.HOST, "28p");
        boolean closedBefore = record.stageClosed("28p", "S1");
        AuditFixtures.git(repository, "commit", "--allow-empty", "-m", "y");
        boolean closedAfter = record.stageClosed("28p", "S1");
        AuditDisplay.State rowAfter = rowOfTheCheckpointAudit();

        assertAll(
            () -> assertTrue(closedBefore, "closed on the commits it was imported on"),
            () -> assertFalse(closedAfter, "not closed after one more commit"),
            () -> assertEquals(AuditDisplay.State.otherVersion, rowAfter, "row after one more commit"));
    }

    @Test
    void aHiredCheckpointAuditOfTheRepositorysHeadStillClosesTheStage() throws Exception {
        Path repository = repositoryWithACommit();
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        Sprint sprint = record.addSprint("28p", plans, null);
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28p");
        AuditFixtures.signOffRawSpec(sprint);
        boolean specSigned = record.signOff(Channel.HOST, "28p", ProjectRecord.DocumentStep.SPEC).applied();
        stageNamingTheRepository(sprint, repository);
        AuditOrder order = record.auditOrder(new AuditOrder("28p", Gate.CHECKPOINT, "C1")).order();
        boolean written = record.auditHireEnded("hire-1", "spec-auditor", order, "The audit holds.\nVERDICT: SIGN-OFF\n").applied();
        boolean closed = record.stageClosed("28p", "S1");
        AuditDisplay.State row = rowOfTheCheckpointAudit();

        assertAll(
            () -> assertTrue(specSigned, "the spec is signed"),
            () -> assertTrue(written, "the hired audit is written"),
            () -> assertTrue(closed, "closed"),
            () -> assertEquals(AuditDisplay.State.signed, row, "row"));
    }
}
