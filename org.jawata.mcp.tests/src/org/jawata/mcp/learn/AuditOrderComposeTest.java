package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 P107a: the record composes the order of a spec-auditor hire (the baseline and the audited version, each with its path and sha) from its own
 * documents, signed versions and stage heads; refuses in a fixed order with fixed sentences; the writer of the audit takes a composed order's shas;
 * and composing changes nothing in the record.
 */
class AuditOrderComposeTest {

    private static final String SIGN_OFF = "The audit holds.\nVERDICT: SIGN-OFF\n";

    @TempDir
    Path scratch;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** A sprint 28k with real, different brainstorm, spec and plan documents in a plans folder of the scratch directory. */
    private Sprint cutSprint(ProjectRecord held) throws Exception {
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        Sprint sprint = held.addSprint("28k", plans, null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k");
        return sprint;
    }

    /** The spec of the sprint, signed by him through the lock: a hired audit of the raw to spec gate on its version, then sign_off. */
    private void signTheSpec(ProjectRecord held, Sprint sprint) {
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(held.signOff(Channel.HOST, sprint.name(), DocumentStep.SPEC).applied(), "the spec is signed");
    }

    /** The SHA-256 of a file's bytes, computed here and not through the production helper. */
    private static String shaOf(String path) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(path)));
        return java.util.HexFormat.of().formatHex(digest);
    }

    private static AuditOrder asked(Gate gate, String checkpoint) {
        return new AuditOrder("28k", gate, checkpoint);
    }

    @Test
    void rawSpecComposesTheBrainstormAsTheBaselineAndTheSpecAsTheAuditedDocument() throws Exception {
        Sprint sprint = cutSprint(record);

        AuditOrder.Result result = record.auditOrder(asked(Gate.RAW_SPEC, ""));
        AuditOrder order = result.order();

        assertAll(
            () -> assertFalse(result.refused(), result.refusal()),
            () -> assertEquals(sprint.documents().brainstorm(), order.baselinePath()),
            () -> assertEquals(shaOf(sprint.documents().brainstorm()), order.baselineSha()),
            () -> assertEquals(sprint.documents().spec(), order.auditedPath()),
            () -> assertEquals(shaOf(sprint.documents().spec()), order.auditedSha()),
            () -> assertNull(order.baselineSignedAt()),
            () -> assertTrue(order.composed()),
            () -> assertEquals("28k", order.sprint()),
            () -> assertEquals(Gate.RAW_SPEC, order.gate()),
            () -> assertEquals("", order.checkpoint()),
            () -> assertFalse(order.briefLines().contains(", signed"), order.briefLines()));
    }

    @Test
    void aRawDocumentIsTheBaselineOfTheRawSpecOrderWhenTheSprintHoldsOne() throws Exception {
        Sprint sprint = cutSprint(record);
        Path raw = Files.writeString(scratch.resolve("raw.md"), "the raw working document of 28k");
        ProjectRecord.Documents held = sprint.documents();
        sprint.restoreStanding(Sprint.Standing.OPEN, new ProjectRecord.Documents(raw.toString(), held.brainstorm(), held.spec(), held.plan(), ""), "");

        AuditOrder order = record.auditOrder(asked(Gate.RAW_SPEC, "")).order();

        assertAll(
            () -> assertEquals(raw.toString(), order.baselinePath()),
            () -> assertEquals(shaOf(raw.toString()), order.baselineSha()));
    }

    @Test
    void specPlanComposesTheSignedSpecAsTheBaselineEvenWhenTheSpecWasEditedAfterTheSignature() throws Exception {
        Sprint sprint = cutSprint(record);
        signTheSpec(record, sprint);
        ProjectRecord.DocumentStepEntry.Signed signed = sprint.documentStep(DocumentStep.SPEC).signed();
        String signedSha = shaOf(sprint.documents().spec());
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k, edited after the signature");

        AuditOrder order = record.auditOrder(asked(Gate.SPEC_PLAN, "")).order();

        assertAll(
            () -> assertEquals(signedSha, signed.sha256(), "the fixture signed the version it hashed"),
            () -> assertEquals(sprint.documents().spec(), order.baselinePath()),
            () -> assertEquals(signedSha, order.baselineSha(), "the signed version, not the file now"),
            () -> assertNotEquals(shaOf(sprint.documents().spec()), order.baselineSha()),
            () -> assertEquals(signed.at(), order.baselineSignedAt()),
            () -> assertEquals(sprint.documents().plan(), order.auditedPath()),
            () -> assertEquals(shaOf(sprint.documents().plan()), order.auditedSha()),
            () -> assertTrue(order.composed()),
            () -> assertTrue(order.briefLines().contains(", signed " + signed.at()), order.briefLines()));
    }

    @Test
    void checkpointComposesTheStagesRepositoriesAndHeadsAgainstTheSignedSpec() throws Exception {
        Sprint sprint = cutSprint(record);
        signTheSpec(record, sprint);
        Path first = Files.createDirectory(scratch.resolve("first"));
        Path second = Files.createDirectory(scratch.resolve("second"));
        for (Path repository : List.of(first, second)) {
            AuditFixtures.git(repository, "init");
            AuditFixtures.git(repository, "commit", "--allow-empty", "-m", "x");
        }
        List<String> repositories = List.of(first.toString(), second.toString());
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "", repositories);

        AuditOrder order = record.auditOrder(asked(Gate.CHECKPOINT, "C1")).order();

        assertAll(
            () -> assertEquals(first + ", " + second, order.auditedPath()),
            () -> assertEquals(StageHeads.versionOf(repositories), order.auditedSha()),
            () -> assertEquals(64, order.auditedSha().length(), "the sha of two heads"),
            () -> assertEquals(sprint.documents().spec(), order.baselinePath()),
            () -> assertEquals(sprint.documentStep(DocumentStep.SPEC).signed().sha256(), order.baselineSha()),
            () -> assertEquals(sprint.documentStep(DocumentStep.SPEC).signed().at(), order.baselineSignedAt()),
            () -> assertEquals("C1", order.checkpoint()),
            () -> assertEquals(Gate.CHECKPOINT, order.gate()),
            () -> assertTrue(order.composed()));
    }

    @Test
    void eachRefusalAnswersItsSentenceAndNoOrder() throws Exception {
        Sprint sprint = cutSprint(record);
        AuditOrder.Result unknown = record.auditOrder(new AuditOrder("no-such-sprint", Gate.RAW_SPEC, ""));
        AuditOrder.Result unsignedForPlan = record.auditOrder(asked(Gate.SPEC_PLAN, ""));
        AuditOrder.Result unsignedForCheckpoint = record.auditOrder(asked(Gate.CHECKPOINT, "C1"));
        Files.delete(Path.of(sprint.documents().spec()));
        AuditOrder.Result noSpecDocument = record.auditOrder(asked(Gate.RAW_SPEC, ""));
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k");
        signTheSpec(record, sprint);
        Files.delete(Path.of(sprint.documents().plan()));
        AuditOrder.Result noPlanDocument = record.auditOrder(asked(Gate.SPEC_PLAN, ""));
        AuditOrder.Result noSuchCheckpoint = record.auditOrder(asked(Gate.CHECKPOINT, "C9"));

        assertAll(
            () -> assertEquals("audit order refused: the project record holds no sprint no-such-sprint", unknown.refusal()),
            () -> assertEquals("the plan is audited against the signed spec; 28k's spec is not signed", unsignedForPlan.refusal()),
            () -> assertEquals("the checkpoint is audited against the signed spec; 28k's spec is not signed", unsignedForCheckpoint.refusal()),
            () -> assertEquals("the spec of 28k has no document to audit", noSpecDocument.refusal()),
            () -> assertEquals("the plan of 28k has no document to audit", noPlanDocument.refusal()),
            () -> assertEquals("28k has no stage with checkpoint C9", noSuchCheckpoint.refusal()),
            () -> assertTrue(List.of(unknown, unsignedForPlan, unsignedForCheckpoint, noSpecDocument, noPlanDocument, noSuchCheckpoint).stream()
                .allMatch(result -> result.refused() && result.order() == null), "each refusal holds no order"));
    }

    @Test
    void theRefusalsComeInTheOrderNamed() throws Exception {
        Sprint sprint = cutSprint(record);
        Files.delete(Path.of(sprint.documents().plan()));

        AuditOrder.Result unknownFirst = record.auditOrder(new AuditOrder("no-such-sprint", Gate.CHECKPOINT, "C9"));
        AuditOrder.Result unsignedBeforeMissingPlan = record.auditOrder(asked(Gate.SPEC_PLAN, ""));
        AuditOrder.Result unsignedBeforeUnknownCheckpoint = record.auditOrder(asked(Gate.CHECKPOINT, "C9"));

        assertAll(
            () -> assertEquals("audit order refused: the project record holds no sprint no-such-sprint", unknownFirst.refusal()),
            () -> assertEquals("the plan is audited against the signed spec; 28k's spec is not signed", unsignedBeforeMissingPlan.refusal()),
            () -> assertEquals("the checkpoint is audited against the signed spec; 28k's spec is not signed", unsignedBeforeUnknownCheckpoint.refusal()));
    }

    @Test
    void theBriefLineIsExactForAComposedOrderAndForAnOrderThatIsNotComposed() {
        AuditOrder composed = new AuditOrder("28k", Gate.SPEC_PLAN, "", "docs/spec.md", "abcdef0123456789", Instant.parse("2026-12-13T09:00:00Z"),
            "docs/plan.md", "123456789abcdef0", true);
        AuditOrder unsigned = new AuditOrder("28k", Gate.RAW_SPEC, "", "docs/brainstorm.md", "abcdef0123456789", null, "docs/spec.md", "123456789abcdef0", true);

        assertAll(
            () -> assertEquals("Baseline: docs/spec.md at abcdef012345, signed 2026-12-13T09:00:00Z. Audit: docs/plan.md at 123456789abc.", composed.briefLines()),
            () -> assertEquals("Baseline: docs/brainstorm.md at abcdef012345. Audit: docs/spec.md at 123456789abc.", unsigned.briefLines()),
            () -> assertEquals("Baseline: none at none. Audit: none at none.", new AuditOrder("28k", Gate.SPEC_PLAN, "").briefLines()));
    }

    @Test
    void theOrderNamesTheEntryThatGovernsTheSpecAndTheBriefLineCarriesTheNoteOfAChange() throws Exception {
        Sprint sprint = cutSprint(record);
        signTheSpec(record, sprint);
        ProjectRecord.SignOffEntry entry = sprint.documentStep(DocumentStep.SPEC).entries().get(0);

        AuditOrder order = record.auditOrder(asked(Gate.SPEC_PLAN, "")).order();
        AuditOrder noted = new AuditOrder("28k", Gate.SPEC_PLAN, "", "docs/spec.md", "abcdef0123456789", Instant.parse("2026-12-13T09:00:00Z"),
            "docs/plan.md", "123456789abcdef0", true, "CHAT", "c0ffee", "the spec changed after its sign-off of 2026-12-13 (CHAT); the change is part of what is audited");

        assertAll(
            () -> assertEquals(entry.way().name(), order.entryWay()),
            () -> assertEquals(entry.commit(), order.entryCommit()),
            () -> assertEquals("", order.specChangeNote()),
            () -> assertEquals("Baseline: docs/spec.md at abcdef012345, signed 2026-12-13T09:00:00Z. Audit: docs/plan.md at 123456789abc."
                + " the spec changed after its sign-off of 2026-12-13 (CHAT); the change is part of what is audited.", noted.briefLines()));
    }

    @Test
    void theWrittenAuditTakesTheShasOfAComposedOrderAndOtherwiseTheShasOfTheDocumentsNow() throws Exception {
        Sprint sprint = cutSprint(record);
        AuditOrder composed = new AuditOrder("28k", Gate.SPEC_PLAN, "", "", "BBB", null, "", "AAA", true);
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k, changed after the order was composed");

        record.auditHireEnded("hire-1", "spec-auditor", composed, SIGN_OFF);
        record.auditHireEnded("hire-2", "spec-auditor", asked(Gate.SPEC_PLAN, ""), SIGN_OFF);

        Audit fromTheOrder = sprint.audits().get(0);
        Audit fromTheDocuments = sprint.audits().get(1);
        assertAll(
            () -> assertEquals("AAA", fromTheOrder.auditedSha()),
            () -> assertEquals("BBB", fromTheOrder.baselineSha()),
            () -> assertEquals(shaOf(sprint.documents().spec()), fromTheDocuments.baselineSha()),
            () -> assertEquals(shaOf(sprint.documents().plan()), fromTheDocuments.auditedSha()));
    }

    @Test
    void composingAnOrderChangesNothingInTheRecord() throws Exception {
        Path control = scratch.resolve("record.json");
        ProjectRecord kept = ProjectRecord.keptInFile(control, null);
        Sprint sprint = cutSprint(kept);
        signTheSpec(kept, sprint);
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "", List.of());
        String textBefore = Files.readString(control);
        int historyBefore = kept.history().size();
        int auditsBefore = sprint.audits().size();

        kept.auditOrder(asked(Gate.RAW_SPEC, ""));
        kept.auditOrder(asked(Gate.SPEC_PLAN, ""));
        kept.auditOrder(asked(Gate.CHECKPOINT, "C1"));
        kept.auditOrder(asked(Gate.CHECKPOINT, "C9"));
        kept.auditOrder(new AuditOrder("no-such-sprint", Gate.RAW_SPEC, ""));

        assertAll(
            () -> assertEquals(textBefore, Files.readString(control), "the saved text"),
            () -> assertEquals(historyBefore, kept.history().size(), "no history entry"),
            () -> assertEquals(auditsBefore, sprint.audits().size(), "no audit row"));
    }
}
