package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Sprint 28h-bugfixes 28hb-11: a closed plan with an unpassed step is not sent back, its standing keeps its counts, and an open plan is still sent back. */
class PlanStandingClosedPlanTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final PlanLedger plans = new PlanLedger();

    private final HireRegistry hires = HireRegistry.shared();

    private static JsonNode empty() {
        return JSON.createObjectNode();
    }

    private static PlannedStep checked(String title, String tool) {
        return new PlannedStep(title, tool, empty(), null, false, false);
    }

    /** Enters a plan of two checked steps owned by this lead, with the first step passed and the second not, and returns its id. */
    private PlanId twoSteps(String leadId) {
        PlanId id = plans.openSprint("the sprint of " + leadId,
            "", List.of(checked("Compile", "compile_workspace"), checked("Diagnose", "get_diagnostics")));
        plans.ownedBy(id, leadId);
        plans.advanceIfGatePassed(id, new GateOutcome("compile_workspace", empty(), 0, true));
        return id;
    }

    // Row 28hb-11 of sprint 28h-bugfixes: a closed plan is never sent back.
    @Test
    @DisplayName("28hb-11: a closed plan with an unpassed step is not sent back to its pm")
    void aClosedPlanWithAnUnpassedStepIsNotSentBack() {
        String lead = "d11-closed-a";
        PlanId id = twoSteps(lead);

        plans.close(id);

        assertEquals(Optional.empty(), PlanStandingSendBack.of(plans, hires, lead),
            "a closed plan with an unpassed step was sent back");
    }

    @Test
    @DisplayName("28hb-11: the same plan before it is closed is sent back, so the closed-plan test cannot pass by nothing being sent back")
    void theSamePlanBeforeItIsClosedIsSentBack() {
        String lead = "d11-closed-b";
        twoSteps(lead);

        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(),
            "CONTROL: an open plan with an unpassed step was not sent back");
    }

    @Test
    @DisplayName("28hb-11: a closed plan's standing keeps its passed and total counts and is not open, cannot go on and has no next step")
    void aClosedPlansStandingKeepsItsCountsAndIsNotOpen() {
        String lead = "d11-closed-c";
        PlanId id = twoSteps(lead);

        plans.close(id);

        var standing = plans.standingOf(lead).orElseThrow();
        assertAll(
            () -> assertEquals(1, standing.passed(), "the closed plan lost its passed count"),
            () -> assertEquals(2, standing.total(), "the closed plan lost its total count"),
            () -> assertFalse(standing.open(), "a closed plan reports itself as open"),
            () -> assertFalse(standing.canGoOn(), "a closed plan reports that it can go on"),
            () -> assertTrue(standing.next().isEmpty(), "a closed plan still names a next step"));
    }

    @Test
    @DisplayName("28hb-11: a plan with every step passed and not closed is not sent back to its pm")
    void aPlanWithEveryStepPassedIsNotSentBack() {
        String lead = "d11-all-passed";
        PlanId id = plans.openSprint("the sprint of " + lead,
            "", List.of(checked("Compile", "compile_workspace"), checked("Diagnose", "get_diagnostics")));
        plans.ownedBy(id, lead);
        plans.advanceIfGatePassed(id, new GateOutcome("compile_workspace", empty(), 0, true));
        plans.advanceIfGatePassed(id, new GateOutcome("get_diagnostics", empty(), 0, true));

        assertEquals(Optional.empty(), PlanStandingSendBack.of(plans, hires, lead),
            "a plan with every step passed was sent back");
    }

    @Test
    @DisplayName("28hb-11: an open plan whose step never moves is sent back on every ask, with no limit on send-backs")
    void anOpenPlanWhoseStepNeverMovesIsSentBackOnEveryAsk() {
        String lead = "d11-loop";
        twoSteps(lead);

        for (int ask = 1; ask <= 5; ask++) {
            assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(),
                "ask " + ask + " of 5: the open plan whose step never moves was not sent back");
        }
    }
}
