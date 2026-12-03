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
}
