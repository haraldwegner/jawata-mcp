package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 C2c G3: the checkpoint of a stage is a step of its bar. The total is the plans' checks plus one when the stage has a checkpoint; the
 * step has passed when the plans have all passed and the checkpoint's audit lock is open. Counting a total reads no git: the stand-in for the heads
 * reader fails when {@link StageProgress} is the one that asks it.
 */
class StageProgressCheckpointStepTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    java.nio.file.Path planFolder;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /**
     * Stands in for git: answers the empty version, and, where the plans have not all passed, fails when the progress count is the one that asks. The
     * snapshot's audit row asks the heads too, from outside {@link StageProgress}, and is let through.
     */
    private static String headsUnlessTheCountAsks(boolean theCountMayAsk, List<String> repositories) {
        boolean theCountAsks = StackWalker.getInstance().walk(frames -> frames.anyMatch(frame -> frame.getClassName().equals(StageProgress.class.getName())));
        if (theCountAsks && !theCountMayAsk) {
            throw new AssertionError("the count of a stage asked the heads reader for " + repositories);
        }
        return "";
    }

    /** Sprint 28p with one stage S1 of that checkpoint (empty for none), one plan of three checks under it with {@code passed} of them passed. */
    private Sprint sprintWithStage(String checkpoint, int passed) {
        boolean plansAllPassed = passed == 3;
        record.readHeadsWith(repositories -> headsUnlessTheCountAsks(plansAllPassed, repositories));
        Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", checkpoint, false, "");
        ApprovedPlan.heldBy(sprint, planFolder);
        record.attach(planWithChecks(3, passed), "28p", "S1");
        return sprint;
    }

    private PlanId planWithChecks(int checks, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < checks; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("work", "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /** The bar of stage S1 in sprint 28p, as the project page draws it. */
    private JsonNode barOfTheStage() {
        for (JsonNode sprint : ProjectSnapshot.of(record).get("sprints")) {
            if ("28p".equals(sprint.get("name").asText())) {
                return sprint.get("stages").get(0).get("bar");
            }
        }
        throw new AssertionError("sprint 28p is not in the snapshot");
    }

    @Test
    @DisplayName("(1) a stage with a checkpoint whose three plan checks have passed and whose checkpoint lock is shut shows 3 of 4 and is not closed")
    void aShutCheckpointIsTheFourthStepNotYetPassed() {
        sprintWithStage("C1", 3);

        JsonNode bar = barOfTheStage();

        assertEquals(3, bar.get("passed").asInt(), bar.toString());
        assertEquals(4, bar.get("entered").asInt(), bar.toString());
        assertFalse(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("(2) the same stage with the checkpoint's lock open shows 4 of 4 and is closed")
    void anOpenCheckpointIsTheFourthStepPassed() {
        Sprint sprint = sprintWithStage("C1", 3);
        AuditFixtures.signOffCheckpoint(sprint, "C1");

        JsonNode bar = barOfTheStage();

        assertEquals(4, bar.get("passed").asInt(), bar.toString());
        assertEquals(4, bar.get("entered").asInt(), bar.toString());
        assertTrue(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("(3) a stage without a checkpoint and with three passed checks shows 3 of 3 and is closed, as before")
    void aStageWithoutACheckpointIsUnchanged() {
        sprintWithStage("", 3);

        JsonNode bar = barOfTheStage();

        assertEquals(3, bar.get("passed").asInt(), bar.toString());
        assertEquals(3, bar.get("entered").asInt(), bar.toString());
        assertTrue(record.stageClosed("28p", "S1"));
    }

    @Test
    @DisplayName("(4) a stage with a checkpoint whose plan checks have not all passed (2 of 3) shows 2 of 4, is not closed, and the count never asks the heads reader")
    void plansNotAllPassedNeverAskTheHeads() {
        sprintWithStage("C1", 2);

        JsonNode bar = barOfTheStage();

        assertEquals(2, bar.get("passed").asInt(), bar.toString());
        assertEquals(4, bar.get("entered").asInt(), bar.toString());
        assertFalse(record.stageClosed("28p", "S1"));
    }
}
