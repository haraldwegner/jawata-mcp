package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.learn.WatchEngine;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h z191: a tool call never waits on the learning step. The watch engine is {@code synchronized}
 * and reads the store; when the store stops answering, the first call's learning step holds the
 * engine, and every call after it queued behind the engine's monitor for over an hour.
 */
class ToolCallDoesNotWaitOnTheLearningStepTest {

    /** The stand-in for a store that never answers: its watch blocks on a latch the test releases. */
    private static final class StuckWatchEngine extends WatchEngine {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch left = new CountDownLatch(1);
        volatile boolean answerAFinding;

        StuckWatchEngine() {
            super((kind, path) -> ToolResponse.success(Map.of("findings", List.of())), null);
        }

        @Override
        public synchronized Optional<String> watch(String sessionId, List<String> deltaPaths) {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                left.countDown();
            }
            return answerAFinding ? Optional.of("ARCHITECT WATCH seeded finding after the stall")
                : Optional.empty();
        }
    }

    private static final class AnsweringTool implements Tool {
        @Override
        public String getName() {
            return "ok_tool";
        }

        @Override
        public String getDescription() {
            return "answers";
        }

        @Override
        public Map<String, Object> getInputSchema() {
            return Map.of("type", "object", "properties", Map.of());
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            return ToolResponse.success(Map.of("executed", true));
        }
    }

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ToolRegistry registry;
    private StuckWatchEngine engine;

    @BeforeEach
    void setUp() {
        registry = new ToolRegistry();
        engine = new StuckWatchEngine();
        registry.setWatchEngine(engine);
        registry.register(new AnsweringTool());
    }

    @AfterEach
    void tearDown() {
        engine.release.countDown();
    }

    private FutureTask<ToolResponse> callOnAHelperThread(String session) {
        FutureTask<ToolResponse> call = new FutureTask<>(() ->
            registry.callTool("ok_tool", objectMapper.readTree("{}"), CallerIdentity.supplied(session)));
        Thread thread = new Thread(call, "call-" + session);
        thread.setDaemon(true);
        thread.start();
        return call;
    }

    private static String steeringOf(ToolResponse response) {
        return response.getMeta() == null || response.getMeta().getSteering() == null
            ? "" : response.getMeta().getSteering();
    }

    @Test
    @DisplayName("28h z191: while the learning step of a first call is stuck, a second call answers at once")
    void aSecondCallDoesNotWaitOnAStuckLearningStep() throws Exception {
        FutureTask<ToolResponse> first = callOnAHelperThread("first");
        assertTrue(engine.entered.await(5, TimeUnit.SECONDS), "the first call's learning step is stuck");

        FutureTask<ToolResponse> second = callOnAHelperThread("second");
        try {
            ToolResponse answer = second.get(5, TimeUnit.SECONDS);
            assertTrue(answer.isSuccess(), "the second call answers");
            assertEquals(Boolean.TRUE, ((Map<?, ?>) answer.getData()).get("executed"));
        } catch (TimeoutException e) {
            fail("the second call was still waiting after 5 seconds: it waits on the learning step");
        } finally {
            engine.release.countDown();
            first.get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("28h z191: the call whose learning step is stuck returns its own answer, unchanged, within 15 seconds")
    void theFirstCallItselfReturnsItsOwnAnswer() throws Exception {
        FutureTask<ToolResponse> first = callOnAHelperThread("first");
        try {
            ToolResponse answer = first.get(15, TimeUnit.SECONDS);
            assertTrue(answer.isSuccess(), "the call answers");
            assertEquals(Boolean.TRUE, ((Map<?, ?>) answer.getData()).get("executed"),
                "its own answer is unchanged");
            assertFalse(steeringOf(answer).contains("ARCHITECT WATCH"),
                "the skipped learning step added no steering");
        } catch (TimeoutException e) {
            fail("the call was still waiting after 15 seconds: nothing releases it from the learning step");
        }
    }

    @Test
    @DisplayName("28h z191: once the stuck learning step has finished, a later call runs the learning step again")
    void aLaterCallRunsTheLearningStepAgain() throws Exception {
        FutureTask<ToolResponse> first = callOnAHelperThread("first");
        try {
            first.get(15, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            fail("the first call was still waiting after 15 seconds");
        }
        // the caller gave up; the learning step itself is still stuck. Now it ends, with a finding.
        engine.answerAFinding = true;
        engine.release.countDown();
        assertTrue(engine.left.await(5, TimeUnit.SECONDS), "the stuck learning step has ended");

        // the mark is cleared by the learning step's own end, a moment after it: ask until it is
        long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        String steering = "";
        while (System.nanoTime() < giveUp && !steering.contains("seeded finding after the stall")) {
            ToolResponse later = registry.callTool("ok_tool", objectMapper.readTree("{}"),
                CallerIdentity.supplied("later"));
            steering = steeringOf(later);
            Thread.sleep(50);
        }
        assertTrue(steering.contains("seeded finding after the stall"),
            "a later call ran the learning step and its finding rode the answer, steering was: " + steering);
    }
}
