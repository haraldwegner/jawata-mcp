package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h-bugfixes, Phase 1b H3: what the engine knows of a running hire comes from what ran, so a person can see what a hire is doing without
 * asking it. The current call is the last call the hire's brain made, with what it targets; the hire's own last sentence is the last sentence its
 * brain wrote, in its own words. Neither is written by any agent for the purpose.
 */
class HireFactsTest {

    @Test
    @DisplayName("28h-bugfixes 1b H3: the facts of a running hire carry its current call and its own last sentence; a plan no hire holds has none")
    void theFactsCarryTheCurrentCallAndTheOwnLastSentence() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> facts;
        Map<String, Object> beforeAnything;
        try (HireRegistry.Registration developer = hires.begin("developer", "h3 facts", "", "h3-facts-lead", Optional.empty())) {
            hires.planOpened("plan-h3-facts");
            beforeAnything = hires.factsOf("plan-h3-facts").orElseThrow();
            hires.noteText("I read the failing test first.\nRed as expected; ");
            hires.noteText("now the fix in HireTool.");
            hires.noteToolCall("compile_workspace");
            hires.noteToolCall("run_tests LeadLoopTest");
            facts = hires.factsOf("plan-h3-facts").orElseThrow();
        }

        assertAll(
            () -> assertEquals("run_tests LeadLoopTest", facts.get("currentCall"), "the current call is not the last one made: " + facts),
            () -> assertTrue(facts.get("currentCallSeconds") instanceof Number, "the current call came without how long: " + facts),
            () -> assertEquals("Red as expected; now the fix in HireTool.", facts.get("lastSaid"), "the own last sentence is not the last one written: " + facts),
            () -> assertEquals("working", facts.get("state")),
            () -> assertTrue(!beforeAnything.containsKey("currentCall") && !beforeAnything.containsKey("lastSaid"),
                "CONTROL: a hire that made no call and wrote nothing showed one: " + beforeAnything),
            () -> assertEquals(Optional.empty(), hires.factsOf("plan-h3-nobody"), "CONTROL: facts for a plan no hire holds"));
    }

    @Test
    @DisplayName("28h-bugfixes 1b H3: the counts of a hire's run_tests answer, as the engine keeps every test run, reach that hire's facts; another caller's run does not")
    void aRunTestsAnswerReachesTheHiresFacts() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> before;
        Map<String, Object> after;
        try (HireRegistry.Registration developer = hires.begin("developer", "h3 test facts", "", "h3-tests-lead", Optional.empty())) {
            hires.planOpened("plan-h3-tests");
            before = hires.factsOf("plan-h3-tests").orElseThrow();
            TestRuns.shared().record("plan-h3-someone-else", "run_tests",
                org.jawata.mcp.models.ToolResponse.success(Map.of("summary", Map.of("total", 4, "passed", 4, "failed", 0))));
            TestRuns.shared().record("plan-h3-tests", "run_tests",
                org.jawata.mcp.models.ToolResponse.success(Map.of("summary", Map.of("total", 13, "passed", 12, "failed", 1))));
            after = hires.factsOf("plan-h3-tests").orElseThrow();
            TestRuns.shared().take("plan-h3-tests");
            TestRuns.shared().take("plan-h3-someone-else");
        }

        assertAll(
            () -> assertTrue(!before.containsKey("lastTests"), "CONTROL: a hire that ran no tests showed a test run: " + before),
            () -> assertEquals("12 of 13 passed, 1 failed", after.get("lastTests"), "the hire's own run is not in its facts: " + after));
    }
}
