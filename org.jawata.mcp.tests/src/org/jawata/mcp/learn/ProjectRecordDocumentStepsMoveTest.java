package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 E9 (D16's first clause and the sentence of D7's sign-off and approval stops): a sprint says what of it waits for his sign-off or
 * his approval, and his sign-off and his approval move the phase they are about to done in the same command.
 */
class ProjectRecordDocumentStepsMoveTest {

    @TempDir
    Path scratch;

    private ProjectRecord record() {
        return ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
    }

    private String document(String name) throws IOException {
        Path file = scratch.resolve(name);
        Files.writeString(file, "the text of " + name);
        return file.toString();
    }

    /** A sprint named 28j whose spec has a document, and whose plan has one when {@code withPlan}; neither is signed. */
    private Sprint sprintWithSpec(ProjectRecord record, boolean withPlan) throws IOException {
        Sprint sprint = record.addSprint("28j");
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        if (withPlan) {
            sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        }
        return sprint;
    }

    @Test
    @DisplayName("a sprint whose spec has a document and no sign-off says the spec waits for his sign-off")
    void theSpecWaitsForHisSignOff() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = sprintWithSpec(record, false);
        AuditFixtures.signOffRawSpec(sprint);

        assertEquals(Optional.of("the spec of 28j waits for your sign-off"), sprint.waitsForHim());
    }

    @Test
    @DisplayName("after his sign-off of the spec on his channel the spec phase is done and the sprint names its plan when the plan has a document")
    void afterTheSignOffTheSprintNamesThePlan() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = sprintWithSpec(record, true);

        AuditFixtures.signOffRawSpec(sprint);
        boolean applied = record.signOff(Channel.HOST, "28j", DocumentStep.SPEC).applied();
        AuditFixtures.signOffSpecPlan(sprint);

        assertAll(
            () -> assertTrue(applied, "the sign-off was refused"),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(Optional.of("the plan of 28j waits for your approval"), sprint.waitsForHim()));
    }

    @Test
    @DisplayName("after his sign-off of the spec a sprint with no plan document waits for nothing")
    void afterTheSignOffANoPlanSprintWaitsForNothing() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = sprintWithSpec(record, false);

        AuditFixtures.signOffRawSpec(sprint);
        record.signOff(Channel.HOST, "28j", DocumentStep.SPEC);

        assertEquals(Optional.empty(), sprint.waitsForHim());
    }

    @Test
    @DisplayName("a sprint whose spec is signed and whose plan has a document says the plan waits for his approval")
    void thePlanWaitsForHisApproval() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffSpecPlan(sprint);

        assertEquals(Optional.of("the plan of 28j waits for your approval"), sprint.waitsForHim());
    }

    @Test
    @DisplayName("after his approval of the plan the plan phase is done and the sprint waits for nothing")
    void afterTheApprovalTheSprintWaitsForNothing() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);

        AuditFixtures.signOffSpecPlan(sprint);
        boolean applied = record.approvePlan(Channel.HOST, "28j", "").applied();

        assertAll(
            () -> assertTrue(applied, "the approval was refused"),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.PLAN).state()),
            () -> assertEquals(Optional.empty(), sprint.waitsForHim()));
    }

    @Test
    @DisplayName("a phase with no document never waits, whatever its state")
    void aDocumentStepWithNoDocumentNeverWaits() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.setDocumentStep(DocumentStep.SPEC, "", DocumentStepState.IN_PROGRESS);
        sprint.setDocumentStep(DocumentStep.PLAN, "", DocumentStepState.NOT_STARTED);

        assertEquals(Optional.empty(), sprint.waitsForHim());
    }

    @Test
    @DisplayName("a sign-off that arrived on another channel than his changes no phase and the spec still waits")
    void aSignOffOnAnotherChannelChangesNoDocumentStep() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = sprintWithSpec(record, true);
        AuditFixtures.signOffRawSpec(sprint);

        boolean applied = record.signOff(Channel.BRAIN, "28j", DocumentStep.SPEC).applied();

        assertAll(
            () -> assertFalse(applied, "the brain channel signed off"),
            () -> assertEquals(DocumentStepState.IN_PROGRESS, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(Optional.of("the spec of 28j waits for your sign-off"), sprint.waitsForHim()));
    }

    @Test
    @DisplayName("signing off the spec leaves the plan phase as it was")
    void signingOffTheSpecLeavesThePlanStep() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = sprintWithSpec(record, true);
        ProjectRecord.DocumentStepEntry before = sprint.documentStep(DocumentStep.PLAN);

        AuditFixtures.signOffRawSpec(sprint);
        boolean applied = record.signOff(Channel.HOST, "28j", DocumentStep.SPEC).applied();

        assertAll(
            () -> assertTrue(applied, "the sign-off was refused"),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(before, sprint.documentStep(DocumentStep.PLAN)));
    }

    @Test
    @DisplayName("P3 (7): a sprint whose spec is an edited, unsigned file has the spec phase IN_PROGRESS and waits for his sign-off")
    void anEditedUnsignedSpecIsInProgressAndWaits() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j", scratch, null);
        Files.writeString(Path.of(sprint.documents().spec()), "# Sprint 28j - spec\nwhat the sprint builds\n");
        AuditFixtures.signOffRawSpec(sprint);

        assertAll(
            () -> assertEquals(DocumentStepState.IN_PROGRESS, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(Optional.of("the spec of 28j waits for your sign-off"), sprint.waitsForHim()));
    }

    @Test
    @DisplayName("P3 (10): a stored IN_PROGRESS or NOT_STARTED makes no phase IN_PROGRESS and stops nothing while the document is the template or absent")
    void aStoredStateOfATemplateOrAbsentDocumentStopsNothing() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j", scratch, null);
        sprint.setDocumentStep(DocumentStep.SPEC, sprint.documents().spec(), DocumentStepState.IN_PROGRESS);
        sprint.setDocumentStep(DocumentStep.PLAN, scratch.resolve("no-such-plan.md").toString(), DocumentStepState.IN_PROGRESS);
        sprint.setDocumentStep(DocumentStep.BRAINSTORM, sprint.documents().brainstorm(), DocumentStepState.IN_PROGRESS);

        assertAll(
            () -> assertEquals(DocumentStepState.NOT_STARTED, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(DocumentStepState.NOT_STARTED, sprint.documentStep(DocumentStep.PLAN).state()),
            () -> assertEquals(DocumentStepState.NOT_STARTED, sprint.documentStep(DocumentStep.BRAINSTORM).state()),
            () -> assertEquals(Optional.empty(), sprint.waitsForHim()));
    }

    @Test
    @DisplayName("P4b: the AUDIT phase ignores its stored state: with no audits it is not started, and it keeps the document given")
    void theAuditStepIgnoresItsStoredState() {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.setDocumentStep(DocumentStep.AUDIT, scratch.resolve("no-such-audit.md").toString(), DocumentStepState.IN_PROGRESS);

        assertEquals(new ProjectRecord.DocumentStepEntry(scratch.resolve("no-such-audit.md").toString(), DocumentStepState.NOT_STARTED), sprint.documentStep(DocumentStep.AUDIT));
    }

    @Test
    @DisplayName("the done phase survives a save and a restore of the record file")
    void theDoneDocumentStepSurvivesASaveAndARestore() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = sprintWithSpec(record, true);
        AuditFixtures.signOffRawSpec(sprint);
        record.signOff(Channel.HOST, "28j", DocumentStep.SPEC);
        AuditFixtures.signOffSpecPlan(sprint);
        record.approvePlan(Channel.HOST, "28j", "");

        ProjectRecord restored = record();
        Sprint back = restored.sprint("28j").orElseThrow();

        assertAll(
            () -> assertEquals(DocumentStepState.DONE, back.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(DocumentStepState.DONE, back.documentStep(DocumentStep.PLAN).state()),
            () -> assertEquals(Optional.empty(), back.waitsForHim()));
    }
}
