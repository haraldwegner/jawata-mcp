package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.ReleaseStage;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 28i 1.3 part A: the project record holds sprints, phases and stages, keeps the person's decisions to HOST and owns the ledger. */
class ProjectRecordTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    private final ProjectRecord record = new ProjectRecord(new PlanLedger(), new PlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));

    private Sprint sprintWithStages(String... ids) {
        Sprint sprint = record.addSprint("28i");
        for (String id : ids) {
            sprint.addStage(id, "", "title " + id, "from the plan", "", false, "");
        }
        return sprint;
    }

    private static List<String> idsOf(Sprint sprint) {
        return sprint.stages().stream().map(ProjectRecord.Stage::id).toList();
    }

    private PlanId sprintPlan(String name) {
        return record.ledger().openSprint(name, "",
            List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
    }

    @Test
    @DisplayName("a stage added by any caller is unmarked, and appears in the sprint in order after the stage it names")
    void aStageAddedByAnyCallerIsUnmarkedAndFollowsTheStageItNames() {
        Sprint sprint = sprintWithStages("1", "2", "3");

        assertTrue(sprint.addStage("1a", "1", "fix", "his words: \"fold it\"", "", false, ""));

        assertEquals(List.of("1", "1a", "2", "3"), idsOf(sprint));
        ProjectRecord.Stage added = sprint.stage("1a").orElseThrow();
        assertFalse(added.toDo().marked());
        assertEquals("his words: \"fold it\"", added.origin());
        assertEquals("fix", added.title());
        assertEquals(1, added.order());
        assertEquals(3, sprint.stage("3").orElseThrow().order());
        assertSame(sprint, record.addSprint("28i"), "a sprint of a name the record holds is the same sprint");
        assertEquals(Optional.of(sprint), record.sprint("28i"));
        assertEquals(1, record.sprints().size());
    }

    @Test
    @DisplayName("a second addStage with an id already used is refused and the sprint keeps one stage of that id; a stage after an unknown stage is refused")
    void aSecondStageOfTheSameIdIsRefused() {
        Sprint sprint = sprintWithStages("1", "2");

        assertFalse(sprint.addStage("1", "2", "again", "from the plan", "", false, ""));
        assertFalse(sprint.addStage("9", "nowhere", "lost", "from the plan", "", false, ""));

        assertEquals(List.of("1", "2"), idsOf(sprint));
        assertEquals("title 1", sprint.stage("1").orElseThrow().title());
    }

    @Test
    @DisplayName("marking, unmarking, choosing a release and removing a stage from a channel that is not HOST are refused and change nothing")
    void theChoicesOfThePersonAreRefusedFromAnyChannelButHost() {
        Sprint sprint = sprintWithStages("1", "2");
        assertTrue(sprint.mark(Channel.HOST, "1"));

        assertFalse(sprint.mark(Channel.BRAIN, "2"));
        assertFalse(sprint.unmark(Channel.BRAIN, "1"));
        assertFalse(sprint.chooseRelease(Channel.BRAIN, "2", true).applied());
        assertFalse(sprint.removeStage(Channel.BRAIN, "2").applied());

        assertFalse(sprint.stage("2").orElseThrow().toDo().marked());
        assertTrue(sprint.stage("1").orElseThrow().toDo().marked());
        assertEquals(Optional.empty(), sprint.stage("2").orElseThrow().releaseChoice());
        assertEquals(List.of("1", "2"), idsOf(sprint));
        assertEquals(List.of(), sprint.removed());
    }

    @Test
    @DisplayName("from HOST, marking, unmarking, choosing a release and removing a stage are applied and recorded with the time")
    void theChoicesOfThePersonFromHostAreAppliedAndTimed() {
        Sprint sprint = sprintWithStages("1", "2", "3");

        assertTrue(sprint.mark(Channel.HOST, "1"));
        assertEquals(new ProjectRecord.ToDo(true, NOW), sprint.stage("1").orElseThrow().toDo());
        assertTrue(sprint.unmark(Channel.HOST, "1"));
        assertEquals(new ProjectRecord.ToDo(false, NOW), sprint.stage("1").orElseThrow().toDo());
        assertTrue(sprint.chooseRelease(Channel.HOST, "2", true).applied());
        assertEquals(new ProjectRecord.ReleaseChoice(true, NOW), sprint.stage("2").orElseThrow().releaseChoice().orElseThrow());
        assertTrue(sprint.removeStage(Channel.HOST, "3").applied());

        assertEquals(List.of("1", "2"), idsOf(sprint));
        assertEquals(List.of(new ProjectRecord.Removal("3", NOW)), sprint.removed());
        assertFalse(sprint.mark(Channel.HOST, "3"), "a stage that is not there cannot be marked");
    }

    @Test
    @DisplayName("the release choice defaults to the plan's advice, and 'no release' removes the stage's release row from the sprint's release stages")
    void theReleaseChoiceDefaultsToTheAdviceAndNoReleaseRemovesTheRow() {
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("1", "", "advised", "from the plan", "", true, "");
        sprint.addStage("2", "1", "not advised", "from the plan", "", false, "");
        assertTrue(sprint.stage("1").orElseThrow().getsRelease());
        assertFalse(sprint.stage("2").orElseThrow().getsRelease());
        assertEquals(List.of(new ReleaseStage("1")), sprint.releaseStages());

        sprint.chooseRelease(Channel.HOST, "2", true);
        sprint.chooseRelease(Channel.HOST, "1", false);

        assertFalse(sprint.stage("1").orElseThrow().getsRelease());
        assertTrue(sprint.stage("2").orElseThrow().getsRelease());
        assertEquals(List.of(new ReleaseStage("2")), sprint.releaseStages());
    }

    @Test
    @DisplayName("a plan attached under a stage is listed under it, and a plan opened with no stage is listed as not attached")
    void aPlanAttachedUnderAStageIsListedUnderItAndOthersAreNotAttached() {
        Sprint sprint = sprintWithStages("1", "2");
        PlanId attached = sprintPlan("attached");
        PlanId loose = sprintPlan("loose");

        assertEquals(List.of(attached, loose), record.notAttached());
        assertTrue(record.attach(attached, "28i", "2"));

        assertEquals(List.of(attached), record.plansUnder("28i", "2"));
        assertEquals(List.of(), record.plansUnder("28i", "1"));
        assertEquals(List.of(loose), record.notAttached());
        assertFalse(record.attach(loose, "28i", "no such stage"));
        assertFalse(record.attach(loose, "no such sprint", "1"));
        assertFalse(record.attach(new PlanId("plan-unknown"), "28i", "1"));
        assertEquals(List.of(loose), record.notAttached());
        assertEquals(List.of("28i"), record.sprintsHoldingStage("2"));
        assertEquals(List.of(), record.sprintsHoldingStage("7"));
        record.addSprint("other").addStage("2", "", "same id", "from the plan", "", false, "");
        assertEquals(List.of("28i", "other"), record.sprintsHoldingStage("2"), "a stage id two sprints hold names both sprints");

        sprint.removeStage(Channel.HOST, "2");

        assertEquals(List.of(attached, loose), record.notAttached(), "the plan of a removed stage is not lost, it is not attached");
    }

    @Test
    @DisplayName("the record's ledger is the same PlanLedger it was built with, and the plans entered into it are the plans the record lists")
    void theRecordsLedgerIsTheLedgerThePlansAreEnteredInto() {
        PlanLedger ledger = new PlanLedger();
        PlanRecordFile file = new PlanRecordFile();

        ProjectRecord built = new ProjectRecord(ledger, file);

        assertSame(ledger, built.ledger());
        assertSame(file, built.file());
        ProjectRecord kept = ProjectRecord.inMemory();
        PlanId id = kept.ledger().openSprint("p", "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
        assertEquals(List.of(id), kept.notAttached());
        assertEquals(1, kept.ledger().planCount());
    }

    @Test
    @DisplayName("a sprint holds the six phases in order, not started and without a document until one is set")
    void aSprintHoldsItsDocumentSteps() {
        Sprint sprint = record.addSprint("28i");

        for (DocumentStep phase : DocumentStep.values()) {
            assertEquals(new DocumentStepEntry("", DocumentStepState.NOT_STARTED), sprint.documentStep(phase));
        }
        assertEquals(List.of(DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.AUDIT, DocumentStep.SIGN_OFF, DocumentStep.DESIGN, DocumentStep.PLAN), List.of(DocumentStep.values()));

        sprint.setDocumentStep(DocumentStep.SPEC, "sprint-28i.md", DocumentStepState.DONE);

        assertEquals(new DocumentStepEntry("sprint-28i.md", DocumentStepState.DONE), sprint.documentStep(DocumentStep.SPEC));
        assertEquals(new DocumentStepEntry("", DocumentStepState.NOT_STARTED), sprint.documentStep(DocumentStep.AUDIT));
    }
}
