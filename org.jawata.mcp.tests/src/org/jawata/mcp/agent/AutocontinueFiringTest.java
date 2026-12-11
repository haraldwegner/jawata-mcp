package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.PlanStepsTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Autocontinue sends main on only when its project manager is done (sprint 28h-bugfixes, 1a, M3): for a plan main or its project manager
 * entered, never while a hire of its own runs, not past a step of the person, and not after a project manager that failed.
 */
class AutocontinueFiringTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static PrincipalSession granted(String id) {
        PrincipalSession session = new PrincipalSession(id, "/w", false);
        session.setMode(Channel.HOST, org.jawata.mcp.execution.Mode.TEAM);
        return session;
    }

    private static PlanId sprint(PlanLedger ledger, String name, String owner, boolean firstIsCheckpoint) {
        PlanId id = ledger.openSprint(name, "", List.of(
            new PlannedStep("First", "compile_workspace", JSON.createObjectNode(), null, firstIsCheckpoint, false),
            new PlannedStep("Second", "run_tests", JSON.createObjectNode(), null, false, false)));
        if (owner != null) {
            ledger.ownedBy(id, owner);
        }
        return id;
    }

    private static StepLedger over(PlanLedger ledger, String key) {
        PlanStepsTool steps = new PlanStepsTool(ledger);
        return new ToolStepLedger(new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "plan_steps".equals(name) ? caller.speaking(() -> steps.execute(arguments)) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        }, Optional.of(key));
    }

    private static TurnBoundary boundary(PlanLedger ledger, String key, boolean hireRuns, Optional<String> managerFailed) {
        return new TurnBoundary(over(ledger, key), new AttemptLedger(), session -> hireRuns, session -> managerFailed);
    }

    /** The boundary over a project record: with a run started on the session and work in the record, a pending step is resumed. */
    private static TurnBoundary boundary(PlanLedger ledger, String key, boolean hireRuns, Optional<String> managerFailed,
            java.util.function.Supplier<org.jawata.mcp.learn.ProjectRecord> record) {
        return new TurnBoundary(over(ledger, key), new AttemptLedger(), session -> hireRuns, session -> managerFailed, record);
    }

    /** A session with a run started on it, the run rule's condition where the old tests switched autonomy on. */
    private static PrincipalSession running(String id) {
        return ResumableRunFixture.startRun(new PrincipalSession(id, "/w", false));
    }

    @Test
    @DisplayName("a plan nobody in this session entered never sends main on")
    void anUnownedPlanSendsNobodyOn() {
        PlanLedger ledger = new PlanLedger();
        sprint(ledger, "unowned", null, false);

        TurnBoundary.Verdict verdict = boundary(ledger, "m3-key-a", false, Optional.empty()).atTurnEnd(granted("m3-chat-a"));

        assertEquals(TurnBoundary.Kind.FORWARD, verdict.kind(), verdict.text());
    }

    @Test
    @DisplayName("the plan main's project manager entered is the session's: main is sent on with its next step")
    void theProjectManagersPlanIsTheSessions(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        HireRegistry.shared().speaksFor("m3-key-b", "m3-chat-b");
        HireRegistry.shared().startedBy("plan-m3-pm-b", "m3-key-b");
        PlanLedger ledger = new PlanLedger();
        sprint(ledger, "pm plan", "plan-m3-pm-b", false);

        TurnBoundary.Verdict verdict = boundary(ledger, "m3-key-b", false, Optional.empty(),
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch))).atTurnEnd(running("m3-chat-b"));

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.RESUME, verdict.kind(), verdict.text()),
            () -> assertTrue(verdict.text().contains("compile_workspace") && verdict.text().contains("project manager"), verdict.text()));
    }

    @Test
    @DisplayName("a reached checkpoint does not stop main: the project manager's next task is given; while a hire of main's runs nobody is sent on")
    void aCheckpointAloneDoesNotStopMain(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        PlanLedger ledger = new PlanLedger();
        PlanId id = sprint(ledger, "checkpointed", "m3-key-c", true);
        ledger.advanceIfGatePassed(id, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));

        java.util.function.Supplier<org.jawata.mcp.learn.ProjectRecord> record =
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        TurnBoundary.Verdict after = boundary(ledger, "m3-key-c", false, Optional.empty(), record).atTurnEnd(running("m3-chat-c"));
        TurnBoundary.Verdict running = boundary(ledger, "m3-key-c", true, Optional.empty(), record).atTurnEnd(running("m3-chat-c"));

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.RESUME, after.kind(), after.text()),
            () -> assertTrue(after.text().contains("First"), "the reached checkpoint is not named: " + after.text()),
            () -> assertEquals(TurnBoundary.Kind.FORWARD, running.kind(), "sent on while a hire runs: " + running.text()));
    }

    @Test
    @DisplayName("a project manager that failed or was stopped is a showstopper: main is told and not sent on")
    void aFailedProjectManagerStopsMain(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        PlanLedger ledger = new PlanLedger();
        sprint(ledger, "failed", "m3-key-d", false);

        TurnBoundary.Verdict verdict = boundary(ledger, "m3-key-d", false, Optional.of("stopped: by the person"),
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch))).atTurnEnd(running("m3-chat-d"));

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text()),
            () -> assertTrue(verdict.text().contains("project manager") && verdict.text().contains("stopped: by the person"), verdict.text()));
    }

    @Test
    @DisplayName("the registry knows the last project manager under a session failed, and forgets it once a later one ends well")
    void theRegistryKnowsTheLastProjectManagerFailed() {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor("m3-key-e", "m3-chat-e");
        hires.startedBy("plan-m3-pm-e1", "m3-key-e");
        hires.startedBy("plan-m3-pm-e2", "m3-key-e");
        hires.record("pm", "m3 first brief", JSON.createObjectNode().put("plan", "plan-m3-pm-e1").put("cleanExit", false)
            .put("stoppedBy", "the person").put("answer", ""));
        Optional<String> failed = hires.failedManager("m3-chat-e");
        hires.record("pm", "m3 second brief", JSON.createObjectNode().put("plan", "plan-m3-pm-e2").put("cleanExit", true).put("answer", "done"));
        Optional<String> after = hires.failedManager("m3-chat-e");

        assertAll(
            () -> assertTrue(failed.orElse("").contains("stopped: the person"), "the failure is not said: " + failed),
            () -> assertEquals(Optional.empty(), after),
            () -> assertEquals(Optional.empty(), hires.failedManager("m3-chat-nobody")));
    }
}
