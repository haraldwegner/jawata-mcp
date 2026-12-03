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
            hires.noteAnswer("plan-h5-developer", "run_tests", ToolResponse.success(Map.of("summary", Map.of("total", 3, "passed", 3, "failed", 0))));
            hires.noteAnswer("plan-h5-nobody", "run_tests", ToolResponse.success(Map.of("ok", true)));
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
            () -> assertEquals(List.of("search_symbols HireRegistry"), developer.get("calls"), "the calls: " + developer),
            () -> assertTrue(developer.get("answers") instanceof List<?> answers && answers.size() == 1
                && String.valueOf(answers).contains("run_tests") && String.valueOf(answers).contains("\"failed\":0"), "the jawata answers: " + developer),
            () -> assertEquals(List.of(), otherChat, "CONTROL: another chat was shown this chat's hires"));
    }
}
