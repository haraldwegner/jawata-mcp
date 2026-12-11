package org.jawata.mcp.protocol;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.PrincipalGrant;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ServerChecks;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2b_1, M7: the engine answers a hired session's {@code tools/list} with the tools its role lists and the gate of its step, and
 * nothing else, so an agent that needs three tools is not sent the descriptions of fifty. The call-time refusal stays (its own tests name it);
 * a caller with no list of its own, and main, are sent what they were sent before.
 */
class AHiredSessionsToolListHoldsOnlyItsRolesToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MAINS_KEY = "main-key-of-the-tools-list-test";

    private H2ExperienceStore store;
    private PlanLedger plans;
    private McpProtocolHandler handler;

    /** The engine's tool descriptions, as far as the list reads them: a name each. */
    private static final class Published implements ToolCalls {
        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
            throw new UnsupportedOperationException("the list test calls no tool");
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            List<Map<String, Object>> definitions = new ArrayList<>();
            for (String name : List.of("a", "b", "g", "h", "x", "y", "shell")) {
                Map<String, Object> definition = new LinkedHashMap<>();
                definition.put("name", name);
                definition.put("description", "the tool " + name);
                definitions.add(definition);
            }
            return definitions;
        }
    }

    @BeforeEach
    void setUp() {
        store = H2ExperienceStore.openMemory();
        plans = new PlanLedger();
        ServerChecks checks = new ServerChecks(new LearnerEventStore(store), (summary, details) -> { },
            org.jawata.mcp.fixtures.ShippedGates.registry(), plans);
        handler = new McpProtocolHandler(new Published());
        handler.setToolListChecks(checks);
    }

    @AfterEach
    void tearDown() throws Exception {
        PrincipalGrant.remove(MAINS_KEY);
        store.close();
    }

    /** A plan whose steps gate the named tools in order, hired with a seat that lists {@code listed}. */
    private PlanId hiredAs(List<String> listed, String... gates) {
        List<GatedStep> steps = new ArrayList<>();
        for (int i = 0; i < gates.length; i++) {
            steps.add(new GatedStep(i, gates[i], JSON.createObjectNode()));
        }
        PlanId plan = plans.open(steps);
        plans.allowTools(plan, listed);
        return plan;
    }

    private Set<String> listedFor(String callerId) throws Exception {
        JsonNode answer = JSON.readTree(handler.processMessage(
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}", CallerIdentity.supplied(callerId)));
        Set<String> names = new LinkedHashSet<>();
        answer.get("result").get("tools").forEach(tool -> names.add(tool.get("name").asText()));
        return names;
    }

    @Test
    @DisplayName("a hired session whose plan allows a and b and gates g is sent a tools/list of exactly a, b and g")
    void aHiredSessionIsSentItsRolesToolsAndItsGateOnly() throws Exception {
        PlanId hired = hiredAs(List.of("a", "b"), "g");

        assertEquals(Set.of("a", "b", "g"), listedFor(hired.value()));
    }

    @Test
    @DisplayName("the gate in the list follows the plan: once its step passes, the next step's gate is listed and the passed one is not")
    void theListedGateFollowsThePlan() throws Exception {
        PlanId hired = hiredAs(List.of("a"), "g", "h");
        plans.advanceIfGatePassed(hired, new GateOutcome("g", JSON.createObjectNode(), 0, true));

        assertEquals(Set.of("a", "h"), listedFor(hired.value()));
    }

    @Test
    @DisplayName("a caller with no allowance is sent the full list: a person's client, a plan given no list, and a plan that has ended")
    void aCallerWithNoAllowanceIsSentEverything() throws Exception {
        PlanId noList = plans.open(List.of(new GatedStep(0, "g", JSON.createObjectNode())));
        PlanId ended = hiredAs(List.of("a"), "g");
        plans.close(ended);
        Set<String> everything = Set.of("a", "b", "g", "h", "x", "y", "shell");

        assertAll(
            () -> assertEquals(everything, listedFor("a-persons-client"), "a person's client was narrowed"),
            () -> assertEquals(everything, listedFor(noList.value()), "a plan given no list narrowed its session"),
            () -> assertEquals(everything, listedFor(ended.value()), "a plan that has ended still narrows"),
            () -> assertEquals(Set.of("a", "g"), listedFor(hiredAs(List.of("a"), "g").value()),
                "CONTROL: a plan with a list was not narrowed while the others were open"));
    }

    @Test
    @DisplayName("main's list still follows its switch: with autocontinue on the shell is left out and the rest is sent")
    void mainsListStillFollowsItsSwitch() throws Exception {
        PrincipalGrant.set(MAINS_KEY, org.jawata.mcp.execution.Mode.TEAM);

        Set<String> listed = listedFor(MAINS_KEY);

        assertAll(
            () -> assertFalse(listed.contains("shell"), "main's switch is on and the shell was still listed"),
            () -> assertTrue(listed.containsAll(Set.of("a", "b", "g", "h", "x", "y")), "main's list was narrowed beyond its switch: " + listed));
    }
}
