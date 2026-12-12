package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.host.PersonDebugTurn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, Stage 25, F2 (ARCHITECTURE-28i-s25.md): while the person has a debug launch of their own, the agent is refused the debug tool,
 * and the person's own debugger, which reaches the tool as an editor caller, is not. Each test asks the tool to attach with a pid of zero, so
 * an allowed call is answered by the pid check and a refused one by the turn.
 */
class DebugToolPersonTurnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final PersonDebugTurn turn = new PersonDebugTurn();
    private final PersonDebugTurn.Launch personsLaunch = turn.begin();
    private final DebugTool tool = new DebugTool(() -> null, null, null, null, turn);

    /** Gives the turn back to the agent, so the person's launch ends with the test that began it. */
    @AfterEach
    void theTurnIsReturned() {
        personsLaunch.end();
    }

    private ObjectNode attachWithNoPid() {
        return JSON.createObjectNode().put("action", "attach").put("pid", 0);
    }

    @Test
    @DisplayName("the agent is refused the debug tool while the person's debug launch runs")
    void theAgentIsRefusedWhileThePersonDebugs() {
        ToolResponse answer = CallerIdentity.minted("mcp").speaking(() -> tool.execute(attachWithNoPid()));

        assertEquals("PERSON_IS_DEBUGGING", answer.getError().getCode());
    }

    @Test
    @DisplayName("the person's own debugger, an editor caller, is not refused the debug tool while the person's debug launch runs")
    void thePersonsOwnDebuggerIsNotRefusedWhileThePersonDebugs() {
        ToolResponse answer = CallerIdentity.editor("dap-test").speaking(() -> tool.execute(attachWithNoPid()));

        assertNotEquals("PERSON_IS_DEBUGGING", answer.getError() == null ? null : answer.getError().getCode(),
            "the person's own launch is not refused by the person's turn");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
    }
}
