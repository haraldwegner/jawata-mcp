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
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Phase;
import org.jawata.mcp.learn.ProjectRecord.PlanOf;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Stage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The person's terms in the record (28i R1.1 B2 cut, step E3, spec block B2 PM1). A sprint has stages, or deliverables and no stages. A phase is
 * a slice of several stages. A plan has stages and can have phases; a sprint that gets too big is cut into phases, each with a plan of its own.
 * Nothing is implemented without a plan: a marked stage that no approved plan holds stops the run and says so.
 */
class ProjectRecordPhasesTest {

    @TempDir
    Path folder;

    private String written(String name) throws IOException {
        Path file = folder.resolve(name);
        Files.writeString(file, "the text of " + name);
        return file.toString();
    }

    /** A sprint made in a plans folder, whose plan document is written and, when asked for, approved through the plan's audit lock. */
    private Sprint sprintWithAPlan(ProjectRecord record, String name, boolean approved) throws IOException {
        Sprint sprint = record.addSprint(name, Files.createDirectories(folder.resolve("plans")), null);
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of " + name);
        if (approved) {
            AuditFixtures.signOffSpecPlan(sprint);
            assertTrue(record.approvePlan(Channel.HOST, name, "").applied(), "the plan of " + name + " is approved");
        }
        return sprint;
    }

    private static boolean stageIn(Sprint sprint, String id, String phase) {
        return sprint.addStage(id, "", "stage " + id, "from the plan", "", false, "", List.of(), phase);
    }

    private static Optional<String> whyARunStops(ProjectRecord record) {
        return record.whyTheRunStops(new Run(Clock.systemUTC()));
    }

    @Test
    @DisplayName("a sprint cut into two phases, each with a plan of its own, holds sprint, phase, stage: each stage is in its phase and its plan is that phase's plan")
    void aSprintCutIntoPhasesEachWithItsPlanHoldsSprintPhaseStage() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28h");
        String planOf2e = written("plan-2e.md");
        String planOf2f = written("plan-2f.md");

        boolean cut = sprint.addPhase("2e", planOf2e) && sprint.addPhase("2f", planOf2f);
        boolean entered = stageIn(sprint, "W1", "2e") && stageIn(sprint, "W2", "2e") && stageIn(sprint, "X1", "2f");

        assertAll(
            () -> assertTrue(cut, "both phases were cut"),
            () -> assertTrue(entered, "the three stages were entered"),
            () -> assertEquals(List.of("2e", "2f"), sprint.phases().stream().map(Phase::name).toList()),
            () -> assertEquals(List.of("2e", "2e", "2f"), sprint.stages().stream().map(Stage::phase).toList()),
            () -> assertEquals(new PlanOf(planOf2e, false, "2e"), sprint.planOf(sprint.stage("W1").orElseThrow())),
            () -> assertEquals(new PlanOf(planOf2f, false, "2f"), sprint.planOf(sprint.stage("X1").orElseThrow())),
            () -> assertFalse(sprint.whyNoPlan(sprint.stage("W1").orElseThrow()).isEmpty(), "a plan nobody approved holds no stage yet"));
    }

    @Test
    @DisplayName("a plan can have phases: phases with no plan of their own are held by the sprint's plan, and their stages run once that plan is approved")
    void phasesWithNoPlanOfTheirOwnAreHeldByTheSprintsPlan() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPlan(record, "28i", false);
        sprint.addPhase("A", "");
        stageIn(sprint, "1", "A");
        sprint.mark(Channel.HOST, "1");
        Stage stage = sprint.stage("1").orElseThrow();
        boolean heldBefore = sprint.whyNoPlan(stage).isEmpty();
        Optional<String> stopsBefore = whyARunStops(record);

        AuditFixtures.signOffSpecPlan(sprint);
        boolean approved = record.approvePlan(Channel.HOST, "28i", "").applied();

        assertAll(
            () -> assertFalse(heldBefore, "not held before the approval"),
            () -> assertEquals(Optional.of("the plan of 28i waits for your approval"), stopsBefore),
            () -> assertTrue(approved, "the sprint's plan is approved"),
            () -> assertEquals(new PlanOf(sprint.documents().plan(), true, ""), sprint.planOf(stage)),
            () -> assertTrue(sprint.whyNoPlan(stage).isEmpty(), "held by the sprint's plan"),
            () -> assertEquals(Optional.empty(), whyARunStops(record), "the run goes on"));
    }

    @Test
    @DisplayName("a sprint with one plan and no phases holds sprint, stage: the stage is in no phase and the sprint's plan holds it")
    void aSprintWithOnePlanAndNoPhasesHoldsSprintStage() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPlan(record, "28k", true);
        sprint.addStage("1", "", "first", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");
        Stage stage = sprint.stage("1").orElseThrow();

        assertAll(
            () -> assertEquals(List.of(), sprint.phases()),
            () -> assertEquals("", stage.phase()),
            () -> assertEquals(new PlanOf(sprint.documents().plan(), true, ""), sprint.planOf(stage)),
            () -> assertTrue(sprint.whyNoPlan(stage).isEmpty()),
            () -> assertEquals(Optional.empty(), whyARunStops(record), "the run goes on"));
    }

    @Test
    @DisplayName("a sprint with deliverables and no stages is held, and a run has nothing of it to build")
    void aSprintWithDeliverablesAndNoStagesIsHeldAndCannotBeRun() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("30");

        sprint.holdDeliverables(List.of("A. The network service", "B. Its settings"));

        assertAll(
            () -> assertEquals(List.of("A. The network service", "B. Its settings"), sprint.deliverables()),
            () -> assertEquals(List.of(), sprint.stages()),
            () -> assertEquals(Optional.of("no marked stage has work left"), whyARunStops(record)));
    }

    @Test
    @DisplayName("a marked stage of a sprint that has no plan cannot be run: the run stops and says the stage has no plan yet")
    void aStageWithNoPlanCannotBeRun() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");

        assertAll(
            () -> assertFalse(sprint.whyNoPlan(sprint.stage("T").orElseThrow()).isEmpty()),
            () -> assertEquals(Optional.of("28j T has no plan yet"), whyARunStops(record)));
    }

    @Test
    @DisplayName("a marked stage of a phase whose own plan is not approved cannot be run, although the sprint's plan is approved: the run names the phase")
    void aStageOfAPhaseWhoseOwnPlanIsNotApprovedCannotBeRun() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPlan(record, "28h", true);
        sprint.addPhase("2e", written("plan-2e.md"));
        stageIn(sprint, "W1", "2e");
        sprint.mark(Channel.HOST, "W1");

        assertAll(
            () -> assertFalse(sprint.whyNoPlan(sprint.stage("W1").orElseThrow()).isEmpty()),
            () -> assertEquals(Optional.of("28h W1 has no plan: the plan of phase 2e is not approved"), whyARunStops(record)));
    }

    @Test
    @DisplayName("a marked stage whose approved plan document is gone cannot be run: the run names the missing document")
    void aStageWhoseApprovedPlanDocumentIsGoneCannotBeRun() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPlan(record, "28m", true);
        sprint.addStage("1", "", "first", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");
        String plan = sprint.documents().plan();

        Files.delete(Path.of(plan));

        assertEquals(Optional.of("28m 1 has no plan: its plan document " + plan + " is missing"), whyARunStops(record));
    }

    @Test
    @DisplayName("28i R1.1 A1: a marked stage whose approved plan document holds only the template again cannot be run, and the run says that it is still the template, not that it is missing")
    void aStageWhoseApprovedPlanDocumentIsTheTemplateCannotBeRun() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28t", Files.createDirectories(folder.resolve("plans")), null);
        String plan = sprint.documents().plan();
        String template = Files.readString(Path.of(plan));
        Files.writeString(Path.of(plan), "the plan of 28t");
        AuditFixtures.signOffSpecPlan(sprint);
        boolean approved = record.approvePlan(Channel.HOST, "28t", "").applied();
        sprint.addStage("1", "", "first", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");

        Files.writeString(Path.of(plan), template);

        assertAll(
            () -> assertTrue(approved, "the CONTROL: the plan was approved while it held a text of its own"),
            () -> assertTrue(SprintFolders.untouched(Path.of(plan)), "the CONTROL: the document holds only the template again"),
            () -> assertEquals(Optional.of("28t 1 has no plan: its plan document " + plan + " is still the template"), whyARunStops(record)),
            () -> assertEquals(whyARunStops(record), sprint.whyNoPlan(sprint.stage("1").orElseThrow()), "the run reads the sprint's own sentence"),
            () -> assertFalse(sprint.whyNoPlan(sprint.stage("1").orElseThrow()).isEmpty(), "a plan that holds only the template holds no stage"));
    }

    @Test
    @DisplayName("cutting a sprint into phases marks nothing, records no command of his and gives a run nothing to build")
    void cuttingPhasesStartsNothing() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPlan(record, "28n", true);
        sprint.addStage("1", "", "first", "from the plan", "", false, "");
        int commandsBefore = record.history().size();

        sprint.addPhase("A", "");
        sprint.addPhase("B", written("plan-b.md"));

        assertAll(
            () -> assertEquals(2, sprint.phases().size()),
            () -> assertFalse(sprint.stage("1").orElseThrow().toDo().marked(), "no stage was marked"),
            () -> assertEquals(commandsBefore, record.history().size(), "no command was recorded"),
            () -> assertEquals(Optional.of("no marked stage has work left"), whyARunStops(record)));
    }

    @Test
    @DisplayName("a phase name is used once, a blank name is no phase, and a stage is not entered into a phase the sprint does not have")
    void whatIsRefused() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28p");
        sprint.addPhase("A", "");

        assertAll(
            () -> assertFalse(sprint.addPhase("A", "another.md"), "the name is taken"),
            () -> assertFalse(sprint.addPhase(" ", ""), "a blank name"),
            () -> assertFalse(stageIn(sprint, "1", "no-such-phase"), "an unknown phase"),
            () -> assertEquals(List.of(), sprint.stages(), "the refused stage was not entered"),
            () -> assertEquals(1, sprint.phases().size()));
    }

    @Test
    @DisplayName("the phases, the deliverables and each stage's phase are written to the record's file and read back as they were")
    void thePhasesAndTheDeliverablesAreKeptInTheFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = first.addSprint("28h");
        String planOf2e = written("plan-2e.md");
        sprint.addPhase("2e", planOf2e);
        sprint.addPhase("3", "");
        stageIn(sprint, "W1", "2e");
        stageIn(sprint, "Y1", "3");
        sprint.addStage("Z", "", "in no phase", "from the plan", "", false, "");
        sprint.holdDeliverables(List.of("A", "B"));

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28h").orElseThrow();

        assertAll(
            () -> assertEquals(List.of(new Phase("2e", planOf2e, null), new Phase("3", "", null)), back.phases()),
            () -> assertEquals(List.of("A", "B"), back.deliverables()),
            () -> assertEquals(List.of("2e", "3", ""), back.stages().stream().map(Stage::phase).toList()),
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside"));
    }

    @Test
    @DisplayName("a phase's approval held in the file is read back with its version and its time")
    void anApprovedPhaseIsReadFromTheFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, """
            {"format":2,"sprints":[{"name":"28h","documentSteps":{},
              "phases":[{"name":"2e","planDocument":"plan-2e.md","approved":{"sha256":"abc","at":"2026-12-15T10:00:00Z"}}],
              "stages":[{"id":"W1","title":"First","origin":"from the plan","checkpoint":"","order":0,"releaseAdvice":false,"phase":"2e",
                         "toDo":{"marked":false},"plans":[]}]}]}
            """);

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28h").orElseThrow();

        assertAll(
            () -> assertEquals(List.of(new Phase("2e", "plan-2e.md", new ProjectRecord.DocumentStepEntry.Signed("abc", Instant.parse("2026-12-15T10:00:00Z")))),
                back.phases()),
            () -> assertEquals(new PlanOf("plan-2e.md", true, "2e"), back.planOf(back.stage("W1").orElseThrow())));
    }

    @Test
    @DisplayName("a file in which a stage names a phase its sprint does not have is not read in part: it is moved aside, as an unknown audit gate is")
    void aStageOfAnUnknownPhaseInTheFileMovesTheFileAside() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, """
            {"format":2,"sprints":[{"name":"28h","documentSteps":{},"phases":[{"name":"2e","planDocument":""}],
              "stages":[{"id":"W1","title":"First","origin":"from the plan","checkpoint":"","order":0,"releaseAdvice":false,"phase":"2f",
                         "toDo":{"marked":false},"plans":[]}]}]}
            """);

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        assertAll(
            () -> assertTrue(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was moved aside"),
            () -> assertTrue(restored.sprint("28h").isEmpty(), "nothing of it was taken"));
    }
}
