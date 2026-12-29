package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.jawata.mcp.learn.Order;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * R1.2-4 (F4): his command {@code give_order} that names no session is handed on at once to the chat of the connection when one is open,
 * so an order reaches main at once and is in work, not waiting for the end of a turn that may never come. With no chat open it waits, as before.
 */
class AcpServerOrderWithoutSessionTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<AcpServer> opened = new ArrayList<>();

    @AfterEach
    void closeTheServers() {
        opened.forEach(AcpServer::closed);
    }

    /** What answers: it records each prompt. */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            if (prompts.size() > 20) {
                throw new AssertionError("the loop did not stop: the brain has been prompted " + prompts.size() + " times");
            }
            chunks.accept("ok");
        }
    }

    /** One connection: the server over an empty record, what it sent, and his commands to it. */
    private final class Wire {
        final List<JsonNode> said = new CopyOnWriteArrayList<>();
        final Brain brain = new Brain();
        final ProjectRecord record = ProjectRecord.inMemory();
        final AcpServer server;
        private int ids = 100;

        Wire() {
            server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)),
                new TurnBoundary(session -> List.of(), new AttemptLedger(), s -> false, s -> Optional.empty(), () -> record), AgentRecorder.off(), null);
            opened.add(server);
            ServerRunFixture.offer(server, () -> record);
        }

        String chat() {
            int id = ++ids;
            server.receive(JsonRpcMessage.request(id, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow().path("result").path("sessionId").asText();
        }

        /** His command give_order with no sessionId, and the record's answer. */
        JsonNode giveOrderNamingNoSession(String kind, String subject) {
            int id = ++ids;
            ObjectNode params = JSON.createObjectNode().put("name", "give_order");
            params.putObject("arguments").put("kind", kind).put("subject", subject);
            server.receive(JsonRpcMessage.request(id, "_jawata/project/command", params), Channel.HOST);
            return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow().path("result");
        }

        boolean waitFor(BooleanSupplier condition, long millis) {
            long end = System.currentTimeMillis() + millis;
            while (System.currentTimeMillis() < end) {
                if (condition.getAsBoolean()) {
                    return true;
                }
                pause(25);
            }
            return condition.getAsBoolean();
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @DisplayName("an IMPORT order given with no sessionId reaches the one idle open chat at once and is in work; with no chat open it waits and nobody is told")
    void anOrderNamingNoSessionIsHandedToTheOpenChat() {
        Wire open = new Wire();
        open.chat();

        JsonNode answer = open.giveOrderNamingNoSession("IMPORT", "/plans");
        boolean told = open.waitFor(() -> !open.brain.prompts.isEmpty(), 5_000);
        pause(300);
        String words = open.brain.prompts.isEmpty() ? "" : open.brain.prompts.get(0);

        Wire none = new Wire();
        JsonNode answerOfNone = none.giveOrderNamingNoSession("IMPORT", "/plans");
        pause(300);

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertTrue(told, "the chat was not handed the order"),
            () -> assertTrue(words.startsWith("[jawata] order o1, given by him in the Jawata Sprint Dashboard:\n" + Order.Kind.IMPORT.words("/plans")), words),
            () -> assertEquals(1, open.brain.prompts.size(), "the order is told once: " + open.brain.prompts),
            () -> assertEquals(Order.State.OPEN, open.record.orders().get(0).state(), "the order is in work"),
            () -> assertTrue(answerOfNone.path("ok").asBoolean(), answerOfNone.toString()),
            () -> assertEquals(List.of(), none.brain.prompts, "with no chat open nobody is told"),
            () -> assertEquals(Order.State.WAITING, none.record.orders().get(0).state(), "with no chat open the order waits"));
    }
}
