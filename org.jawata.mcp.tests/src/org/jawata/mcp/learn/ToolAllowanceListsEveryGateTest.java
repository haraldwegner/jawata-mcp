package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2b_r B2 (architect F1 of checkpoint C2b): which tools a hired session may use is ONE answer, owned by the plan's allowance and asked by
 * every reader. At the NAME level the allowance lists the seat's tools and the gate of EVERY step of the plan; the call-time check is narrower and
 * lets through only the seat's tools and the gate of the step being worked, so nothing is widened at the call.
 */
class ToolAllowanceListsEveryGateTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private H2ExperienceStore store;
    private PlanLedger plans;
    private ServerChecks checks;

    @BeforeEach
    void setUp() {
        store = H2ExperienceStore.openMemory();
        plans = new PlanLedger();
        checks = new ServerChecks(new LearnerEventStore(store), (summary, details) -> { },
            org.jawata.mcp.fixtures.ShippedGates.registry(), plans);
    }

    @AfterEach
    void tearDown() throws Exception {
        store.close();
    }

    /** A plan whose three steps gate compile_workspace, run_tests and get_diagnostics in order, hired with a seat that lists only files. */
    private PlanId threeGatesAndFiles() {
        List<GatedStep> steps = new ArrayList<>();
        int at = 0;
        for (String gate : List.of("compile_workspace", "run_tests", "get_diagnostics")) {
            steps.add(new GatedStep(at++, gate, JSON.createObjectNode()));
        }
        PlanId plan = plans.open(steps);
        plans.allowTools(plan, List.of("files"));
        return plan;
    }

    @Test
    @DisplayName("while the plan is at its first step, the tools/list of its session holds the seat's tool and the gate of EVERY step, and not a tool that is neither")
    void theToolListHoldsEveryGateOfThePlan() {
        CallerIdentity hired = CallerIdentity.supplied(threeGatesAndFiles().value());

        assertAll(
            () -> assertTrue(checks.mayList(hired, "files"), "the seat's own tool was left out of the list"),
            () -> assertTrue(checks.mayList(hired, "compile_workspace"), "the gate of the step being worked was left out of the list"),
            () -> assertTrue(checks.mayList(hired, "run_tests"), "THE CLAIM: the gate of the second step was left out of the list"),
            () -> assertTrue(checks.mayList(hired, "get_diagnostics"), "THE CLAIM: the gate of the third step was left out of the list"),
            () -> assertFalse(checks.mayList(hired, "hire"), "CONTROL: a tool that is neither the seat's nor a gate was listed"));
    }

    @Test
    @DisplayName("the allowance itself says the same at the name level: it lists the seat's tool and every gate, and nothing else")
    void theAllowanceListsEveryGateOfThePlan() {
        PlanLedger.ToolAllowance allowance = plans.allowance(threeGatesAndFiles().value()).orElseThrow();

        assertAll(
            () -> assertTrue(allowance.lists("files"), "the seat's own tool is not listed"),
            () -> assertTrue(allowance.lists("compile_workspace"), "the gate of the step being worked is not listed"),
            () -> assertTrue(allowance.lists("run_tests"), "THE CLAIM: the gate of the second step is not listed"),
            () -> assertTrue(allowance.lists("get_diagnostics"), "THE CLAIM: the gate of the third step is not listed"),
            () -> assertFalse(allowance.lists("hire"), "CONTROL: a tool that is neither the seat's nor a gate is listed"));
    }

    @Test
    @DisplayName("the allowance lets the gate of the current step through only with the arguments the step declared, and a plan whose steps have all passed lists no gate")
    void theCurrentGateIsPermittedOnlyAsDeclaredAndAFinishedPlanListsNone() {
        com.fasterxml.jackson.databind.node.ObjectNode declared = JSON.createObjectNode().put("projectKey", "mine");
        PlanId plan = plans.open(List.of(new GatedStep(0, "compile_workspace", declared)));
        plans.allowTools(plan, List.of("files"));
        PlanLedger.ToolAllowance before = plans.allowance(plan.value()).orElseThrow();

        assertAll(
            () -> assertTrue(before.permits("compile_workspace", declared), "the gate as declared was refused"),
            () -> assertFalse(before.permits("compile_workspace", JSON.createObjectNode().put("projectKey", "another")),
                "the gate with other arguments than declared was let through"),
            () -> assertTrue(before.permits("files", JSON.createObjectNode()), "CONTROL: the seat's tool was refused"));

        plans.advanceIfGatePassed(plan, new org.jawata.mcp.step.GateOutcome("compile_workspace", declared, 0, true));
        PlanLedger.ToolAllowance after = plans.allowance(plan.value()).orElseThrow();

        assertAll(
            () -> assertFalse(after.lists("compile_workspace"), "a plan whose only step has passed still lists its gate"),
            () -> assertTrue(after.gate().isEmpty(), "a plan whose only step has passed still names a current gate"),
            () -> assertTrue(after.lists("files"), "CONTROL: the seat's tool is no longer listed"));
    }

    @Test
    @DisplayName("NOTHING IS WIDENED AT THE CALL: at the first step the call to the second step's gate is still refused, and the first gate and the seat's tool go through")
    void theCallCheckStillRefusesAGateNotYetReached() {
        PlanId plan = threeGatesAndFiles();
        CallerIdentity hired = CallerIdentity.supplied(plan.value());

        assertAll(
            () -> assertNull(checks.acceptance(hired, "files", JSON.createObjectNode(), new SessionLedger()), "CONTROL: the seat's tool was refused"),
            () -> assertNull(checks.acceptance(hired, "compile_workspace", JSON.createObjectNode(), new SessionLedger()), "CONTROL: the gate being worked was refused"),
            () -> assertNotNull(checks.acceptance(hired, "run_tests", JSON.createObjectNode(), new SessionLedger()), "the gate of a step not reached yet was let through at the call"),
            () -> assertNotNull(checks.acceptance(hired, "get_diagnostics", JSON.createObjectNode(), new SessionLedger()), "the gate of a step not reached yet was let through at the call"));
    }
}
