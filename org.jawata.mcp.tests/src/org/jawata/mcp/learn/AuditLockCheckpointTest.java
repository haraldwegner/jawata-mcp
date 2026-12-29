package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 P104: a stage with a checkpoint is closed only when its plans have all passed and its checkpoint audit lock is open; a stage with no
 * checkpoint owes no audit.
 */
class AuditLockCheckpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Audit.Source HIRED = new Audit.Hired("hire-1");

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** A plan of two checked steps entered into the ledger of the record, with {@code passed} of them passed. */
    private PlanId planOf(String name, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < 2; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /** Where the sprint's approved plan is written: since 28i R1.1 (B2 cut, E3) a run builds no stage that no approved plan holds. */
    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path planFolder;

    /** Sprint 28p with one stage S1 of that checkpoint (empty for none), one plan under it with {@code passed} of its two checks passed. */
    private Sprint sprintWithStage(String checkpoint, int passed) {
        Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", checkpoint, false, "");
        ApprovedPlan.heldBy(sprint, planFolder);
        record.attach(planOf("work", passed), "28p", "S1");
        return sprint;
    }

    @Test
    @DisplayName("P104 C1: a stage with a checkpoint whose plans have all passed and that has no audit is not closed")
    void aStageWithNoAuditIsNotClosed() {
        sprintWithStage("C1", 2);

        assertFalse(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("P104 C2: the same stage after a counting SIGN_OFF audit of its checkpoint is closed")
    void aSignedAuditClosesTheStage() {
        Sprint sprint = sprintWithStage("C1", 2);
        AuditFixtures.signOffCheckpoint(sprint, "C1");

        assertTrue(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("P104 C3: a REFUSE audit of the checkpoint leaves the stage not closed, and the latest audit rules in both orders")
    void theLatestAuditRules() {
        Sprint refused = sprintWithStage("C1", 2);
        AuditFixtures.record(refused, Gate.CHECKPOINT, "C1", Verdict.REFUSE, "", HIRED);
        boolean closedAfterRefuse = record.stageClosed("28p", "S1");
        AuditFixtures.record(refused, Gate.CHECKPOINT, "C1", Verdict.SIGN_OFF, "", HIRED);
        boolean closedAfterSignOff = record.stageClosed("28p", "S1");
        AuditFixtures.record(refused, Gate.CHECKPOINT, "C1", Verdict.REFUSE, "", HIRED);
        boolean closedAfterRefuseAgain = record.stageClosed("28p", "S1");

        assertAll(
            () -> assertFalse(closedAfterRefuse, "REFUSE alone"),
            () -> assertTrue(closedAfterSignOff, "SIGN_OFF after REFUSE"),
            () -> assertFalse(closedAfterRefuseAgain, "REFUSE after SIGN_OFF"));
    }

    @Test
    @DisplayName("P104 C4: a SIGN_OFF audit of another checkpoint's name does not close the stage")
    void anotherCheckpointsAuditDoesNotClose() {
        Sprint sprint = sprintWithStage("C1", 2);
        AuditFixtures.signOffCheckpoint(sprint, "C2");

        assertFalse(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("P104 C5: a stage with no checkpoint whose plans have all passed is closed with no audit at all")
    void aStageWithNoCheckpointOwesNoAudit() {
        sprintWithStage("", 2);

        assertTrue(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("P104 C6: a stage with a checkpoint and a signed audit but plans not all passed is not closed")
    void plansNotAllPassedKeepTheStageOpen() {
        Sprint sprint = sprintWithStage("C1", 1);
        AuditFixtures.signOffCheckpoint(sprint, "C1");

        assertFalse(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("P104 C7: an imported audit of a found sprint, not yet signed, does not close the stage, and the same audit after the import by order does")
    void anImportedAuditClosesOnlyWhenSigned() throws java.io.IOException {
        ImportOrderInWork.importOrderInWork(record);
        java.nio.file.Path auditFile = java.nio.file.Files.writeString(planFolder.resolve("audit.md"), "VERDICT: SIGN-OFF\n");
        ProjectRecord.Answer found = record.found("28p", ProjectRecord.Documents.none(),
            List.of(new ProjectRecord.FoundStage("S1", "", "first", "from the plan", "C1", false, "", List.of())),
            List.of(new ProjectRecord.FoundAudit(Gate.CHECKPOINT, "C1", auditFile.toString(), 0)), List.of(), List.of(), null, null, null);
        ApprovedPlan.heldBy(record.sprint("28p").orElseThrow(), planFolder);
        record.attach(planOf("work", 2), "28p", "S1");
        boolean closedUnsigned = record.stageClosed("28p", "S1");
        boolean signed = record.importedByOrder("28p").applied();
        boolean closedSigned = record.stageClosed("28p", "S1");

        assertAll(
            () -> assertTrue(found.applied(), "the sprint was found with the audit file"),
            () -> assertFalse(closedUnsigned, "unsigned import"),
            () -> assertTrue(signed, "import by order applied"),
            () -> assertTrue(closedSigned, "signed import"));
    }

    @Test
    @DisplayName("P104 C8: an audit with the verdict NONE does not close the stage")
    void aVerdictNoneDoesNotClose() {
        Sprint sprint = sprintWithStage("C1", 2);
        AuditFixtures.record(sprint, Gate.CHECKPOINT, "C1", Verdict.NONE, "", HIRED);

        assertFalse(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("P104 C11: a marked stage with all plans passed and an unaudited checkpoint still has work, so the run goes on; after the signed audit the walk ends as it did before")
    void aMarkedStageWithAnUnauditedCheckpointKeepsTheRunGoing() {
        Sprint sprint = sprintWithStage("C1", 2);
        sprint.mark(Channel.HOST, "S1");
        Run run = new Run();
        Optional<String> before = record.whyTheRunStops(run);
        AuditFixtures.signOffCheckpoint(sprint, "C1");
        Optional<String> after = record.whyTheRunStops(run);

        assertAll(
            () -> assertEquals(Optional.empty(), before, "the stage still has work: the run goes on"),
            () -> assertEquals(Optional.of("no marked stage has work left"), after, "no stage has work after the audit"));
    }

    @Test
    @DisplayName("P104 C11b: after the signed audit the walk reaches the next stage, a release stage with no order, as it did before P104")
    void afterTheAuditTheWalkReachesTheNextStage() {
        Sprint sprint = sprintWithStage("C1", 2);
        sprint.addStage("S2", "S1", "second", "from the plan", "", true, "advised");
        sprint.mark(Channel.HOST, "S1");
        Run run = new Run();
        Optional<String> before = record.whyTheRunStops(run);
        AuditFixtures.signOffCheckpoint(sprint, "C1");
        Optional<String> after = record.whyTheRunStops(run);

        assertAll(
            () -> assertEquals(Optional.empty(), before, "S1 still has work: the run goes on"),
            () -> assertEquals(Optional.of("28p S2 waits for your release"), after, "S1 is closed; the walk reaches S2"));
    }

    @Test
    @DisplayName("P104 C10: the snapshot lists the unaudited stage as waiting and not closed, after the signed audit as ready, waiting for him and closed, and after his order as ordered")
    void theSnapshotFollowsTheCheckpointLock() {
        Sprint sprint = sprintWithStage("C1", 2);
        sprint.chooseRelease(Channel.HOST, "S1", true);
        JsonNode unaudited = ProjectSnapshot.of(record);
        AuditFixtures.signOffCheckpoint(sprint, "C1");
        JsonNode audited = ProjectSnapshot.of(record);
        boolean ordered = record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, Instant.parse("2026-12-13T10:00:00Z")).applied();
        JsonNode afterOrder = ProjectSnapshot.of(record);

        assertAll(
            () -> assertTrue(unaudited.path("closed").isEmpty(), "unaudited: closed " + unaudited.path("closed")),
            () -> assertEquals(List.of("waiting"), unaudited.path("releases").findValuesAsText("state"), "unaudited: release row"),
            () -> assertTrue(unaudited.path("waitingForYou").isEmpty(), "unaudited: waitingForYou"),
            () -> assertEquals(List.of("S1"), audited.path("closed").findValuesAsText("stage"), "audited: closed"),
            () -> assertEquals(List.of("ready"), audited.path("releases").findValuesAsText("state"), "audited: release row"),
            () -> assertEquals(List.of("S1"), audited.path("waitingForYou").findValuesAsText("stage"), "audited: waitingForYou"),
            () -> assertTrue(ordered, "the order is given"),
            () -> assertEquals(List.of("ordered"), afterOrder.path("releases").findValuesAsText("state"), "ordered: release row"),
            () -> assertTrue(afterOrder.path("waitingForYou").isEmpty(), "ordered: waitingForYou"));
    }

    @Test
    @DisplayName("P104 C9: an unknown sprint or an unknown stage answers false")
    void anUnknownSprintOrStageIsNotClosed() {
        sprintWithStage("", 2);

        assertAll(
            () -> assertFalse(record.stageClosed("no such sprint", "S1"), "unknown sprint"),
            () -> assertFalse(record.stageClosed("28p", "no such stage"), "unknown stage"));
    }
}
