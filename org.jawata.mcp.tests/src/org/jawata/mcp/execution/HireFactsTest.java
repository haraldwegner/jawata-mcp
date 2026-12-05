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
    @DisplayName("28h-bugfixes H15, H24: a hire's facts say whether its session is new, continued, or started from a handover")
    void theFactsSayHowTheSessionStarted() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> handed;
        Map<String, Object> continued;
        Map<String, Object> fresh;
        try (HireRegistry.Registration one = hires.begin("pm", "h15 handed", "", "h15-lead", Optional.empty())) {
            hires.planOpened("plan-h15-handed");
            one.fromHandover(true);
            handed = hires.factsOf("plan-h15-handed").orElseThrow();
        }
        try (HireRegistry.Registration two = hires.begin("pm", "h15 continued", "", "h15-lead", Optional.empty())) {
            hires.planOpened("plan-h15-continued");
            two.continuing(true);
            continued = hires.factsOf("plan-h15-continued").orElseThrow();
        }
        try (HireRegistry.Registration three = hires.begin("pm", "h15 new", "", "h15-lead", Optional.empty())) {
            hires.planOpened("plan-h15-new");
            fresh = hires.factsOf("plan-h15-new").orElseThrow();
        }

        assertAll(
            () -> assertEquals("from a handover", handed.get("session"), "THE CLAIM: a hire started from a handover is not said to be: " + handed),
            () -> assertEquals("continued", continued.get("session"), "CONTROL: a continued hire"),
            () -> assertEquals("new", fresh.get("session"), "CONTROL: a new hire"));
    }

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
    @DisplayName("28h-bugfixes H30: a hire waiting inside a call for its background command or its hire reads waiting, with what it waits on, and working again after")
    void aHireInsideAWaitReadsWaiting() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> during;
        Map<String, Object> after;
        try (HireRegistry.Registration developer = hires.begin("developer", "h30 waiting", "", "h30-waiting-lead", Optional.empty())) {
            hires.planOpened("plan-h30-waiting");
            try (HireRegistry.Busy waiting = hires.waitingOn("plan-h30-waiting", "its background command job-h30")) {
                during = hires.factsOf("plan-h30-waiting").orElseThrow();
            }
            after = hires.factsOf("plan-h30-waiting").orElseThrow();
        }

        assertAll(
            () -> assertEquals("waiting", during.get("state"), "a hire inside a wait reads " + during),
            () -> assertEquals("its background command job-h30", during.get("waitingOn")),
            () -> assertEquals("working", after.get("state"), "CONTROL: the hire did not read working after the wait"),
            () -> assertTrue(!after.containsKey("waitingOn"), "CONTROL: the wait is still named after it ended: " + after));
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
                org.jawata.mcp.models.ToolResponse.success(Map.of("summary", Map.of("total", 4, "passed", 4, "failed", 0))), false);
            TestRuns.shared().record("plan-h3-tests", "run_tests",
                org.jawata.mcp.models.ToolResponse.success(Map.of("summary", Map.of("total", 13, "passed", 12, "failed", 1))), false);
            after = hires.factsOf("plan-h3-tests").orElseThrow();
            TestRuns.shared().take("plan-h3-tests");
            TestRuns.shared().take("plan-h3-someone-else");
        }

        assertAll(
            () -> assertTrue(!before.containsKey("lastTests"), "CONTROL: a hire that ran no tests showed a test run: " + before),
            () -> assertEquals("12 of 13 passed, 1 failed", after.get("lastTests"), "the hire's own run is not in its facts: " + after));
    }

    @Test
    @DisplayName("28h-bugfixes 1b H3 and 1b.2, C1b A4 and A6: the facts carry how many plan steps passed, from the ledger; a working hire that wrote no STEP line in its first minutes shows its kick-off missing, one that wrote one does not")
    void theFactsCarryThePlanStepsPassedAndAMissingKickOff() {
        HireRegistry hires = HireRegistry.shared();
        hires.readStepsWith(planId -> "plan-h3-steps".equals(planId) ? Optional.of(new int[] {1, 3}) : Optional.empty());
        Map<String, Object> silentLater;
        Map<String, Object> silentEarly;
        Map<String, Object> spokenLater;
        try (HireRegistry.Registration silent = hires.begin("developer", "h3 steps", "", "h3-steps-lead", Optional.empty())) {
            hires.planOpened("plan-h3-steps");
            long now = System.currentTimeMillis();
            silentEarly = hires.factsAt("plan-h3-steps", now).orElseThrow();
            silentLater = hires.factsAt("plan-h3-steps", now + HireRegistry.KICK_OFF_MS + 1_000).orElseThrow();
            hires.noteText("STEP: reading the failing test\n");
            spokenLater = hires.factsAt("plan-h3-steps", now + HireRegistry.KICK_OFF_MS + 1_000).orElseThrow();
        } finally {
            hires.readStepsWith(null);
        }

        assertAll(
            () -> assertEquals("1 of 3 passed", silentEarly.get("steps"), "the plan steps passed are not in the facts: " + silentEarly),
            () -> assertTrue(String.valueOf(silentLater.get("kickOff")).startsWith("missing"), "a silent hire past the kick-off time is not shown so: " + silentLater),
            () -> assertTrue(!silentEarly.containsKey("kickOff"), "CONTROL: a hire just started was shown without its kick-off: " + silentEarly),
            () -> assertTrue(!spokenLater.containsKey("kickOff"), "CONTROL: a hire that wrote its STEP line was shown without it: " + spokenLater));
    }

    @Test
    @DisplayName("C1b round 2: a lead's facts say how its last declared check came out while it still works; before any check they say nothing")
    void theFactsSayTheLastCheckResult() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> before;
        Map<String, Object> failed;
        Map<String, Object> passed;
        try (HireRegistry.Registration lead = hires.begin("pm", "h3 checks", "", "h3-checks-main", Optional.empty())) {
            hires.planOpened("plan-h3-checks");
            before = hires.factsOf("plan-h3-checks").orElseThrow();
            hires.noteCheck("plan-h3-checks", 2, 3, "compile_workspace", false, "2 errors");
            failed = hires.factsOf("plan-h3-checks").orElseThrow();
            hires.noteCheck("plan-h3-checks", 2, 3, "compile_workspace", true, "");
            passed = hires.factsOf("plan-h3-checks").orElseThrow();
        }

        assertAll(
            () -> assertTrue(!before.containsKey("lastCheck"), "CONTROL: a lead with no check run showed one: " + before),
            () -> assertEquals("check 2 of 3 (compile_workspace) did not pass: 2 errors", failed.get("lastCheck")),
            () -> assertEquals("check 2 of 3 (compile_workspace) passed", passed.get("lastCheck")));
    }

    @Test
    @DisplayName("28h-bugfixes 1b H4, C1b A5: an agent's words are held to its tests and its plan steps: a contradicted claim is not backed, an agreeing one is backed, words naming nothing checkable are its opinion")
    void aClaimIsHeldToTheStepsAndTestsOrMarkedAnOpinion() {
        HireRegistry.TestCounts red = new HireRegistry.TestCounts(13, 12, 1);
        HireRegistry.TestCounts green = new HireRegistry.TestCounts(13, 13, 0);
        Optional<int[]> oneOfThree = Optional.of(new int[] {1, 3});

        assertAll(
            () -> assertEquals("claim not backed: it says the tests are green; its last run_tests had 1 of 13 failing",
                HireRegistry.claimOf("all tests green", red, Optional.empty())),
            () -> assertEquals("claim not backed: it says all steps are done; the ledger has 1 of 3 passed",
                HireRegistry.claimOf("All steps are done now.", green, oneOfThree)),
            () -> assertEquals("claim not backed: it says step 2 is done; the ledger has 1 of 3 passed",
                HireRegistry.claimOf("Step 2 is done, starting step 3.", null, oneOfThree)),
            () -> assertTrue(HireRegistry.claimOf("the tests are green", green, oneOfThree).startsWith("backed"), "an agreeing claim is not backed"),
            () -> assertTrue(HireRegistry.claimOf("Step 1 is done.", null, oneOfThree).startsWith("backed"), "an agreeing step claim is not backed"),
            () -> assertEquals("opinion: it names nothing the engine can check", HireRegistry.claimOf("Almost done, looks good.", red, oneOfThree)));
    }
}
