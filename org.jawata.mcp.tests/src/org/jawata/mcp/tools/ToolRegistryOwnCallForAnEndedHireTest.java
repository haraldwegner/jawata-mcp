package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.fixtures.ShippedGates;
import org.jawata.mcp.learn.EventTap;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ServerChecks;
import org.jawata.mcp.learn.SessionLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * S9 (C1.1-2 R4-1): a call through {@link ToolRegistry#callTool} by the chat that an ended pm's plan
 * traces back to moves that plan's gate step, and a call by another chat does not.
 */
class ToolRegistryOwnCallForAnEndedHireTest {

    private static final ObjectMapper OM = new ObjectMapper();

    private static JsonNode json(String s) throws Exception {
        return OM.readTree(s);
    }

    /** A gate stand-in that answers with zero errors. */
    private static Tool compileAnsweringClean() {
        return new Tool() {
            @Override public String getName() {
                return "compile_workspace";
            }
            @Override public String getDescription() {
                return "a compile stand-in";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        };
    }

    /** A pm that opened {@code hirePlan} for {@code chatBrain} and has ended: the chat answers for that plan now. */
    private static void anEndedHire(String chatBrain, String chatSession, String hirePlan) throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor(chatBrain, chatSession);
        CountDownLatch registered = new CountDownLatch(1);
        Thread pm = new Thread(() -> {
            try (HireRegistry.Registration running = hires.begin("pm", "ended owner", "", chatBrain, Optional.empty())) {
                hires.planOpened(hirePlan);
                registered.countDown();
            }
        });
        pm.start();
        assertTrue(registered.await(10, TimeUnit.SECONDS), "the pm did not register");
        pm.join(10_000);
        assertTrue(hires.answersForEndedHire(chatBrain, hirePlan), "set-up: the chat must answer for the ended hire's plan");
    }

    @Test
    @DisplayName("a call by the chat an ended pm's plan traces back to moves that plan's gate step from -1 to 0")
    void aCallByTheEndedHiresChatMovesItsPlanStep() throws Exception {
        anEndedHire("principal-s9-chat", "session-s9-chat", "plan-s9-pm");
        PlanLedger plans = new PlanLedger();
        PlanId plan = plans.open(List.of(new GatedStep(0, "compile_workspace", json("{\"projectKey\":\"jawata-mcp\"}"))));
        plans.ownedBy(plan, "plan-s9-pm");
        assertEquals(-1, plans.currentStep(plan).orElse(-9), "before the call the step is open");

        ToolRegistry registry = new ToolRegistry();
        registry.setEventTap(new EventTap(new SessionLedger(), null));
        registry.setServerChecks(new ServerChecks(null, null, ShippedGates.registry(), plans));
        registry.register(compileAnsweringClean());

        registry.callTool("compile_workspace", json("{\"projectKey\":\"jawata-mcp\"}"),
                CallerIdentity.supplied("principal-s9-chat"));

        int step = plans.currentStep(plan).orElse(-99);
        assertEquals(0, step, "the chat the ended pm traces back to moves the gate step to 0");
    }

    @Test
    @DisplayName("a call by another chat leaves the ended pm's plan at step -1")
    void aCallByAnotherChatLeavesThePlanStepOpen() throws Exception {
        anEndedHire("principal-s9-chat", "session-s9-chat", "plan-s9-pm");
        HireRegistry.shared().speaksFor("principal-s9-other", "session-s9-other");
        PlanLedger plans = new PlanLedger();
        PlanId plan = plans.open(List.of(new GatedStep(0, "compile_workspace", json("{\"projectKey\":\"jawata-mcp\"}"))));
        plans.ownedBy(plan, "plan-s9-pm");
        assertEquals(-1, plans.currentStep(plan).orElse(-9), "before the call the step is open");

        ToolRegistry registry = new ToolRegistry();
        registry.setEventTap(new EventTap(new SessionLedger(), null));
        registry.setServerChecks(new ServerChecks(null, null, ShippedGates.registry(), plans));
        registry.register(compileAnsweringClean());

        registry.callTool("compile_workspace", json("{\"projectKey\":\"jawata-mcp\"}"),
                CallerIdentity.supplied("principal-s9-other"));

        int step = plans.currentStep(plan).orElse(-99);
        assertEquals(-1, step, "a chat the ended pm does not trace back to leaves the step open");
    }
}
