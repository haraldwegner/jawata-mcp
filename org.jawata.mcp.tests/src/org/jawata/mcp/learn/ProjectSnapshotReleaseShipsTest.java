package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * M22: the snapshot's {@code releaseWordBindsTo} names the stages the next release order ships ({@code ships}), each shipped stage that has a
 * checkpoint with whether its checkpoint lock is open ({@code checkpoints}), and the checks passed and entered over the shipped stages.
 */
class ProjectSnapshotReleaseShipsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** Where the sprint's approved plan is written. */
    @TempDir
    Path planFolder;

    private static void addStage(Sprint sprint, String id, boolean releases, String checkpoint) {
        sprint.addStage(id, "", "title of " + id, "from the plan", checkpoint, releases, "");
    }

    /** A plan of {@code steps} checked steps attached to the stage, with {@code passed} of them passed. */
    private PlanId planUnder(Sprint sprint, String stage, String name, int steps, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", MAPPER.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", MAPPER.createObjectNode(), 0, true));
        }
        record.attach(plan, sprint.name(), stage);
        return plan;
    }

    /** A stage whose plan has passed is closed. */
    private void closeStage(Sprint sprint, String id) {
        planUnder(sprint, id, "work of " + id, 1, 1);
        assertTrue(record.stageClosed(sprint.name(), id), "the stage " + id + " is closed");
    }

    /** The release of a stage is ordered and the stage is released. */
    private void releaseStage(Sprint sprint, String id) {
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, Instant.parse("2026-12-24T10:00:00Z"))
            .applied(), "the release order of " + id + " is given");
        assertTrue(record.released(sprint.name(), id), "the stage " + id + " is released");
    }

    private JsonNode releaseBinding() {
        return ProjectSnapshot.of(record, NO_CHAT).path("releaseWordBindsTo");
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(node -> out.add(node.asText()));
        return out;
    }

    @Test
    void theBarrierNamesTheReleaseStageAndShipsTheStagesSinceTheLastReleasedOne() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "2a", true, "");
        addStage(sprint, "2b_1", false, "");
        addStage(sprint, "2b_2", true, "");
        closeStage(sprint, "2a");
        releaseStage(sprint, "2a");

        JsonNode binding = releaseBinding();

        assertEquals("2b_2", binding.path("stage").asText(), "barrier: " + binding);
        assertEquals(List.of("2b_1", "2b_2"), texts(binding.path("ships")), "ships: " + binding);
    }

    @Test
    void aShippedStageWithAnOpenCheckpointLockIsPassed() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "A", true, "C1");
        ApprovedPlan.heldBy(sprint, planFolder);
        planUnder(sprint, "A", "work", 2, 2);
        AuditFixtures.signOffCheckpoint(sprint, "C1");

        JsonNode checkpoints = releaseBinding().path("checkpoints");

        assertEquals(1, checkpoints.size(), "checkpoints: " + checkpoints);
        JsonNode entry = checkpoints.get(0);
        assertEquals("A", entry.path("stage").asText(), "stage: " + entry);
        assertEquals("C1", entry.path("checkpoint").asText(), "checkpoint: " + entry);
        assertTrue(entry.path("passed").asBoolean(false), "passed: " + entry);
    }

    @Test
    void aShippedStageWhoseCheckpointLockIsNotOpenIsNotPassed() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "A", true, "C1");
        ApprovedPlan.heldBy(sprint, planFolder);
        planUnder(sprint, "A", "work", 2, 2);

        JsonNode checkpoints = releaseBinding().path("checkpoints");

        assertEquals(1, checkpoints.size(), "checkpoints: " + checkpoints);
        assertEquals(false, checkpoints.get(0).path("passed").asBoolean(true), "passed: " + checkpoints.get(0));
    }

    @Test
    void checksPassedAndEnteredAreTheSumsOverTheShippedStages() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "A", true, "C1");
        ApprovedPlan.heldBy(sprint, planFolder);
        planUnder(sprint, "A", "first", 3, 3);
        planUnder(sprint, "A", "second", 3, 0);

        JsonNode binding = releaseBinding();

        assertEquals(7, binding.path("checksEntered").asInt(-1), "checksEntered: " + binding);
        assertEquals(3, binding.path("checksPassed").asInt(-1), "checksPassed: " + binding);
    }

    @Test
    void withNoReleaseStageTheBindingIsJsonNull() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "A", false, "");

        JsonNode snapshot = ProjectSnapshot.of(record, NO_CHAT);

        assertTrue(snapshot.path("releaseWordBindsTo").isNull(), "releaseWordBindsTo: " + snapshot.path("releaseWordBindsTo"));
    }

    @Test
    void aShippedStageWithNoCheckpointGivesNoCheckpointEntry() {
        Sprint sprint = record.addSprint("28r");
        addStage(sprint, "A", true, "");

        JsonNode binding = releaseBinding();

        assertEquals(List.of("A"), texts(binding.path("ships")), "ships: " + binding);
        assertEquals(0, binding.path("checkpoints").size(), "checkpoints: " + binding);
    }
}
