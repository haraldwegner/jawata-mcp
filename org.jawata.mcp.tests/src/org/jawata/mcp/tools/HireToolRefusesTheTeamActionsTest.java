package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Phase 2b_1 item 6: asking and widening moved from the hire tool to the {@code team} tool. A hire call that still sends them is refused naming
 * the tool to use, and a hire call that still sends {@code action="hire"} hires as it did, the value ignored.
 */
class HireToolRefusesTheTeamActionsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path dir;

    @Test
    @DisplayName("item 6: a hire call with action ask or widen is refused, and the refusal names the team tool")
    void askAndWidenAreRefusedNamingTheTeamTool() {
        ToolRegistry registry = new ToolRegistry();
        HireTool hire = new HireTool(HostProcesses.system(), new RuntimeArtifactStore(dir.resolve("artifacts")), new PlanLedger(), () -> null,
            () -> registry);
        ToolResponse asked = hire.execute(JSON.createObjectNode().put("action", "ask").put("question", "what are you doing?"));
        ToolResponse widened = hire.execute(JSON.createObjectNode().put("action", "widen").put("hireId", "h-1"));

        assertAll(
            () -> assertFalse(asked.isSuccess(), "an ask through the hire tool was answered"),
            () -> assertTrue(String.valueOf(asked.getError()).contains("team"), "the refusal of ask names the team tool: " + asked.getError()),
            () -> assertFalse(widened.isSuccess(), "a widen through the hire tool was answered"),
            () -> assertTrue(String.valueOf(widened.getError()).contains("team"), "the refusal of widen names the team tool: " + widened.getError()));
    }

    @Test
    @DisplayName("item 6: a hire call that still sends action hire is not refused for it: the hire path's own refusal of the missing steps answers")
    void aHireCallThatStillSendsActionHireIsNotRefusedForIt() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        org.jawata.mcp.knowledge.LearnerEventStore journal = new org.jawata.mcp.knowledge.LearnerEventStore(
            org.jawata.mcp.knowledge.H2ExperienceStore.openMemory());
        HireTool hire = new HireTool(HostProcesses.system(), new RuntimeArtifactStore(dir.resolve("artifacts")), new PlanLedger(), () -> journal,
            () -> registry, () -> new org.jawata.mcp.execution.SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"));
        Path seatFile = dir.resolve("cataloguer.md");
        Files.writeString(seatFile, "---\nname: cataloguer\nbrain: claude-code\nmodel: claude-sonnet-5\nkind: code\neffort: medium\n"
            + "tools: [inspect, search_symbols, analyze, experience]\ngates: []\nttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\n"
            + "max_tool_steps: 80\n---\nYou are the cataloguer seat.\n");
        ObjectNode noSteps = JSON.createObjectNode().put("action", "hire").put("hirer", "chief-engineer").put("seat", "cataloguer")
            .put("seatFile", seatFile.toString()).put("task", "naming things")
            .put("brief", "name them").put("workingDirectory", dir.toString());

        ToolResponse refused = hire.execute(noSteps);
        String error = String.valueOf(refused.getError());

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a hire without steps was accepted"),
            () -> assertFalse(error.contains("does not read"), "action=hire was refused as an argument the hire tool does not read: " + error),
            () -> assertFalse(error.contains("team("), "action=hire was refused as a team action: " + error));
    }
}
