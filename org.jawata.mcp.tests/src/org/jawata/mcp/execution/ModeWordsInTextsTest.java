package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.agent.AttemptLedger;
import org.jawata.mcp.agent.PrincipalSession;
import org.jawata.mcp.agent.ResumableRunFixture;
import org.jawata.mcp.agent.StepLedger;
import org.jawata.mcp.agent.TurnBoundary;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.tools.FilesTool;
import org.jawata.mcp.tools.HireTool;
import org.jawata.mcp.tools.ShellTool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * AR9: the texts that brains and the person read name the mode (Team, Single), not the removed autocontinue switch. One test per text; each asserts
 * the words of the mode that belong to that text and that the word autocontinue is not in it, in any case.
 */
class ModeWordsInTextsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("AR9 (1): the shell refusal of the Team mode says the mode is Team and how to switch the mode to Single, and holds no autocontinue")
    void theTeamShellRefusalNamesTheMode() {
        String text = PrincipalGrant.refuseShell(Mode.TEAM).orElseThrow();

        assertTrue(text.contains("the mode is Team"), text);
        assertTrue(text.contains("switch the mode to Single"), text);
        assertFalse(text.toLowerCase(Locale.ROOT).contains("autocontinue"), "the text still names autocontinue: " + text);
    }

    @Test
    @DisplayName("AR9 (2): the hire refusal of the Single mode says the mode is Single and how to switch the mode to Team, and holds no autocontinue")
    void theSingleHireRefusalNamesTheMode() {
        String text = PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.LEAD)).orElseThrow();

        assertTrue(text.contains("the mode is Single"), text);
        assertTrue(text.contains("switch the mode to Team"), text);
        assertFalse(text.toLowerCase(Locale.ROOT).contains("autocontinue"), "the text still names autocontinue: " + text);
    }

    @Test
    @DisplayName("AR9 (3): the hint of a refused hire of the project manager says switch the mode to Team, and holds no autocontinue")
    void theHireRefusalHintNamesTheMode(@TempDir Path dir) throws Exception {
        String key = "mode-words-" + System.nanoTime();
        HireRegistry.shared().speaksFor(key, "mode-words-chat-" + System.nanoTime());
        PrincipalGrant.set(key, Mode.SINGLE);
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            ToolRegistry gates = new ToolRegistry();
            gates.register(new FilesTool());
            EngineSettings held = name -> SettingKeys.SEATS_BRAINS.name().equals(name) ? Optional.of("developer=claude-code/claude-sonnet-5")
                : HireTool.BRAINS_SETTING.equals(name) ? Optional.of("{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"}}") : Optional.empty();
            LearnerEventStore events = new LearnerEventStore(store);
            HireTool tool = new HireTool(HostProcesses.system(), new RuntimeArtifactStore(dir.resolve("artifacts")), new PlanLedger(), () -> events,
                () -> gates, () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), () -> null, () -> held, null, () -> null);
            Path seat = dir.resolve("developer.md");
            Files.writeString(seat, "---\nname: developer\nbrain: claude-code\nmodel: claude-sonnet-5\nkind: code\neffort: medium\ntools: [inspect]\ngates: []\n"
                + "ttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\nYou are the developer seat.\n");
            ObjectNode arguments = JSON.createObjectNode().put("hirer", "main").put("seat", "developer").put("seatFile", seat.toString())
                .put("brief", "INSTRUCTION 1\nTOOL: organize_imports\nARGUMENTS: {\"filePath\":\"src/A.java\"}\n").put("task", "tidying")
                .put("workingDirectory", dir.toString());
            arguments.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "files")
                .set("arguments", JSON.createObjectNode().put("action", "search").put("folder", dir.toString()).put("glob", "developer.md").put("pattern", "developer"))));

            ToolResponse refused = CallerIdentity.supplied(key).speaking(() -> tool.execute(arguments));

            assertFalse(refused.isSuccess(), "the developer was hired in Single");
            assertEquals("HIRE_NOT_ALLOWED", refused.getError().getCode(), String.valueOf(refused.getError().getMessage()));
            String hint = refused.getError().getHint();
            assertTrue(hint.contains("switch the mode to Team"), hint);
            assertFalse(hint.toLowerCase(Locale.ROOT).contains("autocontinue"), "the hint still names autocontinue: " + hint);
        } finally {
            PrincipalGrant.remove(key);
            store.close();
        }
    }

    @Test
    @DisplayName("P108 (4): the hire refusal of the Single mode holds the whole rule phrase, main works alone and hires only reviewers and, on his release word, the release manager, and neither the old words nor autocontinue")
    void theSingleHireRefusalHoldsTheWholeRulePhrase() {
        String text = PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.LEAD)).orElseThrow();

        assertTrue(text.contains("in Single, main works alone and hires only reviewers and, on his release word, the release manager"), text);
        assertTrue(text.contains("switch the mode to Team"), text);
        assertFalse(text.contains("main changes code itself, with the shell"), "the text still holds the old words: " + text);
        assertFalse(text.toLowerCase(Locale.ROOT).contains("autocontinue"), "the text still names autocontinue: " + text);
    }

    @Test
    @DisplayName("P108 (8): the refused hire of a project-manager-like seat in Single answers HIRE_NOT_ALLOWED whose message holds the whole rule phrase")
    void theRefusedHireMessageHoldsTheWholeRulePhrase(@TempDir Path dir) throws Exception {
        ToolResponse refused = refusedDeveloperHireInSingle(dir);

        assertFalse(refused.isSuccess(), "the developer was hired in Single");
        assertEquals("HIRE_NOT_ALLOWED", refused.getError().getCode(), String.valueOf(refused.getError().getMessage()));
        assertTrue(refused.getError().getMessage().contains("in Single, main works alone and hires only reviewers and, on his release word, the release manager"),
            refused.getError().getMessage());
    }

    @Test
    @DisplayName("P108 (9): the hint of that refusal is exactly the sentence that names the reviewers and the release manager, and holds no autocontinue")
    void theRefusedHireHintIsTheWholeRuleSentence(@TempDir Path dir) throws Exception {
        ToolResponse refused = refusedDeveloperHireInSingle(dir);

        assertFalse(refused.isSuccess(), "the developer was hired in Single");
        String hint = refused.getError().getHint();
        assertEquals("in Single, main hires only reviewers and, on his release word, the release manager: hire one of those (a reviewer's role is in the seat tree), "
            + "or switch the mode to Team to hire the project manager", hint);
        assertTrue(hint.contains("the release manager"), hint);
        assertFalse(hint.toLowerCase(Locale.ROOT).contains("autocontinue"), "the hint still names autocontinue: " + hint);
    }

    /** The hire of the developer seat by main in Single, as AR9 (3) drives it; the answer is the refusal. */
    private static ToolResponse refusedDeveloperHireInSingle(Path dir) throws Exception {
        String key = "mode-words-p108-" + System.nanoTime();
        HireRegistry.shared().speaksFor(key, "mode-words-p108-chat-" + System.nanoTime());
        PrincipalGrant.set(key, Mode.SINGLE);
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            ToolRegistry gates = new ToolRegistry();
            gates.register(new FilesTool());
            EngineSettings held = name -> SettingKeys.SEATS_BRAINS.name().equals(name) ? Optional.of("developer=claude-code/claude-sonnet-5")
                : HireTool.BRAINS_SETTING.equals(name) ? Optional.of("{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"}}") : Optional.empty();
            LearnerEventStore events = new LearnerEventStore(store);
            HireTool tool = new HireTool(HostProcesses.system(), new RuntimeArtifactStore(dir.resolve("artifacts")), new PlanLedger(), () -> events,
                () -> gates, () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), () -> null, () -> held, null, () -> null);
            Path seat = dir.resolve("developer.md");
            Files.writeString(seat, "---\nname: developer\nbrain: claude-code\nmodel: claude-sonnet-5\nkind: code\neffort: medium\ntools: [inspect]\ngates: []\n"
                + "ttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\nYou are the developer seat.\n");
            ObjectNode arguments = JSON.createObjectNode().put("hirer", "main").put("seat", "developer").put("seatFile", seat.toString())
                .put("brief", "INSTRUCTION 1\nTOOL: organize_imports\nARGUMENTS: {\"filePath\":\"src/A.java\"}\n").put("task", "tidying")
                .put("workingDirectory", dir.toString());
            arguments.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "files")
                .set("arguments", JSON.createObjectNode().put("action", "search").put("folder", dir.toString()).put("glob", "developer.md").put("pattern", "developer"))));

            return CallerIdentity.supplied(key).speaking(() -> tool.execute(arguments));
        } finally {
            PrincipalGrant.remove(key);
            store.close();
        }
    }

    @Test
    @DisplayName("AR9 (4): the report of a turn that ends with a step open and no run going on says the mode is Single and to switch the mode to Team, and holds no autocontinue")
    void theTurnReportNamesTheMode() {
        TurnBoundary boundary = new TurnBoundary(session -> List.of(new StepLedger.Pending("plan-mode-words", 0, "compile_workspace")), new AttemptLedger());
        PrincipalSession session = new PrincipalSession("mode-words-session", "/w", false);

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(session);

        assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), "CONTROL: a step open and no run going on is reported: " + verdict.text());
        assertTrue(verdict.text().contains("The mode is Single"), verdict.text());
        assertTrue(verdict.text().contains("switch the mode to Team"), verdict.text());
        assertFalse(verdict.text().toLowerCase(Locale.ROOT).contains("autocontinue"), "the text still names autocontinue: " + verdict.text());
    }

    @Test
    @DisplayName("AR9b (5): the shell refusal main gets in Team says the mode is Team and how to switch the mode to Single, and holds no autocontinue")
    void theShellRefusalInTeamNamesTheMode(@TempDir Path dir) {
        String key = "mode-words-shell-" + System.nanoTime();
        HireRegistry.shared().speaksFor(key, "mode-words-shell-chat-" + System.nanoTime());
        PrincipalGrant.set(key, Mode.TEAM);
        try {
            ObjectNode arguments = JSON.createObjectNode().put("command", "echo hi").put("folder", dir.toString());

            ToolResponse refused = CallerIdentity.supplied(key).speaking(() -> new ShellTool().execute(arguments));

            assertFalse(refused.isSuccess(), "main in Team ran the shell");
            String text = refused.getError().getMessage() + " " + refused.getError().getHint();
            assertTrue(text.contains("the mode is Team"), text);
            assertTrue(text.contains("switch the mode to Single to work with the shell yourself"), text);
            assertFalse(text.toLowerCase(Locale.ROOT).contains("autocontinue"), "the text still names autocontinue: " + text);
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("AR9b (6): the report of a project manager that failed under a run in Team says Team mode does not send main on past that, and holds no autocontinue")
    void theManagerFailedReportNamesTheMode(@TempDir Path scratch) {
        TurnBoundary boundary = new TurnBoundary(session -> List.of(new StepLedger.Pending("plan-mode-words", 0, "compile_workspace")),
            new AttemptLedger(), session -> false, session -> Optional.of("stopped by the person"),
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch)));
        PrincipalSession session = ResumableRunFixture.startRun(new PrincipalSession("mode-words-team", "/w", false));

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(session);

        assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), "CONTROL: a failed manager under a run is reported: " + verdict.text());
        assertTrue(verdict.text().contains("Team mode does not send main on past that"), verdict.text());
        assertFalse(verdict.text().toLowerCase(Locale.ROOT).contains("autocontinue"), "the text still names autocontinue: " + verdict.text());
    }

    @Test
    @DisplayName("AR9c (7): the report of a step that cannot move after two resumptions in a Team run says Team mode does not send main back to it, and holds no autocontinue")
    void theCannotMoveReportNamesTheMode(@TempDir Path scratch) {
        TurnBoundary boundary = new TurnBoundary(session -> List.of(new StepLedger.Pending("plan-mode-words-cannot", 0, "compile_workspace")),
            new AttemptLedger(), session -> false, session -> Optional.empty(),
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch)));
        PrincipalSession session = ResumableRunFixture.startRun(new PrincipalSession("mode-words-cannot-move", "/w", false));
        boundary.atTurnEnd(session);
        boundary.atTurnEnd(session);

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(session);

        assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), "CONTROL: a step that cannot move is reported: " + verdict.text());
        assertTrue(verdict.text().contains("Team mode does not send main back to it"), verdict.text());
        assertFalse(verdict.text().toLowerCase(Locale.ROOT).contains("autocontinue"), "the text still names autocontinue: " + verdict.text());
    }
}
