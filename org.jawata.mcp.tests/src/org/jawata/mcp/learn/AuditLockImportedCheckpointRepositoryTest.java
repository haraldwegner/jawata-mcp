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
 * 28i R1.1 Stage 2 repair R-E2 (finding F7): an imported checkpoint audit of a stage that names a repository counts after the import by order signed it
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

    /** The given sprint, 28p, with stage S1 of checkpoint C1 that names the repository, its two plan checks passed. */
    private Sprint stageNamingTheRepository(Sprint sprint, Path repository) {
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "", List.of(repository.toString()));
        record.attach(passedPlan(), "28p", "S1");
        return sprint;
    }

    /** A plan of two checked steps entered into the ledger of the record, both passed. */
    private PlanId passedPlan() {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < 2; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("work", "", chain);
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /**
     * Sprint 28p is found (the sprint_found call) with stage S1 of checkpoint C1 that names the repository, its two plan checks passed, and one
     * SIGN-OFF audit file of checkpoint C1, which stays unsigned until the import by order. Answers whether the sprint was found.
     */
    private boolean foundWithASignOffOfC1(Path repository) throws Exception {
        Path file = Files.writeString(scratch.resolve("checkpoint-audit.md"), "VERDICT: SIGN-OFF\n");
        boolean found = record.found("28p", ProjectRecord.Documents.none(),
            List.of(new ProjectRecord.FoundStage("S1", "", "first", "from the plan", "C1", false, "", List.of(repository.toString()))),
            List.of(new ProjectRecord.FoundAudit(Gate.CHECKPOINT, "C1", file.toString(), 0)), List.of(), List.of(), null, null, null).applied();
        record.attach(passedPlan(), "28p", "S1");
        return found;
    }

    private AuditDisplay.State rowOfTheCheckpointAudit() {
        return record.stageAudit("28p", "S1").orElseThrow().state();
    }

    @Test
    void anImportedCheckpointAuditOfAStageWithARepositoryCountsOnceHeSignedIt() throws Exception {
        boolean imported = foundWithASignOffOfC1(repositoryWithACommit());
        boolean closedUnsigned = record.stageClosed("28p", "S1");
        AuditDisplay.State rowUnsigned = rowOfTheCheckpointAudit();
        ImportOrderInWork.importOrderInWork(record);
        boolean signed = record.importedByOrder("28p").applied();
        boolean closedSigned = record.stageClosed("28p", "S1");
        AuditDisplay.State rowSigned = rowOfTheCheckpointAudit();

        assertAll(
            () -> assertTrue(imported, "the audit file is imported"),
            () -> assertFalse(closedUnsigned, "unsigned import: not closed"),
            () -> assertEquals(AuditDisplay.State.importedUnsigned, rowUnsigned, "unsigned import: row"),
            () -> assertTrue(signed, "import by order applied"),
            () -> assertTrue(closedSigned, "signed import: closed"),
            () -> assertEquals(AuditDisplay.State.imported, rowSigned, "signed import: row"));
    }

    @Test
    void anotherCommitAfterTheSignedImportMakesItAnAuditOfAnotherVersion() throws Exception {
        Path repository = repositoryWithACommit();
        foundWithASignOffOfC1(repository);
        ImportOrderInWork.importOrderInWork(record);
        record.importedByOrder("28p");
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
