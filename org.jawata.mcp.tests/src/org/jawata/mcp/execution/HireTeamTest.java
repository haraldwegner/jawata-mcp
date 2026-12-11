package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h-bugfixes, Phase 1b H5: the Agent Control panel builds its cards from the hires the engine holds as running under the chat, so a
 * hire that runs is never missing from it for want of an event the panel missed (his words: "Greta, running at the stop, was on no card").
 */
class HireTeamTest {

    /** A hire running on a thread of its own until {@code end}, under this lead, with its plan open. */
    private static Thread running(String leadId, String planId, String seat, CountDownLatch end, List<Thread> started) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin(seat, "h5 " + planId, "h5 task of " + planId, leadId, Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                HireRegistry.shared().noteToolCall("search_symbols HireRegistry");
                HireRegistry.shared().noteToolCall("run_tests LeadLoopTest");
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        started.add(thread);
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the hire did not register");
        return thread;
    }

    @Test
    @DisplayName("28h-bugfixes 1b H5: the panel's list is the engine's: three hires running under one chat, one under another, are listed with their lead, facts, calls and jawata answers; another chat's list holds none of them")
    void theTeamOfAChatIsEveryHireRunningUnderIt() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor("h5-principal-key", "h5-chat");
        CountDownLatch end = new CountDownLatch(1);
        List<Thread> started = new ArrayList<>();
        List<Map<String, Object>> team;
        List<Map<String, Object>> otherChat;
        try {
            running("h5-principal-key", "plan-h5-pm", "pm", end, started);
            running("h5-principal-key", "plan-h5-tester", "test-manager", end, started);
            running("plan-h5-pm", "plan-h5-developer", "developer", end, started);
            hires.noteAnswer("plan-h5-developer", "run_tests", new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("scope", "LeadLoopTest"), ToolResponse.success(Map.of("summary", Map.of("total", 3, "passed", 3, "failed", 0))));
            hires.noteAnswer("plan-h5-nobody", "run_tests", null, ToolResponse.success(Map.of("ok", true)));
            team = hires.teamOf("h5-chat");
            otherChat = hires.teamOf("h5-another-chat");
        } finally {
            end.countDown();
            for (Thread thread : started) {
                thread.join(5_000);
            }
        }

        Map<String, Object> developer = team.stream().filter(row -> "plan-h5-developer".equals(row.get("planId"))).findFirst().orElse(Map.of());
        assertAll(
            () -> assertEquals(List.of("plan-h5-pm", "plan-h5-tester", "plan-h5-developer"), team.stream().map(row -> row.get("planId")).toList(),
                "the chat's list is not every hire running under it: " + team),
            () -> assertTrue(team.stream().allMatch(row -> row.get("name") instanceof String name && !name.isEmpty()), "a running hire came without a name: " + team),
            () -> assertEquals("plan-h5-pm", developer.get("parentPlanId"), "the developer's lead: " + developer),
            () -> assertEquals("", team.get(0).get("parentPlanId"), "a hire of the principal has no hire above it: " + team.get(0)),
            () -> assertTrue(developer.get("facts") instanceof Map<?, ?> facts && "working".equals(facts.get("state")), "the facts: " + developer),
            () -> assertEquals(List.of("search_symbols HireRegistry", "run_tests LeadLoopTest"), developer.get("calls"), "the calls: " + developer),
            () -> assertTrue(String.valueOf(developer.get("answers")).contains("callIndex=1"), "the run_tests answer is not tied to the run_tests call: " + developer),
            () -> assertTrue(developer.get("answers") instanceof List<?> answers && answers.size() == 1
                && String.valueOf(answers).contains("run_tests") && String.valueOf(answers).contains("\"failed\":0"), "the jawata answers: " + developer),
            () -> assertTrue(String.valueOf(developer.get("answers")).contains("{\"scope\":\"LeadLoopTest\"}"), "a jawata answer came without its call's input: " + developer),
            () -> assertEquals("h5 plan-h5-developer", developer.get("brief"), "the row lost the hire's brief: " + developer),
            () -> assertEquals(List.of(), otherChat, "CONTROL: another chat was shown this chat's hires"));
    }

    @Test
    @DisplayName("28h-bugfixes 1b H1, C1b A1: a hire that ended stays listed, its report not yet read, while the report waits in its lead's inbox; once its lead read it, it is listed as ended with how it ended")
    void anEndedHireStaysListedUntilItsLeadReadItsReport() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor("h1-principal-key", "h1-chat");
        List<Map<String, Object>> beforeRead;
        List<Map<String, Object>> afterRead;
        List<Map<String, Object>> endedAfterRead;
        try (HireRegistry.Registration lead = hires.begin("pm", "h1 a lead reads late", "", "h1-principal-key", Optional.empty())) {
            hires.planOpened("plan-h1-lead");
            HireRegistry.Inbox inbox = hires.inboxFor("plan-h1-lead");
            Thread hire = new Thread(() -> {
                hires.nextHireIsBackground();
                try (HireRegistry.Registration developer = hires.begin("developer", "h1 a report waits", "", "plan-h1-lead", Optional.empty())) {
                    hires.planOpened("plan-h1-developer");
                }
                hires.record("developer", "h1 a report waits",
                    new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("plan", "plan-h1-developer").put("name", "Joe").put("cleanExit", true).put("answer", "done"));
            });
            hire.start();
            hire.join(5_000);
            beforeRead = hires.teamOf("h1-chat");
            List<HireRegistry.Event> reports = inbox.await(2_000);
            inbox.delivered(reports);
            afterRead = hires.teamOf("h1-chat");
            endedAfterRead = hires.endedOf("h1-chat");
            inbox.close();
        }

        Map<String, Object> unreadRow = beforeRead.stream().filter(row -> "plan-h1-developer".equals(row.get("planId"))).findFirst().orElse(Map.of());
        assertAll(
            () -> assertTrue(unreadRow.get("facts") instanceof Map<?, ?> facts && "ended, report not yet read".equals(facts.get("state")),
                "THE CLAIM: a hire whose report its lead has not read left the list: " + beforeRead),
            () -> assertTrue(afterRead.stream().noneMatch(row -> "plan-h1-developer".equals(row.get("planId"))), "a hire whose report was read is still listed as unread: " + afterRead),
            () -> assertTrue(endedAfterRead.stream().anyMatch(row -> "plan-h1-developer".equals(row.get("planId")) && "done".equals(row.get("state"))),
                "the ended hire is not listed with how it ended: " + endedAfterRead));
    }

    @Test
    @DisplayName("C1b suite: a background hire whose run ended and whose report is not yet kept is not stopped for silence; it is not silent, it has ended")
    void aHireWhoseRunEndedIsNotStoppedForSilence() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        Thread hire = new Thread(() -> {
            hires.nextHireIsBackground();
            try (HireRegistry.Registration developer = hires.begin("developer", "c1b ended not silent", "", "c1b-silence-lead", Optional.empty())) {
                hires.planOpened("plan-c1b-ended");
            }
        });
        hire.start();
        hire.join(5_000);
        List<String> stopped;
        try {
            stopped = hires.stopStalled(0);
        } finally {
            // its report is kept now, which lets it go, so nothing of this test stays registered
            hires.record("developer", "c1b ended not silent",
                new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("plan", "plan-c1b-ended").put("name", "x").put("cleanExit", true).put("answer", "done"));
        }

        String label = hires.labelOf("plan-c1b-ended");
        assertTrue(!label.equals("plan-c1b-ended") && !stopped.contains(label), "THE CLAIM: an ended hire was stopped for silence: " + label + " in " + stopped);
    }

    @Test
    @DisplayName("C1b round 2: an answer is tied to the oldest call of its tool that has none, so a call still running never shows an earlier call's answer")
    void anAnswerIsTiedToItsOwnCallAndNeverToOneStillRunning() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor("h5-pair-key", "h5-pair-chat");
        CountDownLatch called = new CountDownLatch(1);
        CountDownLatch end = new CountDownLatch(1);
        Thread hire = new Thread(() -> {
            try (HireRegistry.Registration developer = hires.begin("developer", "h5 pairing", "", "h5-pair-key", Optional.empty())) {
                hires.planOpened("plan-h5-pair");
                hires.noteToolCall("run_tests FirstTest");
                hires.noteToolCall("search_symbols Foo");
                hires.noteToolCall("run_tests SecondTest");
                called.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        hire.setDaemon(true);
        hire.start();
        List<Map<String, Object>> afterOne;
        List<Map<String, Object>> afterTwo;
        try {
            assertTrue(called.await(5, TimeUnit.SECONDS), "the hire made no calls");
            hires.noteAnswer("plan-h5-pair", "run_tests", null, ToolResponse.success(Map.of("first", true)));
            afterOne = hires.teamOf("h5-pair-chat");
            hires.noteAnswer("plan-h5-pair", "run_tests", null, ToolResponse.success(Map.of("second", true)));
            afterTwo = hires.teamOf("h5-pair-chat");
        } finally {
            end.countDown();
            hire.join(5_000);
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> one = (List<Map<String, Object>>) afterOne.get(0).get("answers");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> two = (List<Map<String, Object>>) afterTwo.get(0).get("answers");
        assertAll(
            () -> assertEquals(1, one.size(), "after one answer: " + one),
            () -> assertEquals(0, one.get(0).get("callIndex"), "THE CLAIM: the first answer is not tied to the first run_tests call: " + one),
            () -> assertTrue(String.valueOf(one.get(0).get("answer")).contains("first")),
            () -> assertEquals(2, two.get(1).get("callIndex"), "the second answer is not tied to the second run_tests call: " + two),
            () -> assertTrue(String.valueOf(two.get(1).get("answer")).contains("second")));
    }

    @Test
    @DisplayName("28h-bugfixes 1b H1, C1b A2: a hire whose run ended with no report kept is given one by the engine that says why, and is listed as failed")
    void aHireThatEndsWithNoReportGetsOneFromTheEngine() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor("h1-principal-key-2", "h1-chat-2");
        Thread hire = new Thread(() -> {
            hires.nextHireIsBackground();
            try (HireRegistry.Registration developer = hires.begin("developer", "h1 no report", "", "h1-principal-key-2", Optional.empty())) {
                hires.planOpened("plan-h1-no-report");
            }
            hires.releaseUnrecorded("the engine failed while it ran the hire: boom");
        });
        hire.start();
        hire.join(5_000);

        Optional<com.fasterxml.jackson.databind.JsonNode> report = hires.answerOfPlan("plan-h1-no-report");
        assertAll(
            () -> assertTrue(report.isPresent(), "THE CLAIM: a hire that ended with no report has none"),
            () -> assertTrue(report.map(r -> r.path("error").asText()).orElse("").contains("boom"), "the engine's report does not say why: " + report),
            () -> assertTrue(hires.endedOf("h1-chat-2").stream().anyMatch(row -> "plan-h1-no-report".equals(row.get("planId")) && "failed".equals(row.get("state"))),
                "the hire is not listed as failed: " + hires.endedOf("h1-chat-2")),
            () -> assertTrue(!hires.isRunningPlan("plan-h1-no-report"), "the hire still counts as running"));
    }

    /** 28hb-230: a hire that runs under this lead until {@code end}, its brain having reported this cost so far. */
    private static void runningWithCost(String leadId, String planId, double cost, CountDownLatch end, List<Thread> started) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "r230 " + planId, "", leadId, Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                HireRegistry.shared().noteUsage(java.util.OptionalLong.of(1000), java.util.OptionalDouble.of(cost));
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        started.add(thread);
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the hire did not register");
    }

    /** 28hb-230: a hire that ran under this lead and ended, its answer kept with this cost, as a successor of {@code fixes} when that is not empty. */
    private static void endedWithCost(String leadId, String planId, double cost, String fixes) throws InterruptedException {
        Thread thread = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "r230 " + planId, "", leadId, Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
            }
            com.fasterxml.jackson.databind.node.ObjectNode answer = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
                .put("plan", planId).put("name", "r230").put("costUsd", cost);
            if (!fixes.isEmpty()) {
                answer.put("fixes", fixes).put("attempt", 2);
            }
            HireRegistry.shared().record("developer", "r230 " + planId, answer);
        });
        thread.start();
        thread.join(5_000);
    }

    private static void letEnd(CountDownLatch end, List<Thread> started) throws InterruptedException {
        end.countDown();
        for (Thread thread : started) {
            thread.join(5_000);
        }
    }

    @Test
    @DisplayName("28hb-230 (1): a lead's hires below are every hire under it at any depth, and its cost their sum; the lead's figure is never smaller than its hire's own cost plus what is below that hire")
    void aLeadsFigureBelowIsEveryHireBelowItAtAnyDepth() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        List<Thread> started = new ArrayList<>();
        Optional<HireTotals> lead;
        Optional<HireTotals> hire;
        try {
            runningWithCost("r230a-key", "plan-r230a-lead", 1.0, end, started);
            runningWithCost("plan-r230a-lead", "plan-r230a-h", 5.0, end, started);
            endedWithCost("plan-r230a-h", "plan-r230a-h1", 2.0, "");
            endedWithCost("plan-r230a-h", "plan-r230a-h2", 3.0, "");
            lead = hires.rolledUpUnder("plan-r230a-lead");
            hire = hires.rolledUpUnder("plan-r230a-h");
        } finally {
            letEnd(end, started);
        }

        assertAll(
            () -> assertEquals(3, lead.map(HireTotals::hires).orElse(0), "the hires below the lead (the hire and its two): " + lead),
            () -> assertEquals(10.0, lead.map(HireTotals::costUsd).orElse(0.0), 1e-9, "the cost below the lead: " + lead),
            () -> assertEquals(2, hire.map(HireTotals::hires).orElse(0), "the hires below the hire: " + hire),
            () -> assertEquals(5.0, hire.map(HireTotals::costUsd).orElse(0.0), 1e-9, "the cost below the hire: " + hire),
            () -> assertTrue(lead.map(HireTotals::costUsd).orElse(0.0) >= hire.map(HireTotals::costUsd).orElse(0.0) + 5.0,
                "the lead's figure is smaller than its hire's cost plus what is below it: " + lead + " against " + hire));
    }

    @Test
    @DisplayName("28hb-230 (1b): a running hire two levels below a lead, and what ended under it, are in the lead's figure, not only its direct hires")
    void aRunningHireTwoLevelsBelowIsInTheLeadsFigure() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        List<Thread> started = new ArrayList<>();
        Optional<HireTotals> lead;
        Optional<HireTotals> middle;
        try {
            runningWithCost("r230f-key", "plan-r230f-lead", 1.0, end, started);
            runningWithCost("plan-r230f-lead", "plan-r230f-h", 5.0, end, started);
            runningWithCost("plan-r230f-h", "plan-r230f-g", 4.0, end, started);
            endedWithCost("plan-r230f-g", "plan-r230f-g1", 2.0, "");
            lead = hires.rolledUpUnder("plan-r230f-lead");
            middle = hires.rolledUpUnder("plan-r230f-h");
        } finally {
            letEnd(end, started);
        }

        assertAll(
            () -> assertEquals(3, lead.map(HireTotals::hires).orElse(0), "the hire, its running hire and the one ended under that: " + lead),
            () -> assertEquals(11.0, lead.map(HireTotals::costUsd).orElse(0.0), 1e-9, "the cost below the lead: " + lead),
            () -> assertEquals(2, middle.map(HireTotals::hires).orElse(0), "the hires below the middle hire: " + middle),
            () -> assertEquals(6.0, middle.map(HireTotals::costUsd).orElse(0.0), 1e-9, "the cost below the middle hire: " + middle));
    }

    @Test
    @DisplayName("28hb-230 (2): the cost of a hire that ended stays in the roll-up, beside the running hires")
    void anEndedHiresCostStaysInTheRollUp() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        List<Thread> started = new ArrayList<>();
        Optional<HireTotals> lead;
        try {
            runningWithCost("r230b-key", "plan-r230b-lead", 1.0, end, started);
            runningWithCost("plan-r230b-lead", "plan-r230b-h", 5.0, end, started);
            endedWithCost("plan-r230b-lead", "plan-r230b-e", 2.0, "");
            endedWithCost("plan-r230b-h", "plan-r230b-e2", 1.5, "");
            lead = hires.rolledUpUnder("plan-r230b-lead");
        } finally {
            letEnd(end, started);
        }

        assertAll(
            () -> assertEquals(3, lead.map(HireTotals::hires).orElse(0), "the running hire and the two ended: " + lead),
            () -> assertEquals(8.5, lead.map(HireTotals::costUsd).orElse(0.0), 1e-9, "an ended hire's cost dropped out: " + lead));
    }

    @Test
    @DisplayName("28hb-230 (3): the cost of a replaced developer (named in fixes by its successor) stays in the roll-up, and each of the two is counted once")
    void aReplacedDevelopersCostStaysAndIsCountedOnce() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        List<Thread> started = new ArrayList<>();
        Optional<HireTotals> lead;
        try {
            runningWithCost("r230c-key", "plan-r230c-lead", 1.0, end, started);
            runningWithCost("plan-r230c-lead", "plan-r230c-h", 5.0, end, started);
            endedWithCost("plan-r230c-h", "plan-r230c-old", 3.0, "");
            endedWithCost("plan-r230c-h", "plan-r230c-new", 4.0, "plan-r230c-old");
            lead = hires.rolledUpUnder("plan-r230c-lead");
        } finally {
            letEnd(end, started);
        }

        assertAll(
            () -> assertEquals(3, lead.map(HireTotals::hires).orElse(0), "the hire, the replaced developer and its successor: " + lead),
            () -> assertEquals(12.0, lead.map(HireTotals::costUsd).orElse(0.0), 1e-9, "the replaced developer's cost dropped out or was counted twice: " + lead));
    }

    @Test
    @DisplayName("28hb-230 (4): a hire whose answer is kept twice, as when two reports of one lead carry it, is counted once")
    void aHireReportedTwiceIsCountedOnce() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        List<Thread> started = new ArrayList<>();
        Optional<HireTotals> lead;
        try {
            runningWithCost("r230d-key", "plan-r230d-lead", 1.0, end, started);
            endedWithCost("plan-r230d-lead", "plan-r230d-x", 2.0, "");
            endedWithCost("plan-r230d-lead", "plan-r230d-x", 2.0, "");
            lead = hires.rolledUpUnder("plan-r230d-lead");
        } finally {
            letEnd(end, started);
        }

        assertAll(
            () -> assertEquals(1, lead.map(HireTotals::hires).orElse(0), "the same hire was counted twice: " + lead),
            () -> assertEquals(2.0, lead.map(HireTotals::costUsd).orElse(0.0), 1e-9, "the same hire's cost was added twice: " + lead));
    }

    @Test
    @DisplayName("28hb-231 (1): a lead that waits, whose last call was opened and never ended, shows no current call and no seconds; its state and the rest of its facts stay")
    void aWaitingLeadShowsNoCurrentCall() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> whileWorking;
        Map<String, Object> whileWaiting;
        try (HireRegistry.Registration lead = hires.begin("pm", "r231a waiting", "", "r231a-key", Optional.empty())) {
            hires.planOpened("plan-r231a-lead");
            hires.noteToolCall("mcp__jawata__git status");
            whileWorking = hires.factsOf("plan-r231a-lead").orElseThrow();
            hires.nowWaiting();
            whileWaiting = hires.factsAt("plan-r231a-lead", System.currentTimeMillis() + 328_000).orElseThrow();
        }

        assertAll(
            () -> assertEquals("mcp__jawata__git status", whileWorking.get("currentCall"), "CONTROL: the open call of a working lead: " + whileWorking),
            () -> assertEquals("waiting", whileWaiting.get("state"), "the state of the waiting lead: " + whileWaiting),
            () -> assertTrue(!whileWaiting.containsKey("currentCall"), "THE CLAIM: a waiting lead shows a current call: " + whileWaiting),
            () -> assertTrue(!whileWaiting.containsKey("currentCallSeconds"), "THE CLAIM: a waiting lead shows how long its call runs: " + whileWaiting),
            () -> assertTrue(whileWaiting.containsKey("sinceSeconds") && whileWaiting.containsKey("session") && whileWaiting.containsKey("waitingFor"),
                "the other facts of the waiting lead changed: " + whileWaiting));
    }

    @Test
    @DisplayName("28hb-231 (1b): a lead that waits inside a call (hire_wait, a background command) whose last call was never closed shows no current call, and shows it again as working after")
    void aLeadWaitingInsideACallShowsNoCurrentCall() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> during;
        Map<String, Object> after;
        try (HireRegistry.Registration lead = hires.begin("pm", "r231f waiting in a call", "", "r231f-key", Optional.empty())) {
            hires.planOpened("plan-r231f-lead");
            hires.noteToolCall("mcp__jawata__hire_wait");
            try (HireRegistry.Busy waiting = hires.waitingOn("plan-r231f-lead", "its hire plan-r231f-dev")) {
                during = hires.factsAt("plan-r231f-lead", System.currentTimeMillis() + 328_000).orElseThrow();
            }
            after = hires.factsOf("plan-r231f-lead").orElseThrow();
        }

        assertAll(
            () -> assertEquals("waiting", during.get("state"), "the state inside the wait: " + during),
            () -> assertEquals("its hire plan-r231f-dev", during.get("waitingOn"), "what it waits on: " + during),
            () -> assertTrue(!during.containsKey("currentCall") && !during.containsKey("currentCallSeconds"), "THE CLAIM: a lead waiting inside a call shows a current call: " + during),
            () -> assertEquals("working", after.get("state"), "CONTROL: the state after the wait: " + after),
            () -> assertEquals("mcp__jawata__hire_wait", after.get("currentCall"), "CONTROL: the call that never ended is current again once it works: " + after));
    }

    @Test
    @DisplayName("28hb-231 (2): a working hire with a call that runs shows it and the seconds since the call began")
    void aWorkingHireWithARunningCallShowsItAndItsSeconds() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> facts;
        long before;
        long after;
        try (HireRegistry.Registration hire = hires.begin("developer", "r231b running", "", "r231b-key", Optional.empty())) {
            hires.planOpened("plan-r231b-dev");
            before = System.currentTimeMillis();
            hires.noteToolCall("call-b", "run_tests HireTeamTest", new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode());
            after = System.currentTimeMillis();
            facts = hires.factsAt("plan-r231b-dev", after + 12_000).orElseThrow();
        }

        long seconds = ((Number) facts.getOrDefault("currentCallSeconds", -1)).longValue();
        assertAll(
            () -> assertEquals("working", facts.get("state"), "the state: " + facts),
            () -> assertTrue(String.valueOf(facts.get("currentCall")).startsWith("run_tests"), "the running call is not shown: " + facts),
            () -> assertTrue(seconds >= 12 && seconds <= 12 + (after - before) / 1000 + 1, "the seconds do not count from the call's start: " + facts));
    }

    @Test
    @DisplayName("28hb-231 (3): a working hire whose call ended, seen as the brain's end of the call or as the engine's answer to it, shows neither the call nor its seconds")
    void aWorkingHireWhoseCallEndedShowsNone() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> runningStill;
        Map<String, Object> endedByTheBrain;
        Map<String, Object> endedByTheAnswer;
        try (HireRegistry.Registration hire = hires.begin("developer", "r231c ended", "", "r231c-key", Optional.empty())) {
            hires.planOpened("plan-r231c-dev");
            hires.noteToolCall("call-c", "search_symbols Foo", new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode());
            runningStill = hires.factsOf("plan-r231c-dev").orElseThrow();
            hires.noteToolCallEnd("call-c");
            endedByTheBrain = hires.factsOf("plan-r231c-dev").orElseThrow();
            hires.noteToolCall("find_references Bar");
            hires.noteAnswer("plan-r231c-dev", "find_references", null, ToolResponse.success(Map.of("ok", true)));
            endedByTheAnswer = hires.factsOf("plan-r231c-dev").orElseThrow();
        }

        assertAll(
            () -> assertEquals("search_symbols Foo", runningStill.get("currentCall"), "CONTROL: the call before its end: " + runningStill),
            () -> assertTrue(!endedByTheBrain.containsKey("currentCall") && !endedByTheBrain.containsKey("currentCallSeconds"),
                "THE CLAIM: a call the brain closed is shown: " + endedByTheBrain),
            () -> assertTrue(!endedByTheAnswer.containsKey("currentCall") && !endedByTheAnswer.containsKey("currentCallSeconds"),
                "THE CLAIM: a call the engine answered is shown: " + endedByTheAnswer),
            () -> assertEquals("working", endedByTheBrain.get("state"), "the state after the end: " + endedByTheBrain),
            () -> assertEquals(runningStill.get("session"), endedByTheBrain.get("session"), "the other facts changed: " + endedByTheBrain));
    }

    @Test
    @DisplayName("28hb-231 (4): a hire that finished, its last call never closed, shows no current call while its report is not yet kept")
    void aFinishedHireShowsNoCurrentCall() {
        HireRegistry hires = HireRegistry.shared();
        Map<String, Object> finished;
        hires.nextHireIsBackground();
        try (HireRegistry.Registration hire = hires.begin("developer", "r231d finished", "", "r231d-key", Optional.empty())) {
            hires.planOpened("plan-r231d-dev");
            hires.noteToolCall("run_tests LeadLoopTest");
        }
        try {
            finished = hires.factsOf("plan-r231d-dev").orElseThrow();
        } finally {
            hires.record("developer", "r231d finished",
                new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("plan", "plan-r231d-dev").put("name", "r231d").put("answer", "done"));
        }

        assertAll(
            () -> assertEquals("ended, report not yet kept", finished.get("state"), "the state of the finished hire: " + finished),
            () -> assertTrue(!finished.containsKey("currentCall") && !finished.containsKey("currentCallSeconds"), "THE CLAIM: a finished hire shows a current call: " + finished));
    }
}
