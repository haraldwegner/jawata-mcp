package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.jawata.mcp.learn.Order;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * R1.2-4 (F4): the project snapshot of a connection whose chat is open and holds no run never says "no chat is open" for an order that waits.
 * The order is held waiting by a turn that runs in that chat, so the chat is open, has no run, and the snapshot says why the order waits.
 */
class AcpServerOpenChatWithoutRunTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<AcpServer> opened = new ArrayList<>();

    @AfterEach
    void closeTheServers() {
        opened.forEach(AcpServer::closed);
    }

    /** What answers: it holds the turn of the prompt "hold" until it is let go. */
    private static final class Brain implements AgentBrain {
        final CountDownLatch holding = new CountDownLatch(1);
        final CountDownLatch letGo = new CountDownLatch(1);

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            if ("hold".equals(prompt)) {
                holding.countDown();
                try {
                    letGo.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            chunks.accept("ok");
        }
    }

    @Test
    @DisplayName("while a turn runs in the open chat that holds no run, the snapshot says an order that waits is held by the turn, not that no chat is open")
    void aWaitingOrderBesideAnOpenChatWithoutARunIsNotSaidToHaveNoChat() throws InterruptedException {
        List<JsonNode> said = new CopyOnWriteArrayList<>();
        Brain brain = new Brain();
        ProjectRecord record = ProjectRecord.inMemory();
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)),
            new TurnBoundary(session -> List.of(), new AttemptLedger(), s -> false, s -> Optional.empty(), () -> record), AgentRecorder.off(), null);
        opened.add(server);
        ServerRunFixture.offer(server, () -> record);
        server.receive(JsonRpcMessage.request(101, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String chat = said.stream().filter(m -> m.has("id") && m.get("id").asInt() == 101).findFirst().orElseThrow().path("result").path("sessionId").asText();
        Thread his = new Thread(() -> {
            ObjectNode params = JSON.createObjectNode().put("sessionId", chat);
            params.putArray("prompt").addObject().put("type", "text").put("text", "hold");
            server.receive(JsonRpcMessage.request(102, "session/prompt", params), Channel.HOST);
        });
        his.start();
        assertTrue(brain.holding.await(5, TimeUnit.SECONDS), "the CONTROL: his turn is running");
        ObjectNode give = JSON.createObjectNode().put("name", "give_order");
        give.putObject("arguments").put("kind", "IMPORT").put("subject", "/plans");
        server.receive(JsonRpcMessage.request(103, "_jawata/project/command", give), Channel.HOST);

        server.receive(JsonRpcMessage.request(104, "_jawata/project/snapshot", JSON.createObjectNode()));
        JsonNode result = said.stream().filter(m -> m.has("id") && m.get("id").asInt() == 104).findFirst().orElseThrow().path("result");
        brain.letGo.countDown();
        his.join(10_000);

        JsonNode row = result.path("orders").get(0);
        assertAll(
            () -> assertEquals(Order.State.WAITING.name(), row.path("state").asText(), "the order waits while the turn runs"),
            () -> assertTrue(result.path("run").path("chat").isNull(), "the open chat holds no run: " + result.path("run")),
            () -> assertEquals(ProjectSnapshot.A_TURN_RUNS, row.path("waits").asText(), "the chat is open and a turn runs: " + row));
    }
}
