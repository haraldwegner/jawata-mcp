package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.execution.SeatHire.Brain;
import org.jawata.mcp.execution.SeatHire.Brain.Can;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 28h-bugfixes H34 (his order 2026-12-05): which agent programs can start agents of their own that jawata cannot switch off. */
class ProgramsThatStartTheirOwnAgentsTest {

    @Test
    @DisplayName("28h-bugfixes H34: Cursor, Antigravity, Copilot and Codex can start agents of their own that jawata cannot switch off; Claude Code cannot, its are withheld")
    void theProgramsThatCannotBeToldAreKnown() {
        assertAll(
            () -> assertTrue(Brain.CURSOR.can(Can.START_UNHELD_AGENTS), "Cursor offers Task and has no option that withholds a tool"),
            () -> assertTrue(Brain.ANTIGRAVITY.can(Can.START_UNHELD_AGENTS), "Antigravity offers its sub-agent and swarm tools and no option"),
            () -> assertTrue(Brain.COPILOT.can(Can.START_UNHELD_AGENTS), "Copilot's /fleet sub-agents, tool name not measured"),
            () -> assertTrue(Brain.CODEX.can(Can.START_UNHELD_AGENTS), "Codex's multi_agent, its adapter's switch not measured"),
            () -> assertFalse(Brain.CLAUDE_CODE.can(Can.START_UNHELD_AGENTS), "CONTROL: Claude's Task and Agent are withheld from every brain"));
    }
}
