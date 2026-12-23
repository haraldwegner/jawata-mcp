package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 28i S2 C2-arch-3 (D1): a stage is closed only when the findings homed under it are all SEEN_LIVE, besides its plans passed and its audit lock open. */
class ProjectRecordStageClosedFindingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Sprint sprint;

    @BeforeEach
    void aSprintWithAStageWhoseOnePlanHasPassed() {
        record = ProjectRecord.keptInFile(folder.resolve("plans").resolve("project-control.json"), null);
        sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", "", false, "");
        PlannedStep check = new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false);
        PlanId plan = record.ledger().openSprint("work", "", List.of(check));
        assertTrue(record.attach(plan, "28p", "S1"));
        assertTrue(record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true)).advanced());
    }

    /** Whether the snapshot lists the stage in its {@code closed} rows (the list ProjectSnapshot fills from ProjectRecord#stageClosed). */
    private boolean listedAsClosedBySnapshot(String stage) {
        for (JsonNode row : ProjectSnapshot.of(record).path("closed")) {
            if ("28p".equals(row.path("sprint").asText()) && stage.equals(row.path("stage").asText())) {
                return true;
            }
        }
        return false;
    }

    private void assertReadsClosed(boolean expected, String when) {
        assertEquals(expected, record.stageClosed("28p", "S1"), "stageClosed " + when);
        assertEquals(expected, listedAsClosedBySnapshot("S1"), "the snapshot's closed rows " + when);
    }

    @Test
    @DisplayName("a stage with passed plans reads closed until a finding is homed under it, and closed again only when that finding is SEEN_LIVE; BUILT does not close it")
    void aFindingHoldsTheStageOpenUntilSeenLive() {
        assertReadsClosed(true, "before any finding");

        assertTrue(record.enterFinding(Channel.BRAIN, "28p", "S1", "tester", "audit", "the button does nothing").applied());
        assertReadsClosed(false, "with an OPEN finding");

        assertTrue(record.findingBuilt("28p", "f1", new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true)).applied());
        assertReadsClosed(false, "with a BUILT finding");

        assertTrue(record.findingSeenLive(Channel.HOST, "28p", "f1", "I saw it work").applied());
        assertReadsClosed(true, "with a SEEN_LIVE finding");
    }

    @Test
    @DisplayName("an OPEN finding homed under another stage of the sprint does not hold this stage open")
    void aFindingOfAnotherStageDoesNotHoldThisOne() {
        sprint.addStage("S2", "S1", "second", "from the plan", "", false, "");
        assertTrue(record.stageClosed("28p", "S1"));

        assertTrue(record.enterFinding(Channel.BRAIN, "28p", "S2", "tester", "audit", "belongs to the second").applied());

        assertTrue(record.stageClosed("28p", "S1"));
        assertFalse(record.stageClosed("28p", "S2"), "S2 has no plan and an open finding");
    }
}
