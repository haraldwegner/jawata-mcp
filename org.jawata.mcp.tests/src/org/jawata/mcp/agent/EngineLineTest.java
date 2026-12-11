package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.jawata.mcp.execution.Mode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Sprint 28i, 1.5 (e), D2a-2: the five cases of the lead's ruling for the line the engine tells the brain's hook, each by its whole text. */
class EngineLineTest {

    @Test
    @DisplayName("Single with no run: Single, no run")
    void singleWithNoRun() {
        assertEquals("Single, no run", EngineLine.of(Mode.SINGLE, false, false, 0, 0));
    }

    @Test
    @DisplayName("Team, run finished (the stage index is past the count): Team, no run")
    void teamWithAFinishedRun() {
        assertEquals("Team, no run", EngineLine.of(Mode.TEAM, true, false, 4, 3));
    }

    @Test
    @DisplayName("Team, run active on stage 2 of 3: Run: stage 2 of 3, Team")
    void teamActive() {
        assertEquals("Run: stage 2 of 3, Team", EngineLine.of(Mode.TEAM, true, false, 2, 3));
    }

    @Test
    @DisplayName("Single, run active on stage 1 of 1: Run: stage 1 of 1, Single")
    void singleActive() {
        assertEquals("Run: stage 1 of 1, Single", EngineLine.of(Mode.SINGLE, true, false, 1, 1));
    }

    @Test
    @DisplayName("Team, run paused on stage 2 of 3: the paused text names Run and go on")
    void teamPaused() {
        assertEquals("Run: stage 2 of 3, Team, paused, waits for Run or go on", EngineLine.of(Mode.TEAM, true, true, 2, 3));
    }
}
