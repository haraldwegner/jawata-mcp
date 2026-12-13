package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.jawata.mcp.execution.HireOutcome.Kind;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * FX-E5 part b: the status the ACP wire tells the host for a hire's tool call is chosen from the hire's outcome: {@code failed} only for a hire
 * that left nothing (NOTHING_DONE, LIMIT_NOTHING) and {@code completed} for every other kind, so a hire that left work is never shown as failed.
 * The card's {@code state} word stays done or failed as before.
 */
class HireAcpStatusTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final AtomicInteger IDS = new AtomicInteger();

    /** A card in this state carrying this outcome, built straight; every other component is the empty one. */
    private static HireEntry card(String state, Optional<Kind> outcome) {
        return new HireEntry("status-card", "developer", Optional.empty(), Optional.empty(), state, 0L, 0L, OptionalDouble.empty(), "status card",
            Optional.empty(), Optional.empty(), Optional.empty(), 0, 0, OptionalLong.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "", Optional.empty(), Optional.empty(), outcome);
    }

    /** The state word the card of each kind has: done for a clean hire, failed for the five others, as the golden file of part a shows. */
    private static String stateOf(Kind kind) {
        return kind == Kind.DONE ? HireEntry.DONE : HireEntry.FAILED;
    }

    @Test
    @DisplayName("FX-E5 (b1): a card that ended with an outcome tells the status of its kind: failed for a hire that left nothing, completed for every other kind")
    void eachKindTellsItsOwnStatus() {
        List<Executable> checks = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            String expected = kind == Kind.NOTHING_DONE || kind == Kind.LIMIT_NOTHING ? "failed" : "completed";
            checks.add(() -> assertEquals(expected, card(stateOf(kind), Optional.of(kind)).acpStatus(), kind + " in state " + stateOf(kind)));
        }
        assertAll(checks);
    }

    @Test
    @DisplayName("FX-E5 (b2): a hire that is running, compacting or stalled is in progress, whatever else the card carries")
    void aHireAtWorkIsInProgress() {
        assertAll(
            () -> assertEquals("in_progress", card(HireEntry.RUNNING, Optional.empty()).acpStatus()),
            () -> assertEquals("in_progress", card(HireEntry.COMPACTING, Optional.empty()).acpStatus()),
            () -> assertEquals("in_progress", card(HireEntry.STALLED, Optional.empty()).acpStatus()));
    }

    @Test
    @DisplayName("FX-E5 (b3): a refused card stays completed, a failed card with no outcome is failed, and a done card with no outcome is completed")
    void aCardWithNoOutcomeKeepsTheOldRule() {
        assertAll(
            () -> assertEquals("completed", card(HireEntry.REFUSED, Optional.empty()).acpStatus(), "a refused hire is not a failed brain"),
            () -> assertEquals("failed", card(HireEntry.FAILED, Optional.empty()).acpStatus()),
            () -> assertEquals("completed", card(HireEntry.DONE, Optional.empty()).acpStatus()));
    }

    // ---- through the server ---------------------------------------------------------------------------------------------------------------

    private static final String NOT_PROVEN_DATA = "{\"cleanExit\":true,\"answer\":\"text\",\"stepsPassed\":1,\"stepsDeclared\":2,\"changedFileCount\":3}";
    private static final String NOTHING_DONE_DATA = "{\"cleanExit\":true,\"answer\":\"text\",\"stepsPassed\":0,\"stepsDeclared\":1,\"changedFileCount\":0}";

    private final List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
    private AcpServer server;
    private String session;

    /** A connection with one chat session whose principal brain streams the calls it is told to when prompted. */
    private void connect(Consumer<Consumer<JsonNode>> brainCalls) {
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                answer(prompt, chunks, call -> { });
            }

            @Override
            public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls) {
                brainCalls.accept(toolCalls);
                chunks.accept("ok");
            }
        };
        server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    @AfterEach
    void close() {
        if (server != null) {
            server.closed();
        }
    }

    private void prompt() {
        ObjectNode params = JSON.createObjectNode().put("sessionId", session);
        params.putArray("prompt").addObject().put("type", "text").put("text", "go");
        server.receive(JsonRpcMessage.request(2, "session/prompt", params));
    }

    /** The last update the host was told about this tool call. */
    private JsonNode lastToldAbout(String toolCallId) {
        JsonNode last = null;
        for (JsonNode message : said) {
            JsonNode update = message.path("params").path("update");
            if (toolCallId.equals(update.path("toolCallId").asText())) {
                last = update;
            }
        }
        return last;
    }

    /** The brain streams its own hire call and the call's end, which carries this hire answer, as the brain's tool calls are streamed to the host. */
    private String brainHires(String answerData) {
        String id = "status-call-" + IDS.incrementAndGet() + "-" + System.nanoTime();
        connect(calls -> {
            ObjectNode started = JSON.createObjectNode().put("sessionUpdate", "tool_call").put("toolCallId", id).put("status", "pending")
                .put("title", "mcp__jawata-javata-dev__hire");
            started.putObject("rawInput").put("hirer", "main").put("seat", "developer").put("brief", "status " + id);
            calls.accept(started);
            calls.accept(JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", id).put("status", "completed")
                .put("title", "mcp__jawata-javata-dev__hire").put("rawOutput", "{\"data\":" + answerData + "}"));
        });
        prompt();
        return id;
    }

    /** A hire of this chat that the registry holds, which then ends with this answer, so the host is shown its card from the engine's own event. */
    private String registryHireEnds(String answerData) throws Exception {
        connect(calls -> { });
        String plan = "status-plan-" + IDS.incrementAndGet() + "-" + System.nanoTime();
        try (HireRegistry.Registration running = HireRegistry.shared().begin("developer", plan, "", session, Optional.empty())) {
            HireRegistry.shared().planOpened(plan);
        }
        ObjectNode answer = (ObjectNode) JSON.readTree(answerData);
        answer.put("plan", plan);
        HireRegistry.shared().record("developer", plan, answer);
        return plan;
    }

    @Test
    @DisplayName("FX-E5 (b4): the host sees completed for a hire that left work and failed for one that left nothing, the title carries the outcome's words and the first has no failed in it (the brain's own call)")
    void theHostSeesTheOutcomesStatusOnTheBrainsCall() {
        String notProven = brainHires(NOT_PROVEN_DATA);
        JsonNode keptWork = lastToldAbout(notProven);
        close();
        said.clear();
        String nothing = brainHires(NOTHING_DONE_DATA);
        JsonNode keptNothing = lastToldAbout(nothing);

        assertAll(
            () -> assertEquals("completed", keptWork.path("status").asText(), "a hire that left work: " + keptWork),
            () -> assertTrue(keptWork.path("title").asText().endsWith("— not proven, work kept"), keptWork.path("title").asText()),
            () -> assertFalse(keptWork.path("title").asText().contains("failed"), keptWork.path("title").asText()),
            () -> assertEquals("failed", keptWork.path("_meta").path("jawata/hire").path("state").asText(), "the state word stays as it was"),
            () -> assertEquals("failed", keptNothing.path("status").asText(), "a hire that left nothing: " + keptNothing),
            () -> assertTrue(keptNothing.path("title").asText().endsWith("— nothing done"), keptNothing.path("title").asText()));
    }

    @Test
    @DisplayName("FX-E5 (b5): the card the host is shown from the engine's own event of an ended hire has the same status and title words")
    void theHostSeesTheOutcomesStatusOnTheCardOfTheEngineEvent() throws Exception {
        String notProven = registryHireEnds(NOT_PROVEN_DATA);
        JsonNode keptWork = lastToldAbout(notProven);
        close();
        said.clear();
        String nothing = registryHireEnds(NOTHING_DONE_DATA);
        JsonNode keptNothing = lastToldAbout(nothing);

        assertAll(
            () -> assertEquals("completed", keptWork.path("status").asText(), "a hire that left work: " + keptWork),
            () -> assertTrue(keptWork.path("title").asText().endsWith("— not proven, work kept"), keptWork.path("title").asText()),
            () -> assertFalse(keptWork.path("title").asText().contains("failed"), keptWork.path("title").asText()),
            () -> assertEquals("failed", keptWork.path("_meta").path("jawata/hire").path("state").asText(), "the state word stays as it was"),
            () -> assertEquals("failed", keptNothing.path("status").asText(), "a hire that left nothing: " + keptNothing),
            () -> assertTrue(keptNothing.path("title").asText().endsWith("— nothing done"), keptNothing.path("title").asText()));
    }
}
