package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28hb-136 (the interim release, his decision of 2026-12-08): two hires of Ines's run looked failed, Leila's and Claudia's. Each was the
 * observer that checked a worker's steps. It ran on the worker's thread while the worker's report was built, and the worker was still
 * registered there, so the observer's plan opening relabelled the worker: the card showed the worker's name over the observer's plan, and its
 * gate, health_check, did not answer, so the card ended as a failed hire. The observer is now a hire of its own under the worker, and a
 * health_check gate that states nothing answers with the engine's own word whether it is ready.
 */
class AnObserverIsAHireOfItsOwnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("28hb-136 (a): an observer asked while its worker's report is built keeps the worker's plan and shows as an observer under it")
    void anObserverAskedOnTheWorkersThreadLeavesTheWorkerAlone() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        List<HireRegistry.Event> heard = new CopyOnWriteArrayList<>();
        Runnable listening = hires.subscribe(heard::add);
        AtomicReference<Optional<String>> workerPlanAfter = new AtomicReference<>();
        AtomicReference<String> observerName = new AtomicReference<>();
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                hires.nextHireIsBackground();
                try (HireRegistry.Registration registered = hires.begin("developer", "136 the worker's brief", "", "lead-136", Optional.empty())) {
                    hires.planOpened("plan-136-worker");
                }
                // the worker's registration is closed and its report not kept yet: the observer is asked now, as the hire tool builds the report
                observerName.set(hires.asOwnHire("observer", "136 the observer's brief", "checks the steps of the worker", "plan-136-worker", own -> {
                    hires.planOpened("plan-136-observer");
                    return own.name();
                }));
                workerPlanAfter.set(hires.planOf("developer", "136 the worker's brief"));
                hires.record("developer", "136 the worker's brief", JSON.createObjectNode().put("plan", "plan-136-worker").put("name", "W"));
            } catch (Throwable e) {
                failed.set(e);
            } finally {
                hires.releaseUnrecorded("the test ended");
            }
        });
        try {
            worker.start();
            worker.join(10_000);
        } finally {
            listening.run();
        }
        List<HireRegistry.Event> observerStarted = heard.stream()
            .filter(event -> "started".equals(event.kind()) && "plan-136-observer".equals(event.planId())).toList();

        assertAll(
            () -> assertEquals(null, failed.get(), "the run threw"),
            () -> assertEquals(Optional.of("plan-136-worker"), workerPlanAfter.get(), "the observer's plan replaced the worker's own"),
            () -> assertEquals(1, observerStarted.size(), "the observer's plan was not told as started once: " + observerStarted),
            () -> assertEquals("observer", observerStarted.isEmpty() ? null : observerStarted.get(0).seat(), "the observer's card is not an observer's"),
            () -> assertEquals(observerName.get(), observerStarted.isEmpty() ? null : observerStarted.get(0).name(), "the observer's card has not its own name"),
            () -> assertEquals("plan-136-worker", observerStarted.isEmpty() ? null : observerStarted.get(0).leadId(), "the observer is not under the worker"),
            () -> assertFalse(hires.isRunningPlan("plan-136-observer"), "the observer still runs after it answered"));
    }

    @Test
    @DisplayName("28hb-136 (b): a health_check gate that states nothing answers: no error when the engine is ready, one when it is not")
    void aHealthCheckGateAnswersWithTheEnginesWord() {
        GatedStep step = new GatedStep(0, "health_check", JSON.createObjectNode());
        GateOutcome ready = ToolGateRunner.outcomeOf(step, ToolResponse.success(Map.of("status", "Ready")), java.util.Set.of());
        GateOutcome loading = ToolGateRunner.outcomeOf(step, ToolResponse.success(Map.of("status", "Loading")), java.util.Set.of());
        GateOutcome unread = ToolGateRunner.outcomeOf(step, ToolResponse.success(Map.of("message", "no status")), java.util.Set.of());

        assertAll(
            () -> assertTrue(ready.succeeded(), "a ready engine's health_check did not answer: " + ready.notAnsweredBecause()),
            () -> assertEquals(0, ready.errorCount(), "a ready engine counted an error"),
            () -> assertTrue(loading.succeeded(), "a loading engine's health_check did not answer"),
            () -> assertEquals(1, loading.errorCount(), "an engine that is not ready passed the gate"),
            () -> assertFalse(unread.succeeded(), "CONTROL: an answer with no status passed as answered"));
    }
}
