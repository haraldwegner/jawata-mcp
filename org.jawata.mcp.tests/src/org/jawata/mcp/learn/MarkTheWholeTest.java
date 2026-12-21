package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Stage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * His box on a whole phase and on a whole sprint (28i R1.1 B2 cut, step E4, PM2): "If I check the complete sprint then build the complete
 * sprint". The command {@code mark} with a sprint and no stage marks every stage of the sprint, and with a phase every stage of that phase;
 * {@code unmark} takes the marks off the same way. A box on a phase or on a sprint is not kept in the record: it is read from the stages. The
 * run then works the marked stages in order and stops at each step that is his.
 */
class MarkTheWholeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /**
     * Sprint 28h in stage order: W1 and W2 in phase 2e, X1 in phase 2f, Z in no phase; the phase 3 has no stage. The sprint's plan and the
     * plan of 2e are approved, the plan of 2f is written and not approved.
     */
    private Sprint sprintOfTwoPhases() throws IOException {
        Path plans = Files.createTempDirectory(folder, "plans");
        Sprint sprint = record.addSprint("28h", plans, null);
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28h");
        sprint.addPhase("2e", Files.writeString(plans.resolve("plan-2e.md"), "the plan of phase 2e").toString());
        sprint.addPhase("2f", Files.writeString(plans.resolve("plan-2f.md"), "the plan of phase 2f").toString());
        sprint.addPhase("3", "");
        sprint.addStage("W1", "", "first of 2e", "from the plan", "", false, "", List.of(), "2e");
        sprint.addStage("W2", "W1", "second of 2e", "from the plan", "", false, "", List.of(), "2e");
        sprint.addStage("X1", "W2", "first of 2f", "from the plan", "", false, "", List.of(), "2f");
        sprint.addStage("Z", "X1", "in no phase", "from the plan", "", false, "", List.of(), "");
        AuditFixtures.signOffSpecPlan(sprint);
        assertTrue(record.approvePlan(Channel.HOST, "28h", "").applied(), "the sprint's plan is approved");
        approveThePlanOf(sprint, "2e");
        return sprint;
    }

    private void approveThePlanOf(Sprint sprint, String phase) {
        AuditStep step = AuditStep.plan(phase);
        AuditFixtures.record(sprint, Gate.SPEC_PLAN, step.checkpoint(), Verdict.SIGN_OFF, AuditFixtures.shaOf(sprint.planDocument(step)), new Audit.Hired("hire-" + phase));
        assertTrue(record.approvePlan(Channel.HOST, sprint.name(), phase).applied(), "the plan of phase " + phase + " is approved");
    }

    private static ObjectNode theSprint() {
        return JSON.createObjectNode().put("sprint", "28h");
    }

    private static List<String> markedOf(Sprint sprint) {
        return sprint.stages().stream().filter(stage -> stage.toDo().marked()).map(Stage::id).toList();
    }

    private List<CommandEntry> commandsNamed(String name) {
        return record.history().stream().filter(entry -> entry.name().equals(name)).toList();
    }

    @Test
    @DisplayName("a box on the sprint marks every stage of it with one command, and the run then works them in order")
    void aBoxOnTheSprintMarksEveryStage() throws IOException {
        Sprint sprint = sprintOfTwoPhases();
        approveThePlanOf(sprint, "2f");

        JsonNode answer = record.command(Channel.HOST, "mark", theSprint());

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(List.of("W1", "W2", "X1", "Z"), markedOf(sprint)),
            () -> assertEquals(1, commandsNamed("mark").size(), "one command, not one for each stage"),
            () -> assertEquals(theSprint(), commandsNamed("mark").get(0).arguments()),
            () -> assertEquals(Optional.empty(), record.whyTheRunStops(new Run(Clock.systemUTC())), "the run goes on, at the first stage"));
    }

    @Test
    @DisplayName("a box on a phase marks the stages of that phase and no other; the run stops with the sentence of that phase plan's audit, 'is in its audit (round 1)', and goes on once he approved it")
    void aBoxOnAPhaseMarksItsStagesAndTheRunStopsAtHisStep() throws IOException {
        Sprint sprint = sprintOfTwoPhases();

        JsonNode answer = record.command(Channel.HOST, "mark", theSprint().put("phase", "2f"));
        Optional<String> stops = record.whyTheRunStops(new Run(Clock.systemUTC()));
        approveThePlanOf(sprint, "2f");

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(List.of("X1"), markedOf(sprint)),
            () -> assertEquals(theSprint().put("phase", "2f"), commandsNamed("mark").get(0).arguments()),
            () -> assertEquals(Optional.of("the plan of phase 2f of 28h is in its audit (round 1)"), stops),
            () -> assertEquals(Optional.empty(), record.whyTheRunStops(new Run(Clock.systemUTC())), "after his approval the run goes on"));
    }

    /** Gives the stage a work plan of one step and passes that step, so the stage has no work left. */
    private void finishTheWorkOf(String stage) {
        org.jawata.mcp.step.PlanId plan = record.ledger().openSprint("the work of " + stage, "",
            List.of(new PlannedStep("the step", "compile_workspace", JSON.createObjectNode(), null, false, false)));
        record.attach(plan, "28h", stage);
        assertTrue(record.ledger().advanceIfGatePassed(plan, new org.jawata.mcp.step.GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true)).advanced(),
            "the CONTROL: the step of " + stage + " passed");
    }

    @Test
    @DisplayName("after a box on the whole sprint the run works the stages in order: past the finished stages of the first phase it stops at the first stage of the phase whose plan waits for its audit, with the sentence 'is in its audit (round 1)', and goes on once he approved it (PM2's measure in one piece)")
    void afterABoxOnTheSprintTheRunStopsAtTheFirstStepThatIsHis() throws IOException {
        Sprint sprint = sprintOfTwoPhases();
        record.command(Channel.HOST, "mark", theSprint());
        Run run = new Run(Clock.systemUTC());

        Optional<String> atTheStart = record.whyTheRunStops(run);
        finishTheWorkOf("W1");
        finishTheWorkOf("W2");
        Optional<String> pastTheFirstPhase = record.whyTheRunStops(run);
        approveThePlanOf(sprint, "2f");
        Optional<String> afterHisApproval = record.whyTheRunStops(run);

        assertAll(
            () -> assertEquals(Optional.empty(), atTheStart, "the run works the first stage, whose phase's plan is approved"),
            () -> assertEquals(Optional.of("the plan of phase 2f of 28h is in its audit (round 1)"), pastTheFirstPhase,
                "past the two finished stages the run stops at the step that is his"),
            () -> assertEquals(Optional.empty(), afterHisApproval, "after his approval the run goes on with that stage"));
    }

    @Test
    @DisplayName("taking the box off a phase unmarks its stages and leaves the others; taking it off the sprint unmarks every stage")
    void takingTheBoxOff() throws IOException {
        Sprint sprint = sprintOfTwoPhases();
        record.command(Channel.HOST, "mark", theSprint());

        JsonNode offThePhase = record.command(Channel.HOST, "unmark", theSprint().put("phase", "2e"));
        List<String> afterThePhase = markedOf(sprint);
        JsonNode offTheSprint = record.command(Channel.HOST, "unmark", theSprint());

        assertAll(
            () -> assertTrue(offThePhase.path("ok").asBoolean(), offThePhase.toString()),
            () -> assertEquals(List.of("X1", "Z"), afterThePhase),
            () -> assertTrue(offTheSprint.path("ok").asBoolean(), offTheSprint.toString()),
            () -> assertEquals(List.of(), markedOf(sprint)),
            () -> assertEquals(2, commandsNamed("unmark").size()));
    }

    @Test
    @DisplayName("a stage he marked himself before keeps that mark and its time when he checks the whole sprint")
    void aStageMarkedBeforeKeepsItsMark() throws IOException {
        Sprint sprint = sprintOfTwoPhases();
        record.command(Channel.HOST, "mark", theSprint().put("stage", "W2"));
        ProjectRecord.ToDo before = sprint.stage("W2").orElseThrow().toDo();

        record.command(Channel.HOST, "mark", theSprint());

        assertAll(
            () -> assertTrue(before.marked(), "the CONTROL: W2 was marked by the command on one stage"),
            () -> assertEquals(before, sprint.stage("W2").orElseThrow().toDo()),
            () -> assertEquals(List.of("W1", "W2", "X1", "Z"), markedOf(sprint)));
    }

    @Test
    @DisplayName("a box is refused from an agent's channel, for a sprint or a phase that is not there, for a phase or a sprint with no stage, and when it names a stage and a phase; nothing is marked and nothing recorded")
    void whatIsRefused() throws IOException {
        Sprint sprint = sprintOfTwoPhases();
        record.addSprint("28y", Files.createTempDirectory(folder, "plans"), null);
        int historyBefore = record.history().size();
        Channel agent = Arrays.stream(Channel.values()).filter(channel -> channel != Channel.HOST).findFirst().orElseThrow();

        JsonNode fromAnAgent = record.command(agent, "mark", theSprint());
        JsonNode noSprint = record.command(Channel.HOST, "mark", JSON.createObjectNode().put("sprint", "28x"));
        JsonNode noPhase = record.command(Channel.HOST, "mark", theSprint().put("phase", "9z"));
        JsonNode emptyPhase = record.command(Channel.HOST, "mark", theSprint().put("phase", "3"));
        JsonNode emptySprint = record.command(Channel.HOST, "unmark", JSON.createObjectNode().put("sprint", "28y"));
        JsonNode both = record.command(Channel.HOST, "mark", theSprint().put("stage", "W1").put("phase", "2e"));

        assertAll(
            () -> assertTrue(fromAnAgent.path("refused").asText().startsWith("mark is his command"), fromAnAgent.toString()),
            () -> assertEquals("no sprint 28x", noSprint.path("refused").asText()),
            () -> assertEquals("sprint 28h has no phase 9z", noPhase.path("refused").asText()),
            () -> assertEquals("phase 3 of sprint 28h has no stage to mark", emptyPhase.path("refused").asText()),
            () -> assertEquals("sprint 28y has no stage to unmark", emptySprint.path("refused").asText()),
            () -> assertEquals("mark names the stage W1 and the phase 2e: a box is on one stage, on one phase or on the whole sprint", both.path("refused").asText()),
            () -> assertFalse(fromAnAgent.path("ok").asBoolean() || both.path("ok").asBoolean()),
            () -> assertEquals(List.of(), markedOf(sprint), "nothing was marked"),
            () -> assertEquals(historyBefore, record.history().size(), "and nothing was recorded"));
    }
}
