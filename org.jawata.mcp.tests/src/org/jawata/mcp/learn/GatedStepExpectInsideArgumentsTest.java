package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.ToolGateRunner;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * A gate step's expected count is read from the step's own expect field. A count that arrives inside the
 * step's arguments object must give the same verdict, and the step must not keep it inside its arguments.
 * The controls are the shapes that must not move: a step with its own field, a non-object expect, and no expect.
 */
class GatedStepExpectInsideArgumentsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A tool registry that answers every call with the same data. */
    private static ToolCalls answering(Map<String, Object> data) {
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return ToolResponse.success(data);
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    private static GateOutcome runAgainst(Map<String, Object> answer, GatedStep step) {
        return new ToolGateRunner(answering(answer)).run(step);
    }

    private static Map<String, Object> searchAnswering(int count) {
        return Map.of("matches", java.util.Collections.nCopies(count, Map.of("path", "note.md", "line", 1, "text", "alpha")), "truncated", false);
    }

    private static Map<String, Object> diffAnswering(String output) {
        return Map.of("output", output, "truncated", false);
    }

    private static ObjectNode searchArguments() {
        return JSON.createObjectNode().put("action", "search").put("pattern", "alpha");
    }

    private static ObjectNode withExpectInside(ObjectNode arguments, JsonNode expect) {
        ObjectNode copy = arguments.deepCopy();
        copy.set("expect", expect);
        return copy;
    }

    private static void assertSameSearchOutcome(int found, String stated) throws Exception {
        JsonNode expect = JSON.readTree(stated);
        GateOutcome field = runAgainst(searchAnswering(found), new GatedStep(0, "files", searchArguments(), expect));
        GateOutcome inside = runAgainst(searchAnswering(found), new GatedStep(0, "files", withExpectInside(searchArguments(), expect), null));
        assertAll(
            () -> assertEquals(field.errorCount(), inside.errorCount(),
                "found " + found + ", stated " + stated + ": the inside shape gave " + inside + " and the field shape gave " + field),
            () -> assertEquals(field.succeeded(), inside.succeeded(),
                "found " + found + ", stated " + stated + ": the inside shape succeeded differently from the field shape"));
    }

    private static void assertSameDiffOutcome(String output, String stated) throws Exception {
        JsonNode expect = JSON.readTree(stated);
        ObjectNode lookup = JSON.createObjectNode().put("kind", "git_diff");
        GateOutcome field = runAgainst(diffAnswering(output), new GatedStep(0, "lookup", lookup.deepCopy(), expect));
        GateOutcome inside = runAgainst(diffAnswering(output), new GatedStep(0, "lookup", withExpectInside(lookup, expect), null));
        assertAll(
            () -> assertEquals(field.errorCount(), inside.errorCount(),
                "output " + output.length() + " chars, stated " + stated + ": the inside shape gave " + inside + " and the field shape gave " + field),
            () -> assertEquals(field.succeeded(), inside.succeeded(),
                "output " + output.length() + " chars, stated " + stated + ": the inside shape succeeded differently from the field shape"));
    }

    @Test
    @DisplayName("GS-1: a files search stating matches 0 or 2 gets the same outcome whether the count is the step's field or inside its arguments, over an answer of 0 or of 2 matches")
    void gs1SameSearchOutcomeForAStatedCountInEitherPlace() throws Exception {
        assertAll(
            () -> assertSameSearchOutcome(0, "{\"matches\":0}"),
            () -> assertSameSearchOutcome(2, "{\"matches\":0}"),
            () -> assertSameSearchOutcome(0, "{\"matches\":2}"),
            () -> assertSameSearchOutcome(2, "{\"matches\":2}"));
    }

    @Test
    @DisplayName("GS-2: a git_diff lookup stating changed true or false gets the same outcome whether the count is the step's field or inside its arguments, over a diff with text or an empty one")
    void gs2SameDiffOutcomeForAStatedChangeInEitherPlace() throws Exception {
        assertAll(
            () -> assertSameDiffOutcome("diff --git a/x b/x\n+a line\n", "{\"changed\":true}"),
            () -> assertSameDiffOutcome("", "{\"changed\":true}"),
            () -> assertSameDiffOutcome("diff --git a/x b/x\n+a line\n", "{\"changed\":false}"),
            () -> assertSameDiffOutcome("", "{\"changed\":false}"));
    }

    @Test
    @DisplayName("GS-3: a step given its expect inside its arguments keeps no expect key in its arguments, holds the object as its expect, and leaves the node it was given unchanged")
    void gs3ExpectMovesOutOfTheArgumentsAndTheNodeIsNotMutated() throws Exception {
        ObjectNode arguments = withExpectInside(searchArguments(), JSON.readTree("{\"matches\":0}"));

        GatedStep step = new GatedStep(0, "files", arguments, null);

        assertAll(
            () -> assertTrue(!step.gateArguments().has("expect"), "the step keeps the expect key in its arguments: " + step.gateArguments()),
            () -> assertEquals(JSON.readTree("{\"matches\":0}"), step.expect(), "the step does not hold the expect object it was given inside its arguments"),
            () -> assertTrue(arguments.has("expect"), "the node passed in was mutated: " + arguments));
    }

    @Test
    @DisplayName("GS-4: a step with its own expect field and an expect object inside its arguments keeps the field's value, and its arguments keep the expect key")
    void gs4AStepsOwnFieldWinsAndItsArgumentsAreUntouched() throws Exception {
        ObjectNode arguments = withExpectInside(searchArguments(), JSON.readTree("{\"matches\":2}"));

        GatedStep step = new GatedStep(0, "files", arguments, JSON.readTree("{\"matches\":0}"));

        assertAll(
            () -> assertEquals(JSON.readTree("{\"matches\":0}"), step.expect(), "the step's own expect field was replaced"),
            () -> assertTrue(step.gateArguments().has("expect"), "the arguments lost their expect key: " + step.gateArguments()));
    }

    @Test
    @DisplayName("GS-5: a non-object expect inside the arguments stays in the arguments, and the step's expect stays empty")
    void gs5ANonObjectExpectInsideTheArgumentsIsLeftAlone() {
        ObjectNode arguments = searchArguments().put("expect", "0");

        GatedStep step = new GatedStep(0, "files", arguments, null);

        assertAll(
            () -> assertTrue(step.gateArguments().has("expect"), "a string expect was taken out of the arguments: " + step.gateArguments()),
            () -> assertNull(step.expect(), "a string expect became the step's expect"));
    }

    @Test
    @DisplayName("GS-6: a step with no expect anywhere keeps its expect empty and its arguments equal to the ones it was given")
    void gs6AStepWithNoExpectAnywhereIsUnchanged() {
        ObjectNode arguments = searchArguments();

        GatedStep step = new GatedStep(0, "files", arguments);

        assertAll(
            () -> assertNull(step.expect(), "a step with no expect anywhere holds an expect"),
            () -> assertEquals(arguments, step.gateArguments(), "the arguments of a step with no expect changed"));
    }
}
