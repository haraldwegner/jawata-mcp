package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.PlanStepsTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The turn boundary of a session whose autonomy is granted: a plan the session never entered holds nothing, even when it is listed to the
 * session, and a waiting step of the session's own plan does not send the lead back while the session's own hire runs. Fixtures are copied
 * from {@link TurnBoundaryTest} and {@link AutocontinueFiringTest}.
 */
class TurnBoundaryUnownedPlanTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Whose key the agent's ledger asks with. */
    private static final String OWNER = "turn-boundary-owner";

    /** A sprint plan, entered and owned by the session. */
    private static PlanLedger ledgerWithTwoSteps() {
        PlanLedger ledger = new PlanLedger();
        var id = ledger.openSprint("turn boundary", "", List.of(
            new PlannedStep("First", "compile_workspace", JSON.createObjectNode(), null, false, false),
            new PlannedStep("Second", "run_tests", JSON.createObjectNode(), null, false, false)));
        ledger.ownedBy(id, OWNER);
        return ledger;
    }

    /** A plan opened by the plain hire path (no marks, so no name), listed to the session by its owner but never entered. */
    private static PlanLedger ledgerWithHirePlanOwnedNotEntered() {
        PlanLedger ledger = new PlanLedger();
        var id = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.ownedBy(id, OWNER);
        return ledger;
    }

    private static StepLedger agentsLedger(PlanLedger ledger) {
        return new ToolStepLedger(toolsOver(ledger), java.util.Optional.of(OWNER));
    }

    /** The engine's tool surface as the agent sees it, with only the tool that reads the plan ledger. */
    private static ToolCalls toolsOver(PlanLedger ledger) {
        PlanStepsTool steps = new PlanStepsTool(ledger);
        return new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "plan_steps".equals(name) ? caller.speaking(() -> steps.execute(arguments)) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    private static PrincipalSession grantedSession() {
        PrincipalSession session = new PrincipalSession("s1", "/w", false);
        session.setMode(Channel.HOST, org.jawata.mcp.execution.Mode.TEAM);
        return session;
    }

    @Test
    @DisplayName("a plan the session never entered holds nothing, even when it is listed to the session: the turn is forwarded")
    void anUnownedPlanHoldsNothing() {
        PlanLedger ledger = ledgerWithHirePlanOwnedNotEntered();
        TurnBoundary boundary = new TurnBoundary(agentsLedger(ledger), new AttemptLedger(), session -> false);

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(grantedSession());

        assertEquals(TurnBoundary.Kind.FORWARD, verdict.kind(),
            "a plan the session never entered must hold nothing, even when it is listed to the session, so the turn is forwarded; got: " + verdict.text());
    }

    @Test
    @DisplayName("a waiting step with the session's own hire running is forwarded, the lead is not sent back")
    void aWaitingStepWithOwnHireRunningIsForwarded(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        PlanLedger ledger = ledgerWithTwoSteps();
        TurnBoundary boundary = new TurnBoundary(agentsLedger(ledger), new AttemptLedger(), session -> true, session -> java.util.Optional.empty(),
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch)));

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(ResumableRunFixture.startRun(new PrincipalSession("s1", "/w", false)));

        assertEquals(TurnBoundary.Kind.FORWARD, verdict.kind(),
            "a waiting step while the session's own hire runs must be forwarded, not resumed; got: " + verdict.text());
    }
}
