package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.function.Supplier;

import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Why a run_tests gate that published no error count did not answer: the reason is read from the
 * run's own summary (the 2b-C slice), so a reader sees whether the run was cancelled, timed out,
 * ended abnormally, or found no test.
 */
class ToolGateRunnerUnansweredReasonTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String PREFIX = "it succeeded but published no error count this runner reads";

    /** A tool that answers the given response, so the runner's branch is reachable. */
    private record FakeGate(String name, Supplier<ToolResponse> answer) implements Tool {

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getDescription() {
            return "a gate fixture";
        }

        @Override
        public Map<String, Object> getInputSchema() {
            return Map.of("type", "object", "properties", Map.of());
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            return answer.get();
        }
    }

    private static ToolRegistry registryWith(Tool... tools) {
        ToolRegistry registry = new ToolRegistry();
        for (Tool tool : tools) {
            registry.register(tool);
        }
        return registry;
    }

    private static GatedStep step(String tool) {
        return new GatedStep(0, tool, JSON.createObjectNode());
    }

    private static ToolResponse data(String json) {
        try {
            return ToolResponse.success(JSON.readValue(json, Map.class));
        } catch (Exception e) {
            throw new IllegalStateException("fixture json is not json: " + json, e);
        }
    }

    private static GateOutcome runWith(String summaryJson) {
        ToolGateRunner runner = new ToolGateRunner(registryWith(
            new FakeGate("run_tests", () -> data("{\"summary\": " + summaryJson + "}"))));
        return runner.run(step("run_tests"));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-C: a run_tests gate whose run was cancelled says so")
    void cancelled() {
        GateOutcome outcome = runWith("{\"total\": 3, \"evidenceFinalized\": false, \"cancelled\": true}");

        assertAll(
            () -> assertTrue(outcome.notAnsweredBecause().endsWith(": the run was cancelled"),
                outcome.notAnsweredBecause()),
            () -> assertTrue(outcome.notAnsweredBecause().startsWith(PREFIX), outcome.notAnsweredBecause()),
            () -> assertFalse(outcome.succeeded()));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-C: a run_tests gate whose run timed out says so")
    void timedOut() {
        GateOutcome outcome = runWith("{\"total\": 3, \"evidenceFinalized\": false, \"timedOut\": true}");

        assertAll(
            () -> assertTrue(outcome.notAnsweredBecause().endsWith(": the run timed out"),
                outcome.notAnsweredBecause()),
            () -> assertTrue(outcome.notAnsweredBecause().startsWith(PREFIX), outcome.notAnsweredBecause()));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-C: a run that ended without finalized evidence and no flag says it ended abnormally")
    void endedAbnormally() {
        GateOutcome outcome = runWith("{\"total\": 3, \"evidenceFinalized\": false}");

        assertAll(
            () -> assertTrue(outcome.notAnsweredBecause().endsWith(": the run ended abnormally"),
                outcome.notAnsweredBecause()),
            () -> assertTrue(outcome.notAnsweredBecause().startsWith(PREFIX), outcome.notAnsweredBecause()));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-C: a run that found no test says so")
    void foundNoTest() {
        GateOutcome outcome = runWith("{\"total\": 0, \"evidenceFinalized\": true}");

        assertAll(
            () -> assertTrue(outcome.notAnsweredBecause().endsWith(": the run found no test"),
                outcome.notAnsweredBecause()),
            () -> assertTrue(outcome.notAnsweredBecause().startsWith(PREFIX), outcome.notAnsweredBecause()));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-C: a gate answer with no summary at all says the reason is unknown")
    void unknownWhenNoneStated() {
        ToolGateRunner runner = new ToolGateRunner(registryWith(
            new FakeGate("run_tests", () -> data("{\"operation\": \"something_else\"}"))));

        GateOutcome outcome = runner.run(step("run_tests"));

        assertAll(
            () -> assertTrue(outcome.notAnsweredBecause().endsWith(": the reason is unknown"),
                outcome.notAnsweredBecause()),
            () -> assertTrue(outcome.notAnsweredBecause().startsWith(PREFIX), outcome.notAnsweredBecause()));
    }
}
