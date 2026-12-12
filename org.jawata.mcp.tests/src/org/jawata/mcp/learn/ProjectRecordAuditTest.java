package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Hired;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.Test;

/** 28i R1.1 stage 2, P4a: a sprint holds its audits in the order recorded and answers the latest of a gate and checkpoint. */
class ProjectRecordAuditTest {

    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    private static Audit auditOf(Gate gate, String checkpoint, int round, Verdict verdict) {
        return new Audit(gate.name() + "#" + round, gate, checkpoint, round, verdict, "", "", AT, new Hired("h" + round));
    }

    @Test
    void aSprintWithNoAuditsAnswersNothingForEveryGate() {
        Sprint sprint = ProjectRecord.inMemory().addSprint("28k");

        assertTrue(sprint.audits().isEmpty());
        for (Gate gate : Gate.values()) {
            assertEquals(Optional.empty(), sprint.auditFor(gate, ""));
        }
    }

    @Test
    void auditsAnswersACopyThatCannotBeChangedAndDoesNotGrow() {
        Sprint sprint = ProjectRecord.inMemory().addSprint("28k");
        sprint.recordAudit(auditOf(Gate.RAW_SPEC, "", 1, Verdict.REFUSE));

        List<Audit> held = sprint.audits();
        assertThrows(UnsupportedOperationException.class, () -> held.add(auditOf(Gate.RAW_SPEC, "", 9, Verdict.NONE)));
        sprint.recordAudit(auditOf(Gate.RAW_SPEC, "", 2, Verdict.SIGN_OFF));

        assertEquals(1, held.size(), "the copy taken earlier does not grow");
        assertEquals(2, sprint.audits().size());
        assertEquals(List.of(1, 2), sprint.audits().stream().map(Audit::round).toList(), "the order recorded");
    }

    @Test
    void auditForAnswersTheLatestAuditOfAGate() {
        Sprint sprint = ProjectRecord.inMemory().addSprint("28k");
        sprint.recordAudit(auditOf(Gate.RAW_SPEC, "", 1, Verdict.REFUSE));
        Audit second = auditOf(Gate.RAW_SPEC, "", 2, Verdict.SIGN_OFF);
        sprint.recordAudit(second);

        assertEquals(Optional.of(second), sprint.auditFor(Gate.RAW_SPEC, ""));
    }

    @Test
    void auditForKeepsTheCheckpointsApart() {
        Sprint sprint = ProjectRecord.inMemory().addSprint("28k");
        Audit c1 = auditOf(Gate.CHECKPOINT, "C1", 1, Verdict.REFUSE);
        Audit c2 = auditOf(Gate.CHECKPOINT, "C2", 1, Verdict.SIGN_OFF);
        sprint.recordAudit(c1);
        sprint.recordAudit(c2);

        assertEquals(Optional.of(c1), sprint.auditFor(Gate.CHECKPOINT, "C1"));
        assertEquals(Optional.of(c2), sprint.auditFor(Gate.CHECKPOINT, "C2"));
        assertEquals(Optional.empty(), sprint.auditFor(Gate.CHECKPOINT, "C3"));
    }

    @Test
    void auditForKeepsTheGatesApart() {
        Sprint sprint = ProjectRecord.inMemory().addSprint("28k");
        Audit raw = auditOf(Gate.RAW_SPEC, "", 1, Verdict.SIGN_OFF);
        sprint.recordAudit(raw);

        assertEquals(Optional.of(raw), sprint.auditFor(Gate.RAW_SPEC, ""));
        assertEquals(Optional.empty(), sprint.auditFor(Gate.SPEC_PLAN, ""));
    }

    @Test
    void aNullCheckpointReadsAsTheEmptyString() {
        Sprint sprint = ProjectRecord.inMemory().addSprint("28k");
        Audit raw = auditOf(Gate.RAW_SPEC, "", 1, Verdict.SIGN_OFF);
        sprint.recordAudit(raw);

        assertEquals(Optional.of(raw), sprint.auditFor(Gate.RAW_SPEC, null));
    }

    private static final String SIGN_OFF = "The spec holds.\nVERDICT: SIGN-OFF\n";

    /** A sprint with real, different brainstorm, spec and plan documents in a folder of the scratch directory. */
    private static Sprint cutSprint(ProjectRecord record, java.nio.file.Path scratch) throws java.io.IOException {
        java.nio.file.Path plans = java.nio.file.Files.createDirectory(scratch.resolve("plans"));
        Sprint sprint = record.addSprint("28k", plans, null);
        java.nio.file.Files.writeString(java.nio.file.Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k");
        java.nio.file.Files.writeString(java.nio.file.Path.of(sprint.documents().spec()), "the spec of 28k");
        java.nio.file.Files.writeString(java.nio.file.Path.of(sprint.documents().plan()), "the plan of 28k");
        return sprint;
    }

    /** The SHA-256 of a file's bytes, computed here and not through the production helper. */
    private static String shaOf(String path) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)));
        return java.util.HexFormat.of().formatHex(digest);
    }

    private static AuditOrder orderOf(Gate gate, String checkpoint) {
        return new AuditOrder("28k", gate, checkpoint);
    }

    @Test
    void aSpecAuditorHiresEndForRawSpecWritesOneHiredAuditThatCounts(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        ProjectRecord.Answer answer = record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), SIGN_OFF);

        assertEquals(new ProjectRecord.Answer(true, ""), answer);
        assertEquals(1, sprint.audits().size());
        Audit written = sprint.audits().get(0);
        assertEquals(new Hired("hire-1"), written.source());
        assertEquals(Verdict.SIGN_OFF, written.verdict());
        assertEquals(1, written.round());
        assertEquals("RAW_SPEC#1", written.id());
        assertEquals(Gate.RAW_SPEC, written.gate());
        assertEquals("", written.checkpoint());
        assertTrue(written.counts());
        assertTrue(!written.at().isBefore(Instant.now().minusSeconds(60)), "the instant is the record's clock");
    }

    @Test
    void theBoldRefuseFormIsWrittenAsRefuse(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), "**Verdict: REFUSE.** 3 clauses are open");

        assertEquals(Verdict.REFUSE, sprint.audits().get(0).verdict());
    }

    @Test
    void anAnswerWithNoVerdictLineWritesARowWhoseVerdictIsNone(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        ProjectRecord.Answer answer = record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), "I looked at it and have no verdict");

        assertEquals(true, answer.applied());
        assertEquals(1, sprint.audits().size());
        assertEquals(Verdict.NONE, sprint.audits().get(0).verdict());
        assertEquals(false, sprint.audits().get(0).counts());
    }

    @Test
    void theSecondEndForTheSameGateWritesRoundTwoAndKeepsTheFirstRow(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), "VERDICT: REFUSE");
        record.auditHireEnded("hire-2", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), SIGN_OFF);

        assertEquals(List.of("RAW_SPEC#1", "RAW_SPEC#2"), sprint.audits().stream().map(Audit::id).toList());
        assertEquals(List.of(1, 2), sprint.audits().stream().map(Audit::round).toList());
        assertEquals(Verdict.REFUSE, sprint.audits().get(0).verdict(), "the first row stays as it was");
    }

    @Test
    void eachCheckpointHasItsOwnRounds(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.CHECKPOINT, "C1"), SIGN_OFF);
        record.auditHireEnded("hire-2", "spec-auditor", orderOf(Gate.CHECKPOINT, "C2"), SIGN_OFF);
        record.auditHireEnded("hire-3", "spec-auditor", orderOf(Gate.CHECKPOINT, "C1"), SIGN_OFF);

        assertEquals(List.of("CHECKPOINT:C1#1", "CHECKPOINT:C2#1", "CHECKPOINT:C1#2"), sprint.audits().stream().map(Audit::id).toList());
        assertEquals(List.of(1, 1, 2), sprint.audits().stream().map(Audit::round).toList());
        assertEquals("CHECKPOINT:C1#2", sprint.auditFor(Gate.CHECKPOINT, "C1").orElseThrow().id());
    }

    @Test
    void theShasOfRawSpecAreTheSha256OfTheBrainstormAndTheSpecFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), SIGN_OFF);

        Audit written = sprint.audits().get(0);
        assertEquals(shaOf(sprint.documents().brainstorm()), written.baselineSha(), "no raw document: the brainstorm document is the baseline");
        assertEquals(shaOf(sprint.documents().spec()), written.auditedSha());
        assertTrue(!written.baselineSha().equals(written.auditedSha()));
    }

    @Test
    void aRawDocumentIsTheBaselineWhenTheSprintHoldsOne(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);
        java.nio.file.Path raw = java.nio.file.Files.writeString(scratch.resolve("raw.md"), "the raw working document of 28k");
        ProjectRecord.Documents held = sprint.documents();
        sprint.restoreStanding(Sprint.Standing.OPEN, new ProjectRecord.Documents(raw.toString(), held.brainstorm(), held.spec(), held.plan(), ""), "");

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), SIGN_OFF);

        assertEquals(shaOf(raw.toString()), sprint.audits().get(0).baselineSha());
    }

    @Test
    void theShasOfSpecPlanAreTheSpecAndThePlanFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.SPEC_PLAN, ""), SIGN_OFF);

        Audit written = sprint.audits().get(0);
        assertEquals("SPEC_PLAN#1", written.id());
        assertEquals(shaOf(sprint.documents().spec()), written.baselineSha());
        assertEquals(shaOf(sprint.documents().plan()), written.auditedSha());
    }

    @Test
    void aCheckpointRowHasBothShasEmpty(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.CHECKPOINT, "C1"), SIGN_OFF);

        assertEquals("", sprint.audits().get(0).baselineSha());
        assertEquals("", sprint.audits().get(0).auditedSha());
    }

    @Test
    void aDocumentThatDoesNotExistGivesAnEmptyShaAndTheRowIsStillWritten(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);
        java.nio.file.Files.delete(java.nio.file.Path.of(sprint.documents().spec()));

        ProjectRecord.Answer answer = record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), SIGN_OFF);

        assertEquals(true, answer.applied());
        assertEquals("", sprint.audits().get(0).auditedSha());
        assertEquals(shaOf(sprint.documents().brainstorm()), sprint.audits().get(0).baselineSha());
        assertEquals(Verdict.SIGN_OFF, sprint.audits().get(0).verdict());
    }

    @Test
    void aSeatThatIsNotSpecAuditorIsRefusedWithNothingWrittenAndNoListenerTold(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);
        java.util.concurrent.atomic.AtomicInteger told = new java.util.concurrent.atomic.AtomicInteger();
        record.onChanged(told::incrementAndGet);

        for (String seat : new String[] {"pm", "developer", "main", "", null}) {
            ProjectRecord.Answer answer = record.auditHireEnded("hire-1", seat, orderOf(Gate.RAW_SPEC, ""), SIGN_OFF);

            assertEquals(false, answer.applied(), "seat " + seat);
            assertTrue(answer.reason().contains("spec-auditor"), "the reason says who writes an audit: " + answer.reason());
            if (seat != null && !seat.isEmpty()) {
                assertTrue(answer.reason().contains(seat), "the reason names the seat: " + answer.reason());
            }
        }

        assertTrue(sprint.audits().isEmpty());
        assertEquals(0, told.get());
    }

    @Test
    void aBlankHireIdIsRefusedWithNothingWritten(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);
        java.util.concurrent.atomic.AtomicInteger told = new java.util.concurrent.atomic.AtomicInteger();
        record.onChanged(told::incrementAndGet);

        for (String hireId : new String[] {null, "", "   "}) {
            assertEquals(false, record.auditHireEnded(hireId, "spec-auditor", orderOf(Gate.RAW_SPEC, ""), SIGN_OFF).applied());
        }

        assertTrue(sprint.audits().isEmpty());
        assertEquals(0, told.get());
    }

    @Test
    void anUnknownSprintAndANullOrderAreRefused(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        ProjectRecord.Answer unknown = record.auditHireEnded("hire-1", "spec-auditor", new AuditOrder("28z", Gate.RAW_SPEC, ""), SIGN_OFF);
        ProjectRecord.Answer none = record.auditHireEnded("hire-1", "spec-auditor", null, SIGN_OFF);

        assertEquals(new ProjectRecord.Answer(false, "no sprint 28z"), unknown);
        assertEquals(false, none.applied());
        assertTrue(sprint.audits().isEmpty());
    }

    @Test
    void aListenerIsToldOncePerWrittenAudit(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        cutSprint(record, scratch);
        java.util.concurrent.atomic.AtomicInteger told = new java.util.concurrent.atomic.AtomicInteger();
        record.onChanged(told::incrementAndGet);

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), SIGN_OFF);
        assertEquals(1, told.get());
        record.auditHireEnded("hire-2", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), "VERDICT: REFUSE");
        assertEquals(2, told.get());
    }

    @Test
    void theWrittenRowIsInAuditsAndAuditForAnswersIt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = cutSprint(record, scratch);

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.CHECKPOINT, "C1"), SIGN_OFF);

        Audit written = sprint.audits().get(0);
        assertEquals(Optional.of(written), sprint.auditFor(Gate.CHECKPOINT, "C1"));
        assertEquals(Optional.empty(), sprint.auditFor(Gate.CHECKPOINT, "C2"));
    }

    @Test
    void anAuditWritesNoHistoryEntry(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        cutSprint(record, scratch);
        int before = record.history().size();

        record.auditHireEnded("hire-1", "spec-auditor", orderOf(Gate.RAW_SPEC, ""), SIGN_OFF);

        assertEquals(before, record.history().size());
    }
}
