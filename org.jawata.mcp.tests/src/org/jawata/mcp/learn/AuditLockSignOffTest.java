package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 P103: the spec's sign-off, the plan's approval and a checkpoint are locked until the latest audit of their own gate and checkpoint
 * counts and signs off the document as it is now; a refusal says in his words which state the audit is in.
 */
class AuditLockSignOffTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final Audit.Source HIRED = new Audit.Hired("hire-1");

    @TempDir
    Path folder;

    private ProjectRecord record;

    @BeforeEach
    void aRecordWithAFixedClock() {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** A sprint of that name with a brainstorm, a spec and a plan document, and two stages whose release choice is not made. */
    private Sprint sprintNamed(String name) throws IOException {
        Path home = Files.createDirectories(folder.resolve(name));
        Sprint sprint = record.addSprint(name);
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = home.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase + " of " + name);
            sprint.setDocumentStep(phase, document.toString(), DocumentStepState.NOT_STARTED);
        }
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        sprint.addStage("S2", "S1", "second", "from the plan", "C1", false, "");
        return sprint;
    }

    private static String specSentence(String name, String state) {
        return "the spec of " + name + " cannot be signed: its raw → spec audit is " + state + "; hire the spec-auditor with audit="
            + "{\"sprint\":\"" + name + "\",\"gate\":\"RAW_SPEC\"}, or /override " + name + " spec";
    }

    private static String planSentence(String name, String state) {
        return "the plan of " + name + " cannot be approved: its spec → plan audit is " + state + "; hire the spec-auditor with audit="
            + "{\"sprint\":\"" + name + "\",\"gate\":\"SPEC_PLAN\"}, or /override " + name + " plan";
    }

    private static String checkpointSentence(String name, String checkpoint, String stage, String state) {
        return "checkpoint " + checkpoint + " of " + name + " waits for its audit: " + state + "; hire the spec-auditor with audit="
            + "{\"sprint\":\"" + name + "\",\"gate\":\"CHECKPOINT\",\"checkpoint\":\"" + checkpoint + "\"}, or /override " + name + " checkpoint " + stage;
    }

    private static String shaOf(Sprint sprint, DocumentStep phase) {
        return AuditFixtures.shaOf(sprint.documentStep(phase).document());
    }

    private static void audit(Sprint sprint, Gate gate, Verdict verdict, String auditedSha, Audit.Source source) {
        AuditFixtures.record(sprint, gate, "", verdict, auditedSha, source);
    }

    private static Audit.Source importedUnsigned() {
        return new Audit.Imported("audit.md", "filesha", null);
    }

    private static Audit.Source importedSigned() {
        return new Audit.Imported("audit.md", "filesha", NOW);
    }

    private boolean historyHas(String command) {
        return record.history().stream().anyMatch(entry -> entry.name().equals(command));
    }

    private Answer signSpec(String name) {
        return record.signOff(Channel.HOST, name, DocumentStep.SPEC);
    }

    private Answer approve(String name) {
        return record.approvePlan(Channel.HOST, name, "");
    }

    @Test
    @DisplayName("P103 T1: a spec sign-off with no audit is refused as not audited, signs nothing and writes no history entry")
    void aSpecSignOffWithNoAuditIsRefused() throws IOException {
        Sprint sprint = sprintNamed("s");

        Answer answer = signSpec("s");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(specSentence("s", "not audited"), answer.reason()),
            () -> assertTrue(answer.reason().contains("hire the spec-auditor with audit=")),
            () -> assertTrue(answer.reason().contains("or /override s spec")),
            () -> assertFalse(answer.reason().contains("Override…")),
            () -> assertNotEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertNull(sprint.documentStep(DocumentStep.SPEC).signed()),
            () -> assertFalse(historyHas("sign_off")));
    }

    @Test
    @DisplayName("P103 T2: a spec sign-off whose latest audit is a hired REFUSE of round 2 is refused with REFUSE in round 2")
    void aSpecSignOffAfterARefuseIsRefused() throws IOException {
        Sprint sprint = sprintNamed("s");
        audit(sprint, Gate.RAW_SPEC, Verdict.REFUSE, shaOf(sprint, DocumentStep.SPEC), HIRED);
        audit(sprint, Gate.RAW_SPEC, Verdict.REFUSE, shaOf(sprint, DocumentStep.SPEC), HIRED);

        Answer answer = signSpec("s");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(specSentence("s", "REFUSE in round 2"), answer.reason()));
    }

    @Test
    @DisplayName("P103 T3: a spec sign-off whose audit signed off a version the document no longer has is refused with both short shas")
    void aSpecSignOffOnAnotherVersionIsRefused() throws IOException {
        Sprint sprint = sprintNamed("s");
        String audited = shaOf(sprint, DocumentStep.SPEC);
        audit(sprint, Gate.RAW_SPEC, Verdict.SIGN_OFF, audited, HIRED);
        Files.writeString(Path.of(sprint.documentStep(DocumentStep.SPEC).document()), "edited after the audit");
        String now = shaOf(sprint, DocumentStep.SPEC);

        Answer answer = signSpec("s");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(specSentence("s", "audited on another version (" + audited.substring(0, 12) + "), the document is now " + now.substring(0, 12)),
                answer.reason()));
    }

    @Test
    @DisplayName("P103 T4: a spec sign-off whose latest audit is an imported SIGN_OFF he has not signed is refused as imported, not yet signed")
    void aSpecSignOffOnAnUnsignedImportIsRefused() throws IOException {
        Sprint sprint = sprintNamed("s");
        audit(sprint, Gate.RAW_SPEC, Verdict.SIGN_OFF, shaOf(sprint, DocumentStep.SPEC), importedUnsigned());

        Answer answer = signSpec("s");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(specSentence("s", "imported from audit.md, not yet signed by you"), answer.reason()));
    }

    @Test
    @DisplayName("P103 T5: a spec sign-off whose latest audit is a hired verdict NONE is refused as not audited, naming the round")
    void aSpecSignOffOnAVerdictNoneIsRefused() throws IOException {
        Sprint sprint = sprintNamed("s");
        audit(sprint, Gate.RAW_SPEC, Verdict.NONE, shaOf(sprint, DocumentStep.SPEC), HIRED);

        Answer answer = signSpec("s");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(specSentence("s", "not audited (the auditor's round 1 gave no verdict)"), answer.reason()));
    }

    @Test
    @DisplayName("P103 T6: a spec sign-off with a hired SIGN_OFF audited on the current spec is applied and signs the document's sha")
    void aSpecSignOffAfterAHiredSignOffIsApplied() throws IOException {
        Sprint sprint = sprintNamed("s");
        audit(sprint, Gate.RAW_SPEC, Verdict.SIGN_OFF, shaOf(sprint, DocumentStep.SPEC), HIRED);

        Answer answer = signSpec("s");

        DocumentStepEntry entry = sprint.documentStep(DocumentStep.SPEC);
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(DocumentStepState.DONE, entry.state()),
            () -> assertEquals(shaOf(sprint, DocumentStep.SPEC), entry.signed().sha256()));
    }

    @Test
    @DisplayName("P103 T7: a spec sign-off with an imported SIGN_OFF he has signed, on the current spec, is applied")
    void aSpecSignOffAfterASignedImportIsApplied() throws IOException {
        Sprint sprint = sprintNamed("s");
        audit(sprint, Gate.RAW_SPEC, Verdict.SIGN_OFF, shaOf(sprint, DocumentStep.SPEC), importedSigned());

        Answer answer = signSpec("s");

        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()));
    }

    @Test
    @DisplayName("P103 T8: the latest audit rules: SIGN_OFF then REFUSE refuses; REFUSE then SIGN_OFF applies")
    void theLatestAuditRules() throws IOException {
        Sprint refused = sprintNamed("s");
        audit(refused, Gate.RAW_SPEC, Verdict.SIGN_OFF, shaOf(refused, DocumentStep.SPEC), HIRED);
        audit(refused, Gate.RAW_SPEC, Verdict.REFUSE, shaOf(refused, DocumentStep.SPEC), HIRED);
        Sprint opened = sprintNamed("u");
        audit(opened, Gate.RAW_SPEC, Verdict.REFUSE, shaOf(opened, DocumentStep.SPEC), HIRED);
        audit(opened, Gate.RAW_SPEC, Verdict.SIGN_OFF, shaOf(opened, DocumentStep.SPEC), HIRED);

        Answer first = signSpec("s");
        Answer second = signSpec("u");

        assertAll(
            () -> assertFalse(first.applied()),
            () -> assertEquals(specSentence("s", "REFUSE in round 2"), first.reason()),
            () -> assertTrue(second.applied(), second.reason()));
    }

    @Test
    @DisplayName("P103 T9: the gates are separate: a spec-to-plan and a checkpoint SIGN_OFF do not open the spec sign-off, a raw-to-spec SIGN_OFF does not open the plan approval")
    void theGatesAreSeparate() throws IOException {
        Sprint spec = sprintNamed("s");
        audit(spec, Gate.SPEC_PLAN, Verdict.SIGN_OFF, shaOf(spec, DocumentStep.SPEC), HIRED);
        AuditFixtures.record(spec, Gate.CHECKPOINT, "C1", Verdict.SIGN_OFF, shaOf(spec, DocumentStep.SPEC), HIRED);
        Sprint plan = sprintNamed("p");
        audit(plan, Gate.RAW_SPEC, Verdict.SIGN_OFF, shaOf(plan, DocumentStep.PLAN), HIRED);

        Answer signed = signSpec("s");
        Answer approved = approve("p");

        assertAll(
            () -> assertFalse(signed.applied()),
            () -> assertEquals(specSentence("s", "not audited"), signed.reason()),
            () -> assertFalse(approved.applied()),
            () -> assertEquals(planSentence("p", "not audited"), approved.reason()));
    }

    @Test
    @DisplayName("P103 T10: the sign-off of the BRAINSTORM phase is not locked: with no audit it is applied")
    void theBrainstormSignOffIsNotLocked() throws IOException {
        Sprint sprint = sprintNamed("s");

        Answer answer = record.signOff(Channel.HOST, "s", DocumentStep.BRAINSTORM);

        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.BRAINSTORM).state()));
    }

    @Test
    @DisplayName("P103 T11: a plan approval with no audit is refused as not audited, sets no release choice, writes no history entry and leaves the plan not done")
    void aPlanApprovalWithNoAuditIsRefused() throws IOException {
        Sprint sprint = sprintNamed("s");

        Answer answer = approve("s");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(planSentence("s", "not audited"), answer.reason()),
            () -> assertTrue(sprint.stage("S1").orElseThrow().releaseChoice().isEmpty(), "S1 keeps no release choice"),
            () -> assertTrue(sprint.stage("S2").orElseThrow().releaseChoice().isEmpty(), "S2 keeps no release choice"),
            () -> assertFalse(historyHas("approve_plan")),
            () -> assertNotEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.PLAN).state()));
    }

    @Test
    @DisplayName("P103 T12: a plan approval is refused with the state of the audit for a REFUSE, another version, an unsigned import and a verdict NONE")
    void aPlanApprovalIsRefusedInEachState() throws IOException {
        Sprint refused = sprintNamed("a");
        audit(refused, Gate.SPEC_PLAN, Verdict.REFUSE, shaOf(refused, DocumentStep.PLAN), HIRED);
        audit(refused, Gate.SPEC_PLAN, Verdict.REFUSE, shaOf(refused, DocumentStep.PLAN), HIRED);
        Sprint edited = sprintNamed("b");
        String audited = shaOf(edited, DocumentStep.PLAN);
        audit(edited, Gate.SPEC_PLAN, Verdict.SIGN_OFF, audited, HIRED);
        Files.writeString(Path.of(edited.documentStep(DocumentStep.PLAN).document()), "the plan, edited after the audit");
        String now = shaOf(edited, DocumentStep.PLAN);
        Sprint imported = sprintNamed("c");
        audit(imported, Gate.SPEC_PLAN, Verdict.SIGN_OFF, shaOf(imported, DocumentStep.PLAN), importedUnsigned());
        Sprint none = sprintNamed("d");
        audit(none, Gate.SPEC_PLAN, Verdict.NONE, shaOf(none, DocumentStep.PLAN), HIRED);

        assertAll(
            () -> assertEquals(planSentence("a", "REFUSE in round 2"), approve("a").reason()),
            () -> assertEquals(planSentence("b", "audited on another version (" + audited.substring(0, 12) + "), the document is now " + now.substring(0, 12)),
                approve("b").reason()),
            () -> assertEquals(planSentence("c", "imported from audit.md, not yet signed by you"), approve("c").reason()),
            () -> assertEquals(planSentence("d", "not audited (the auditor's round 1 gave no verdict)"), approve("d").reason()));
    }

    @Test
    @DisplayName("P103 T13: a plan approval with a hired SIGN_OFF on the current plan is applied: the plan's sha and the clock's instant are held, the release choices are set")
    void aPlanApprovalAfterASignOffIsApplied() throws IOException {
        Sprint sprint = sprintNamed("s");
        audit(sprint, Gate.SPEC_PLAN, Verdict.SIGN_OFF, shaOf(sprint, DocumentStep.PLAN), HIRED);

        Answer answer = approve("s");

        DocumentStepEntry entry = sprint.documentStep(DocumentStep.PLAN);
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(DocumentStepState.DONE, entry.state()),
            () -> assertEquals(shaOf(sprint, DocumentStep.PLAN), entry.signed().sha256()),
            () -> assertEquals(NOW, entry.signed().at()),
            () -> assertTrue(sprint.stage("S1").orElseThrow().releaseChoice().orElseThrow().release(), "S1 takes the plan's advice: a release"),
            () -> assertFalse(sprint.stage("S2").orElseThrow().releaseChoice().orElseThrow().release(), "S2 takes the plan's advice: none"));
    }

    @Test
    @DisplayName("P103 T14: the lock on checkpoint C1 answers the checkpoint sentence for each state, opens on a hired SIGN_OFF of the empty version and reads no audit of C2")
    void theCheckpointLockReadsItsOwnCheckpoint() throws IOException {
        Sprint none = sprintNamed("a");
        AuditFixtures.record(none, Gate.CHECKPOINT, "C2", Verdict.REFUSE, "", HIRED);
        Sprint refused = sprintNamed("b");
        AuditFixtures.record(refused, Gate.CHECKPOINT, "C1", Verdict.REFUSE, "", HIRED);
        Sprint imported = sprintNamed("c");
        AuditFixtures.record(imported, Gate.CHECKPOINT, "C1", Verdict.SIGN_OFF, "", importedUnsigned());
        Sprint open = sprintNamed("d");
        AuditFixtures.record(open, Gate.CHECKPOINT, "C1", Verdict.SIGN_OFF, "", HIRED);
        AuditFixtures.record(open, Gate.CHECKPOINT, "C2", Verdict.REFUSE, "", HIRED);
        AuditStep c1 = AuditStep.checkpoint("C1");

        assertAll(
            () -> assertEquals(Optional.of(checkpointSentence("a", "C1", "S1", "not audited")), none.lockOn(c1, "")),
            () -> assertEquals(Optional.of(checkpointSentence("b", "C1", "S1", "REFUSE in round 1")), refused.lockOn(c1, "")),
            () -> assertEquals(Optional.of(checkpointSentence("c", "C1", "S1", "imported from audit.md, not yet signed by you")), imported.lockOn(c1, "")),
            () -> assertEquals(Optional.empty(), open.lockOn(c1, "")));
    }

    @Test
    @DisplayName("P103c: a checkpoint no stage holds gets the sentence without an override part, the audit state in his words")
    void aCheckpointNoStageHoldsHasNoOverridePart() throws IOException {
        Sprint orphan = sprintNamed("e");
        AuditFixtures.record(orphan, Gate.CHECKPOINT, "C9", Verdict.REFUSE, "", HIRED);

        String sentence = orphan.lockOn(AuditStep.checkpoint("C9"), "").orElseThrow();

        assertAll(
            () -> assertTrue(sentence.contains("checkpoint C9 of e waits for its audit"), sentence),
            () -> assertFalse(sentence.contains("/override"), sentence));
    }

    @Test
    @DisplayName("P103d: the checkpoint sentence names the stage that holds the checkpoint, here S2 alone holds C2")
    void theCheckpointSentenceNamesTheStageThatHoldsIt() throws IOException {
        Path home = Files.createDirectories(folder.resolve("f"));
        Sprint sprint = record.addSprint("f");
        Path document = home.resolve("spec.md");
        Files.writeString(document, "the spec of f");
        sprint.setDocumentStep(DocumentStep.SPEC, document.toString(), DocumentStepState.NOT_STARTED);
        sprint.addStage("S2", "", "second", "from the plan", "C2", false, "");
        AuditFixtures.record(sprint, Gate.CHECKPOINT, "C2", Verdict.REFUSE, "", HIRED);

        assertEquals(Optional.of(checkpointSentence("f", "C2", "S2", "REFUSE in round 1")), sprint.lockOn(AuditStep.checkpoint("C2"), ""));
    }

    @Test
    @DisplayName("P103b T15: a sign-off of the PLAN phase with no audit is refused with the plan sentence, leaves the plan not done, holds no signed version and writes no sign_off history entry")
    void aPlanSignOffWithNoAuditIsRefused() throws IOException {
        Sprint sprint = sprintNamed("s");

        Answer answer = record.signOff(Channel.HOST, "s", DocumentStep.PLAN);

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(planSentence("s", "not audited"), answer.reason()),
            () -> assertNotEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.PLAN).state()),
            () -> assertNull(sprint.documentStep(DocumentStep.PLAN).signed()),
            () -> assertFalse(historyHas("sign_off")));
    }

    @Test
    @DisplayName("P103b T16: a sign-off of the PLAN phase with a hired SIGN_OFF audit of SPEC_PLAN on the current plan is applied and signs the plan document's sha")
    void aPlanSignOffAfterAHiredSignOffIsApplied() throws IOException {
        Sprint sprint = sprintNamed("s");
        AuditFixtures.signOffSpecPlan(sprint);

        Answer answer = record.signOff(Channel.HOST, "s", DocumentStep.PLAN);

        DocumentStepEntry entry = sprint.documentStep(DocumentStep.PLAN);
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(DocumentStepState.DONE, entry.state()),
            () -> assertEquals(shaOf(sprint, DocumentStep.PLAN), entry.signed().sha256()));
    }
}
