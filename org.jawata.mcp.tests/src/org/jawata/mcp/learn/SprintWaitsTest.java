package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Wait;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 C2c step H1: what waits for him is only what is really his. A spec or plan that waits for an audit (none yet, a refusal, another
 * version of the document) is not his: {@link Sprint#waits} is empty and {@link Sprint#inAudit} says so; the snapshot draws no row and the run
 * stops with the workflow sentence. A red gate touches nothing {@code waits} reads.
 */
class SprintWaitsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Audit.Source HIRED = new Audit.Hired("hire-1");

    private static final String SIGN_OFF = "the spec of 28j waits for your sign-off";

    private static final String APPROVAL = "the plan of 28j waits for your approval";

    @TempDir
    Path scratch;

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-20T09:00:00Z"), ZoneOffset.UTC);

    private ProjectRecord recordOnTheClock() {
        PlanLedger ledger = new PlanLedger();
        return new ProjectRecord(ledger, ledger.getPlanRecordFile(), clock);
    }

    private String writtenDocument(String name, String text) throws IOException {
        Path file = scratch.resolve(name);
        Files.writeString(file, text);
        return file.toString();
    }

    /** Sprint 28j with one marked stage T that no plan holds, and an edited spec in progress. */
    private Sprint sprintWithSpec(ProjectRecord record) throws IOException {
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        sprint.setDocumentStep(DocumentStep.SPEC, writtenDocument("spec.md", "the text of the spec"), DocumentStepState.NOT_STARTED);
        return sprint;
    }

    /** Sprint 28j whose spec is signed off (done) and whose edited plan is in progress. */
    private Sprint sprintWithPlan(ProjectRecord record) throws IOException {
        Sprint sprint = sprintWithSpec(record);
        AuditFixtures.signOffRawSpec(sprint);
        sprint.setDocumentStep(DocumentStep.SPEC, sprint.documentStep(DocumentStep.SPEC).document(), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.PLAN, writtenDocument("plan.md", "the text of the plan"), DocumentStepState.NOT_STARTED);
        return sprint;
    }

    private static void refuse(Sprint sprint, Audit.Gate gate, DocumentStep step) {
        AuditFixtures.record(sprint, gate, "", Audit.Verdict.REFUSE, AuditFixtures.shaOf(sprint.documentStep(step).document()), HIRED);
    }

    private static List<String> rowsOf(ProjectRecord record, String kind) {
        List<String> rows = new ArrayList<>();
        for (JsonNode row : ProjectSnapshot.of(record).path("waitingForYou")) {
            if (row.path("kind").asText().equals(kind)) {
                rows.add(row.path("sprint").asText() + "/" + row.path("documentStep").asText());
            }
        }
        return rows;
    }

    private Optional<String> whyTheRunStops(ProjectRecord record) {
        return record.whyTheRunStops(new Run(clock));
    }

    private PlanId planOf(ProjectRecord record, String name, int steps) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        return record.ledger().openSprint(name, "", chain);
    }

    @Test
    @DisplayName("a spec in progress whose latest RAW_SPEC audit refused is not his: no wait, the audit round 2 sentence, no snapshot row")
    void aRefusedSpecAuditMakesNoWait() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = sprintWithSpec(record);
        refuse(sprint, Audit.Gate.RAW_SPEC, DocumentStep.SPEC);

        assertAll(
            () -> assertEquals(List.of(), sprint.waits()),
            () -> assertEquals(Optional.empty(), sprint.waitsForHim()),
            () -> assertEquals(Optional.of("the spec of 28j is in its audit (round 2)"), sprint.inAudit()),
            () -> assertEquals(List.of(), rowsOf(record, "signOff")));
    }

    @Test
    @DisplayName("the same record: the run stops with the audit sentence, not with the sign-off sentence")
    void theRunStopsInTheAuditNotAtTheSignOff() throws IOException {
        ProjectRecord record = recordOnTheClock();
        refuse(sprintWithSpec(record), Audit.Gate.RAW_SPEC, DocumentStep.SPEC);

        assertEquals(Optional.of("the spec of 28j is in its audit (round 2)"), whyTheRunStops(record));
    }

    @Test
    @DisplayName("a spec whose latest RAW_SPEC audit signed off the current version is his: one SIGN_OFF wait, no audit sentence, the signOff row, the run stops for him")
    void aSignedSpecIsHis() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = sprintWithSpec(record);
        AuditFixtures.signOffRawSpec(sprint);

        assertAll(
            () -> assertEquals(List.of(new Wait(Wait.Kind.SIGN_OFF, SIGN_OFF)), sprint.waits()),
            () -> assertEquals(Optional.of(SIGN_OFF), sprint.waitsForHim()),
            () -> assertEquals(Optional.empty(), sprint.inAudit()),
            () -> assertEquals(List.of("28j/SPEC"), rowsOf(record, "signOff")),
            () -> assertEquals(Optional.of(SIGN_OFF), whyTheRunStops(record)));
    }

    @Test
    @DisplayName("a spec edited after its signing audit is locked again: no wait, the audit names round 2")
    void aSpecEditedAfterTheAuditIsLockedAgain() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = sprintWithSpec(record);
        AuditFixtures.signOffRawSpec(sprint);
        Files.writeString(Path.of(sprint.documentStep(DocumentStep.SPEC).document()), "the spec, edited after the audit");

        assertAll(
            () -> assertEquals(List.of(), sprint.waits()),
            () -> assertEquals(Optional.of("the spec of 28j is in its audit (round 2)"), sprint.inAudit()),
            () -> assertEquals(List.of(), rowsOf(record, "signOff")));
    }

    @Test
    @DisplayName("a plan in progress whose latest SPEC_PLAN audit refused is not his: no wait, the plan audit round 2 sentence, no row, the run stops in the audit")
    void aRefusedPlanAuditMakesNoWait() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = sprintWithPlan(record);
        refuse(sprint, Audit.Gate.SPEC_PLAN, DocumentStep.PLAN);

        assertAll(
            () -> assertEquals(List.of(), sprint.waits()),
            () -> assertEquals(Optional.of("the plan of 28j is in its audit (round 2)"), sprint.inAudit()),
            () -> assertEquals(List.of(), rowsOf(record, "approvePlan")),
            () -> assertEquals(Optional.of("the plan of 28j is in its audit (round 2)"), whyTheRunStops(record)));
    }

    @Test
    @DisplayName("a plan whose latest SPEC_PLAN audit signed off the current version is his: one APPROVE_PLAN wait, the approvePlan row, the run stops for him")
    void aSignedPlanIsHis() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = sprintWithPlan(record);
        AuditFixtures.signOffSpecPlan(sprint);

        assertAll(
            () -> assertEquals(List.of(new Wait(Wait.Kind.APPROVE_PLAN, APPROVAL)), sprint.waits()),
            () -> assertEquals(Optional.empty(), sprint.inAudit()),
            () -> assertEquals(List.of("28j/PLAN"), rowsOf(record, "approvePlan")),
            () -> assertEquals(Optional.of(APPROVAL), whyTheRunStops(record)));
    }

    @Test
    @DisplayName("a spec in progress with no audit at all is not his: no wait, the audit round 1 sentence")
    void aSpecWithNoAuditIsInRoundOne() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = sprintWithSpec(record);

        assertAll(
            () -> assertEquals(List.of(), sprint.waits()),
            () -> assertEquals(Optional.of("the spec of 28j is in its audit (round 1)"), sprint.inAudit()));
    }

    @Test
    @DisplayName("a gate that refused (a red check of a plan) adds no waitingForYou row and changes no waits")
    void aRedGateTouchesNothingThatWaitsReads() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint inAudit = sprintWithPlan(record);
        refuse(inAudit, Audit.Gate.SPEC_PLAN, DocumentStep.PLAN);
        Sprint his = record.addSprint("28k");
        his.setDocumentStep(DocumentStep.SPEC, writtenDocument("spec-28k.md", "the text of the spec of 28k"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(his);
        PlanId plan = planOf(record, "work", 2);
        JsonNode rowsBefore = ProjectSnapshot.of(record).path("waitingForYou");
        List<Wait> inAuditBefore = inAudit.waits();
        List<Wait> hisBefore = his.waits();

        PlanLedger.Advance advance = record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 3, false));

        assertAll(
            () -> assertFalse(advance.advanced(), "the red gate must refuse, or the test proves nothing"),
            () -> assertEquals(rowsBefore, ProjectSnapshot.of(record).path("waitingForYou")),
            () -> assertEquals(List.of(), inAuditBefore),
            () -> assertEquals(inAuditBefore, inAudit.waits()),
            () -> assertEquals(List.of(new Wait(Wait.Kind.SIGN_OFF, "the spec of 28k waits for your sign-off")), hisBefore),
            () -> assertEquals(hisBefore, his.waits()));
    }

    @Test
    @DisplayName("a closed sprint adds no signOff or approvePlan row and has no audit sentence; its waitsForHim stays as it was")
    void aClosedSprintShowsNoRowAndNoAuditSentence() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = sprintWithSpec(record);
        assertTrue(record.closeSprint(Channel.HOST, "28j").applied());

        assertAll(
            () -> assertEquals(List.of(), rowsOf(record, "signOff")),
            () -> assertEquals(List.of(), rowsOf(record, "approvePlan")),
            () -> assertEquals(Optional.empty(), sprint.inAudit()),
            () -> assertTrue(sprint.waitsForHim().isPresent(), "a CLOSED sprint with its spec in progress keeps its old waitsForHim"));
    }

    @Test
    @DisplayName("the run reads the waits first: a signed spec and no plan stops with the spec's sentence, not 'has no plan yet'")
    void theWaitsComeFirst() throws IOException {
        ProjectRecord record = recordOnTheClock();
        AuditFixtures.signOffRawSpec(sprintWithSpec(record));

        assertEquals(Optional.of(SIGN_OFF), whyTheRunStops(record));
    }

    @Test
    @DisplayName("the run reads the audit sentence second: an unaudited spec stops with it, not with 'has no plan yet'")
    void theAuditComesSecond() throws IOException {
        ProjectRecord record = recordOnTheClock();
        sprintWithSpec(record);

        assertEquals(Optional.of("the spec of 28j is in its audit (round 1)"), whyTheRunStops(record));
    }

    @Test
    @DisplayName("the run reads the missing plan third: with the spec signed off by him and nothing in audit it stops with 'has no plan yet'")
    void theMissingPlanComesLast() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = sprintWithSpec(record);
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28j", DocumentStep.SPEC).applied());

        assertAll(
            () -> assertEquals(List.of(), sprint.waits()),
            () -> assertEquals(Optional.empty(), sprint.inAudit()),
            () -> assertEquals(Optional.of("28j T has no plan yet"), whyTheRunStops(record)));
    }

    @Test
    @DisplayName("a marked stage in a phase whose own plan waits for its audit stops the run with the phase plan's audit sentence (round 1, then 2 after a refusal), not 'is not approved'; once the audit signs off that version the run no longer says it is in its audit")
    void aPhasePlanInItsAuditIsTheWorkflowsNotHis() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        sprint.addPhase("2e", writtenDocument("plan-2e.md", "the plan of phase 2e"));
        assertTrue(sprint.placeStage("T", "2e", null, null).applied(), "the stage is put into the phase 2e");
        String version = AuditFixtures.shaOf(sprint.planDocument(ProjectRecord.AuditStep.plan("2e")));

        Optional<String> withoutAudit = whyTheRunStops(record);
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:2e", Audit.Verdict.REFUSE, version, HIRED);
        Optional<String> refused = whyTheRunStops(record);
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:2e", Audit.Verdict.SIGN_OFF, version, HIRED);
        Optional<String> signed = whyTheRunStops(record);

        assertAll(
            () -> assertEquals(Optional.of("the plan of phase 2e of 28j is in its audit (round 1)"), withoutAudit),
            () -> assertEquals(Optional.of("the plan of phase 2e of 28j is in its audit (round 2)"), refused),
            () -> assertFalse(refused.orElse("").contains("is not approved"), "a refused audit: not 'is not approved', was " + refused),
            () -> assertFalse(signed.orElse("").contains("is in its audit"), "a signed audit: not in its audit any more, was " + signed));
    }

    @Test
    @DisplayName("a marked stage in a phase whose own plan has its audit signed off but is not approved stops the run with the plan-missing sentence '28j T has no plan: the plan of phase 2e is not approved', not with an audit sentence")
    void aPhasePlanWithItsAuditSignedStopsTheRunWithTheNotApprovedSentence() throws IOException {
        ProjectRecord record = recordOnTheClock();
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        sprint.addPhase("2e", writtenDocument("plan-2e.md", "the plan of phase 2e"));
        assertTrue(sprint.placeStage("T", "2e", null, null).applied(), "the stage is put into the phase 2e");
        String version = AuditFixtures.shaOf(sprint.planDocument(ProjectRecord.AuditStep.plan("2e")));
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:2e", Audit.Verdict.SIGN_OFF, version, HIRED);

        Optional<String> signed = whyTheRunStops(record);

        assertAll(
            () -> assertEquals(Optional.of("28j T has no plan: the plan of phase 2e is not approved"), signed),
            () -> assertFalse(signed.orElse("").contains("is in its audit"), "a signed audit: not an audit sentence, was " + signed));
    }
}
