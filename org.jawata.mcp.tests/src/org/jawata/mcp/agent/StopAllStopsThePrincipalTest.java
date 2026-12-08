package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-139 (his words 2026-12-08: "it says Stop all(0). If you are working I could stop you there as well"; his decision the same day: in the
 * interim release): Agent Control's Stop all stopped every hire of the conversation and the programs they left running, and not the principal's
 * own turn. It now ends that turn too, the way the chat's Stop does, and says so in its answer.
 */
class StopAllStopsThePrincipalTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private AcpServer server;

    @AfterEach
    void close() {
        if (server != null) {
            server.closed();
        }
    }

    /** A principal brain whose answer waits until it is told to stop. */
    private static final class Waiting implements AgentBrain {
        final CountDownLatch answering = new CountDownLatch(1);
        final CountDownLatch cancelled = new CountDownLatch(1);

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            answering.countDown();
            try {
                cancelled.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
            chunks.accept("stopped");
        }

        @Override
        public void cancel() {
            cancelled.countDown();
        }
    }

    private String open(AgentBrain brain) {
        server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        return said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    private JsonNode answerTo(int id) {
        return said.stream().filter(m -> m.path("id").asInt(-1) == id).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("28hb-139: Stop all during a turn of the principal ends that turn and says so")
    void stopAllEndsThePrincipalsTurn() throws Exception {
        Waiting brain = new Waiting();
        String session = open(brain);
        ObjectNode prompt = JSON.createObjectNode().put("sessionId", session);
        prompt.putArray("prompt").addObject().put("type", "text").put("text", "a long task");
        Thread turn = new Thread(() -> server.receive(JsonRpcMessage.request(2, "session/prompt", prompt)));
        turn.setDaemon(true);
        turn.start();
        assertTrue(brain.answering.await(5, TimeUnit.SECONDS), "CONTROL: the principal's turn did not start");

        server.receive(JsonRpcMessage.request(3, "_jawata/hire/stopAll", JSON.createObjectNode().put("sessionId", session)));
        turn.join(5_000);

        JsonNode stopped = answerTo(3).path("result");
        assertAll(
            () -> assertEquals(0, brain.cancelled.getCount(), "Stop all left the principal's brain answering"),
            () -> assertFalse(turn.isAlive(), "the principal's turn did not end"),
            () -> assertTrue(stopped.path("principal").asBoolean(false), "the answer does not say the principal was stopped: " + stopped));
    }

    @Test
    @DisplayName("28hb-139: Stop all with no turn of the principal running stops no turn and says none was")
    void stopAllWithNoTurnSaysNoneWasStopped() {
        Waiting brain = new Waiting();
        String session = open(brain);

        server.receive(JsonRpcMessage.request(3, "_jawata/hire/stopAll", JSON.createObjectNode().put("sessionId", session)));

        assertAll(
            () -> assertEquals(1, brain.cancelled.getCount(), "a brain with no turn was told to cancel"),
            () -> assertFalse(answerTo(3).path("result").path("principal").asBoolean(true), "the answer says a principal turn was stopped"));
    }
}
