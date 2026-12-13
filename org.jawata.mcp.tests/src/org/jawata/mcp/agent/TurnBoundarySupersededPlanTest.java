package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.Judgement;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R-A5, TB1: the turn-end notice and the opening of a run name no plan whose owning hire has ended and which a later hire corrected
 * through {@code fixes}. The rule is in the one place both read, {@link ToolStepLedger#pending}. The engine's {@code plan_steps} answer is
 * replaced by a fixed one and the registry is the test's own.
 */
class TurnBoundarySupersededPlanTest {

    private static final String LEDGER_PLAN = "plan-ledger-superseded";
    private static final String OWNER = "plan-owner-superseded";

    /** A plan_steps answer listing one plan of a sprint (it has a name and an owner), its next step open. */
    private static ToolCalls planStepsListing(boolean inFlight) {
        return planStepsListing(OWNER, inFlight);
    }

    /** The same answer with the plan's recorded owner given: a hire's plan id, an empty string, or a session's key. */
    private static ToolCalls planStepsListing(String owner, boolean inFlight) {
        return new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                Map<String, Object> step = new LinkedHashMap<>();
                step.put("index", 1);
                step.put("tool", "compile_workspace");
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("planId", LEDGER_PLAN);
                row.put("owner", owner);
                row.put("name", "the sprint's plan");
                row.put("inFlight", inFlight);
                row.put("step", step);
                List<Map<String, Object>> pending = new ArrayList<>();
                pending.add(row);
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("pending", pending);
                return ToolResponse.success(data);
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    private static TurnBoundary boundaryOver(ToolCalls calls, HireRegistry hires) {
        return new TurnBoundary(new ToolStepLedger(calls, Optional.of("principal-superseded"), hires), new AttemptLedger());
    }

    private static PrincipalSession session() {
        return new PrincipalSession("superseded-1", "/w", false);
    }

    /** The owner hire ran and ended on this thread. */
    private static void theOwnerEnded(HireRegistry hires) {
        try (HireRegistry.Registration ran = hires.begin("pm", "superseded owner", "", "superseded-chat", Optional.empty())) {
            hires.planOpened(OWNER);
        }
    }

    private static void aLaterHireFixesTheOwner(HireRegistry hires) {
        hires.noteFixes(OWNER, "plan-later-hire-superseded");
    }

    @Test
    @DisplayName("a plan whose owner hire ended and which a later hire named in fixes is named neither by the turn end nor by the opening")
    void aSupersededPlanIsNamedByNeither() {
        HireRegistry hires = new HireRegistry();
        theOwnerEnded(hires);
        aLaterHireFixesTheOwner(hires);
        TurnBoundary boundary = boundaryOver(planStepsListing(false), hires);

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(session());
        TurnBoundary.Opening opening = boundary.openingOf(session());

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.FORWARD, verdict.kind(), "the superseded plan holds the turn: " + verdict.text()),
            () -> assertNull(opening.step(), "the opening names a superseded plan"),
            () -> assertNotEquals(TurnBoundary.Standing.STEP, opening.standing()));
    }

    /** One row of a plan_steps answer of several plans: the plan's id and its recorded owner; none of them is in flight. */
    private record Row(String planId, String owner) {
    }

    /** The answer of plan_steps for a session with several plans, the rows in the order given (the tool lists the oldest plan first). */
    private static ToolCalls plansListing(Row... rows) {
        return new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                List<Map<String, Object>> pending = new ArrayList<>();
                for (Row planRow : rows) {
                    Map<String, Object> step = new LinkedHashMap<>();
                    step.put("index", 1);
                    step.put("tool", "compile_workspace");
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("planId", planRow.planId());
                    row.put("owner", planRow.owner());
                    row.put("name", "the plan " + planRow.planId());
                    row.put("inFlight", false);
                    row.put("step", step);
                    pending.add(row);
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("pending", pending);
                return ToolResponse.success(data);
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    /** The hire that owns the plan {@code owner} ran and ended on this thread. */
    private static void endedOwner(HireRegistry hires, String owner) {
        try (HireRegistry.Registration ran = hires.begin("pm", "owner " + owner, "", "superseded-chat", Optional.empty())) {
            hires.planOpened(owner);
        }
    }

    @Test
    @DisplayName("two plans of one session whose owner hires ended: the older is named neither by the turn end nor by the opening, the newer is (28i R-A5c)")
    void theOlderOfTwoEndedOwnersPlansIsNotNamedAndTheNewerIs() {
        HireRegistry hires = new HireRegistry();
        endedOwner(hires, OWNER);
        endedOwner(hires, "plan-owner-newer");
        ToolCalls calls = plansListing(new Row("plan-ledger-older", OWNER), new Row("plan-ledger-newer", "plan-owner-newer"));
        StepLedger ledger = new ToolStepLedger(calls, Optional.of("principal-superseded"), hires);
        TurnBoundary boundary = new TurnBoundary(ledger, new AttemptLedger());

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(session());
        TurnBoundary.Opening opening = boundary.openingOf(session());

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), "the newer plan holds the turn: " + verdict.text()),
            () -> assertTrue(verdict.text().contains("plan-ledger-newer"), "the turn end names the newer plan: " + verdict.text()),
            () -> assertTrue(!verdict.text().contains("plan-ledger-older"), "the turn end names the older plan: " + verdict.text()),
            () -> assertEquals(TurnBoundary.Standing.STEP, opening.standing()),
            () -> assertEquals("plan-ledger-newer", opening.step().planId(), "the opening names the older plan, not the newer"),
            () -> assertEquals(List.of("plan-ledger-newer"), ledger.pending(session()).stream().map(StepLedger.Pending::planId).toList(),
                "the ledger lists the older plan"));
    }

    @Test
    @DisplayName("a single plan whose owner hire ended, with no later plan of the session, is still named by the turn end and by the opening (28i R-A5c)")
    void theOnlyPlanOfAnEndedOwnerIsStillNamed() {
        HireRegistry hires = new HireRegistry();
        theOwnerEnded(hires);
        TurnBoundary boundary = boundaryOver(planStepsListing(false), hires);

        TurnBoundary.Verdict verdict = boundary.atTurnEnd(session());
        TurnBoundary.Opening opening = boundary.openingOf(session());

        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), "the newest plan of an ended owner is dropped: " + verdict.text()),
            () -> assertTrue(verdict.text().contains(LEDGER_PLAN), verdict.text()),
            () -> assertEquals(TurnBoundary.Standing.STEP, opening.standing()),
            () -> assertEquals(LEDGER_PLAN, opening.step().planId()));
    }

    @Test
    @DisplayName("a plan whose owner is the session itself (no hire id) is still named: an owner that is not a hire never counts as ended")
    void aPlanOwnedByTheSessionIsStillNamed() {
        HireRegistry hires = new HireRegistry();
        StepLedger sessionOwned = new ToolStepLedger(planStepsListing("main-session", false), Optional.of("principal-superseded"), hires);
        StepLedger noOwner = new ToolStepLedger(planStepsListing("", false), Optional.of("principal-superseded"), hires);
        TurnBoundary boundary = new TurnBoundary(sessionOwned, new AttemptLedger());

        // an empty owner is a plan nobody entered, so the boundary never names it; the ledger still lists it
        assertAll(
            () -> assertEquals(TurnBoundary.Kind.REPORT, boundary.atTurnEnd(session()).kind()),
            () -> assertEquals(LEDGER_PLAN, boundary.openingOf(session()).step().planId()),
            () -> assertEquals(1, sessionOwned.pending(session()).size(), "a plan the session owns is dropped from the ledger"),
            () -> assertEquals(1, noOwner.pending(session()).size(), "a plan with no recorded owner is dropped from the ledger"));
    }

    @Test
    @DisplayName("a plan whose owner hire still runs is still named, even when a later hire names the owner in fixes")
    void aPlanWhoseOwnerRunsIsStillNamed() {
        HireRegistry hires = new HireRegistry();
        try (HireRegistry.Registration running = hires.begin("pm", "superseded owner", "", "superseded-chat", Optional.empty())) {
            hires.planOpened(OWNER);
            aLaterHireFixesTheOwner(hires);

            StepLedger ledger = new ToolStepLedger(planStepsListing(true), Optional.of("principal-superseded"), hires);
            TurnBoundary.Opening opening = boundaryOver(planStepsListing(true), hires).openingOf(session());
            // the same plan listed as waiting, not in flight, while the registry says its owner runs: the rule must not drop it
            TurnBoundary.Verdict verdict = boundaryOver(planStepsListing(false), hires).atTurnEnd(session());

            assertAll(
                () -> assertEquals(1, ledger.pending(session()).size(), "the plan of a running owner is dropped"),
                () -> assertEquals(TurnBoundary.Standing.WORKING, opening.standing()),
                () -> assertEquals(LEDGER_PLAN, opening.step().planId()),
                () -> assertEquals(TurnBoundary.Kind.REPORT, verdict.kind(), verdict.text()));
        }
    }
}
