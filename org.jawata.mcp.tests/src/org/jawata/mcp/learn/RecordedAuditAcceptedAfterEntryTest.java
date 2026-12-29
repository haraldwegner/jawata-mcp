package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.SignOffEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.3 S4 group D, D6: the auditors check the central document. A plan or checkpoint audit order is composed once the spec has a sign-off entry,
 * whichever way the entry came in (his click, his words typed in the chat, a sign-off line imported from a file), and refused before it; a checkpoint
 * audit order needs the sprint to hold the stage that carries the checkpoint.
 */
class RecordedAuditAcceptedAfterEntryTest {

    private static final Instant AT = Instant.parse("2026-12-29T12:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private ProjectRecord record;

    /** A clock that stands still. */
    private static final class FixedClock extends Clock {
        @java.lang.Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @java.lang.Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @java.lang.Override
        public Instant instant() {
            return AT;
        }
    }

    @BeforeEach
    void aRecordKeptInAFile() {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), new FixedClock());
        ledger.getPlanRecordFile().keepRecord(record, scratch.resolve("project-control.json"));
    }

    private static AuditOrder asked(Gate gate, String checkpoint) {
        return new AuditOrder("28k", gate, checkpoint);
    }

    /** A sprint 28k with real spec and plan documents in a plans folder of the scratch directory. */
    private Sprint cutSprint() throws Exception {
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        Sprint sprint = record.addSprint("28k", plans, null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k");
        return sprint;
    }

    /** The stage S1 that carries the checkpoint C1, with one repository that holds a commit. */
    private void addTheStageOfC1(Sprint sprint) throws Exception {
        Path repository = Files.createDirectory(scratch.resolve("repository"));
        AuditFixtures.git(repository, "init");
        AuditFixtures.git(repository, "commit", "--allow-empty", "-m", "x");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "", List.of(repository.toString()));
    }

    /** A found sprint 28k with a spec and a plan document and one sign-off line of the spec, held: no order is in work, so it makes no entry yet. */
    private void foundSprintWithASignOffLine() throws Exception {
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", "28k");
        Path spec = Files.writeString(scratch.resolve("spec.md"), "the spec of 28k");
        Path plan = Files.writeString(scratch.resolve("plan.md"), "the plan of 28k");
        call.putObject("documents").put("spec", spec.toString()).put("plan", plan.toString());
        call.withArray("signOffs").addObject().put("documentStep", "SPEC").put("file", Files.writeString(scratch.resolve("signoff.md"), "signed").toString())
            .put("date", "2026-12-20").put("words", "Harald: the spec is signed");
        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(call);
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
    }

    /** The audit orders of the plan and of the checkpoint C1 are refused before the entry, with the sentence that names the unsigned spec. */
    private void assertRefusedAsUnsigned() {
        AuditOrder.Result plan = record.auditOrder(asked(Gate.SPEC_PLAN, ""));
        AuditOrder.Result checkpoint = record.auditOrder(asked(Gate.CHECKPOINT, "C1"));
        assertAll(
            () -> assertEquals("the plan is audited against the signed spec; 28k's spec is not signed", plan.refusal()),
            () -> assertEquals("the checkpoint is audited against the signed spec; 28k's spec is not signed", checkpoint.refusal()),
            () -> assertTrue(plan.refused() && checkpoint.refused(), "no order is composed"));
    }

    /** The same orders are composed after the entry, against the version the entry holds. */
    private void assertComposedAgainst(SignOffEntry entry) {
        AuditOrder.Result plan = record.auditOrder(asked(Gate.SPEC_PLAN, ""));
        AuditOrder.Result checkpoint = record.auditOrder(asked(Gate.CHECKPOINT, "C1"));
        assertAll(
            () -> assertFalse(plan.refused(), plan.refusal()),
            () -> assertFalse(checkpoint.refused(), checkpoint.refusal()),
            () -> assertTrue(plan.order().composed() && checkpoint.order().composed()),
            () -> assertEquals(entry.sha256(), plan.order().baselineSha()),
            () -> assertEquals(entry.at(), plan.order().baselineSignedAt()),
            () -> assertEquals(entry.sha256(), checkpoint.order().baselineSha()),
            () -> assertEquals(entry.at(), checkpoint.order().baselineSignedAt()));
    }

    @Test
    @DisplayName("an entry of the way VIEW (his click) lets a plan and a checkpoint audit order be composed, and before it they are refused as audited against an unsigned spec")
    void anEntryByHisClickOpensThePlanAndCheckpointOrders() throws Exception {
        Sprint sprint = cutSprint();
        addTheStageOfC1(sprint);
        assertRefusedAsUnsigned();

        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28k", DocumentStep.SPEC).applied(), "CONTROL: the click signed the spec");

        SignOffEntry entry = sprint.documentStep(DocumentStep.SPEC).entries().get(0);
        assertAll(
            () -> assertEquals(SignOffEntry.Way.VIEW, entry.way()),
            () -> assertComposedAgainst(entry));
    }

    @Test
    @DisplayName("an entry of the way CHAT (signOffTyped) lets a plan and a checkpoint audit order be composed, and before it they are refused as audited against an unsigned spec")
    void anEntryTypedInTheChatOpensThePlanAndCheckpointOrders() throws Exception {
        Sprint sprint = cutSprint();
        addTheStageOfC1(sprint);
        assertRefusedAsUnsigned();

        assertTrue(record.signOffTyped("28k", DocumentStep.SPEC, "Sign off the spec, I read it.").applied(), "CONTROL: main entered his typed words");

        SignOffEntry entry = sprint.documentStep(DocumentStep.SPEC).entries().get(0);
        assertAll(
            () -> assertEquals(SignOffEntry.Way.CHAT, entry.way()),
            () -> assertComposedAgainst(entry));
    }

    @Test
    @DisplayName("an entry of the way FILE (an imported sign-off line) lets a plan and a checkpoint audit order be composed, and before it they are refused as audited against an unsigned spec")
    void anEntryImportedFromAFileOpensThePlanAndCheckpointOrders() throws Exception {
        foundSprintWithASignOffLine();
        Sprint sprint = record.sprint("28k").orElseThrow();
        addTheStageOfC1(sprint);
        assertRefusedAsUnsigned();

        ImportOrderInWork.importOrderInWork(record);
        assertTrue(record.importedByOrder("28k").applied(), "CONTROL: the Import order took the found sprint open");

        SignOffEntry entry = sprint.documentStep(DocumentStep.SPEC).entries().get(0);
        assertAll(
            () -> assertEquals(SignOffEntry.Way.FILE, entry.way()),
            () -> assertComposedAgainst(entry));
    }

    @Test
    @DisplayName("a checkpoint audit order is composed once the sprint has the stage with that checkpoint, and refused with '<name> has no stage with checkpoint <c>' otherwise")
    void aCheckpointOrderNeedsTheStageThatCarriesTheCheckpoint() throws Exception {
        Sprint sprint = cutSprint();
        assertTrue(record.signOffTyped("28k", DocumentStep.SPEC, "Sign off the spec.").applied(), "CONTROL: the spec is signed");

        AuditOrder.Result without = record.auditOrder(asked(Gate.CHECKPOINT, "C1"));
        addTheStageOfC1(sprint);
        AuditOrder.Result with = record.auditOrder(asked(Gate.CHECKPOINT, "C1"));

        assertAll(
            () -> assertEquals("28k has no stage with checkpoint C1", without.refusal()),
            () -> assertTrue(without.refused()),
            () -> assertFalse(with.refused(), with.refusal()),
            () -> assertEquals("C1", with.order().checkpoint()));
    }
}
