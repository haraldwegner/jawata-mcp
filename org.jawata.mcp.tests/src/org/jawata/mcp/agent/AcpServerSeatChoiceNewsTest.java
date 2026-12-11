package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-46, engine half: the chat's protocol library refuses a {@code session/update} kind it does not know (error -32602), so the engine tells
 * the stored seat choice as news of its own in {@code _meta["jawata/seatChoice"]} of a {@code session_info_update}, and never as the kind
 * {@code jawata_seat_choice}.
 */
class AcpServerSeatChoiceNewsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String REGISTRY = "{\"claude-code\":{\"command\":[\"claude-agent-acp\"],\"vendor\":\"anthropic\",\"model\":\"opus\"},"
        + "\"codex\":{\"command\":[\"codex-acp\"],\"vendor\":\"openai\",\"model\":\"gpt-5\"}}";

    private final List<JsonNode> said = new ArrayList<>();

    @AfterEach
    void dropTheProcessStore() {
        org.jawata.mcp.execution.SeatBrains.uninstall();
    }

    private AcpServer server() {
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                chunks.accept("x");
            }
        };
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), () -> brain);
        server.offerBrains(() -> REGISTRY);
        return server;
    }

    private String open(AcpServer server, int id, boolean side) {
        ObjectNode params = JSON.createObjectNode().put("cwd", "/w");
        if (side) {
            params.putObject("_meta").put("jawata/side", true);
        }
        server.receive(JsonRpcMessage.request(id, "session/new", params));
        return said.stream().filter(m -> m.path("id").asInt() == id && m.path("result").has("sessionId")).findFirst().orElseThrow()
            .path("result").path("sessionId").asText();
    }

    /** The updates the engine sent to one session whose kind is the given one. */
    private List<JsonNode> updatesOf(String sessionId, String kind) {
        return said.stream().filter(m -> "session/update".equals(m.path("method").asText()) && sessionId.equals(m.path("params").path("sessionId").asText())
            && kind.equals(m.path("params").path("update").path("sessionUpdate").asText())).map(m -> m.path("params").path("update")).toList();
    }

    private List<JsonNode> seatChoiceNews(String sessionId) {
        return updatesOf(sessionId, "session_info_update").stream().filter(u -> u.path("_meta").has("jawata/seatChoice")).toList();
    }

    private void pickCodexForTheConsultant(AcpServer server) {
        server.receive(JsonRpcMessage.request(50, "_jawata/hire/brain", JSON.createObjectNode().put("seat", "consultant").put("brain", "codex").put("model", "gpt-5")));
    }

    @Test
    @DisplayName("a pick stored over _jawata/hire/brain reaches an open session as a session_info_update with _meta[jawata/seatChoice] carrying seat, brain, model and applies")
    void aStoredPickReachesAnOpenSessionAsOwnNews(@TempDir Path dir) {
        AcpServer server = server();
        org.jawata.mcp.execution.SeatBrains.install(dir.resolve("seats-brains"));
        try {
            String main = open(server, 1, false);
            pickCodexForTheConsultant(server);

            List<JsonNode> news = seatChoiceNews(main);
            assertFalse(news.isEmpty(), "THE CLAIM: no session_info_update with the news jawata/seatChoice reached the open session: " + said);
            JsonNode choice = news.get(0).path("_meta").path("jawata/seatChoice");
            assertEquals("consultant", choice.path("seat").asText(), choice.toString());
            assertEquals("codex", choice.path("brain").asText(), choice.toString());
            assertEquals("gpt-5", choice.path("model").asText(), choice.toString());
            assertEquals("applies from the next hire of this seat", choice.path("applies").asText(), choice.toString());
        } finally {
            server.closed();
        }
    }

    @Test
    @DisplayName("no session/update the engine sent has the kind jawata_seat_choice, which the chat's protocol library refuses")
    void noUpdateOfTheOldKindIsSent(@TempDir Path dir) {
        AcpServer server = server();
        org.jawata.mcp.execution.SeatBrains.install(dir.resolve("seats-brains"));
        try {
            String main = open(server, 1, false);
            pickCodexForTheConsultant(server);

            assertTrue(said.stream().anyMatch(m -> "session/update".equals(m.path("method").asText())),
                "CONTROL: the pick made the engine send no session/update at all: " + said);
            assertTrue(updatesOf(main, "jawata_seat_choice").isEmpty(), "the engine still sent the kind jawata_seat_choice: " + updatesOf(main, "jawata_seat_choice"));
            assertTrue(said.stream().noneMatch(m -> "jawata_seat_choice".equals(m.path("params").path("update").path("sessionUpdate").asText())),
                "the engine still sent the kind jawata_seat_choice");
        } finally {
            server.closed();
        }
    }

    @Test
    @DisplayName("the update that carries the news has no member but sessionUpdate and _meta, and the news has no member but seat, brain, model and applies")
    void theUpdateHasOnlyItsKindAndTheNews(@TempDir Path dir) {
        AcpServer server = server();
        org.jawata.mcp.execution.SeatBrains.install(dir.resolve("seats-brains"));
        try {
            String main = open(server, 1, false);
            pickCodexForTheConsultant(server);

            List<JsonNode> news = seatChoiceNews(main);
            assertFalse(news.isEmpty(), "THE CLAIM: no session_info_update with the news jawata/seatChoice reached the open session: " + said);
            List<String> updateMembers = new ArrayList<>();
            news.get(0).fieldNames().forEachRemaining(updateMembers::add);
            List<String> newsMembers = new ArrayList<>();
            news.get(0).path("_meta").path("jawata/seatChoice").fieldNames().forEachRemaining(newsMembers::add);
            updateMembers.sort(null);
            newsMembers.sort(null);
            assertEquals(List.of("_meta", "sessionUpdate"), updateMembers, news.get(0).toString());
            assertEquals(List.of("applies", "brain", "model", "seat"), newsMembers, news.get(0).toString());
        } finally {
            server.closed();
        }
    }

    @Test
    @DisplayName("a side session receives no seat-choice news while a normal session does")
    void aSideSessionReceivesNoSeatChoiceNews(@TempDir Path dir) {
        AcpServer server = server();
        org.jawata.mcp.execution.SeatBrains.install(dir.resolve("seats-brains"));
        try {
            String main = open(server, 1, false);
            String side = open(server, 2, true);
            pickCodexForTheConsultant(server);

            assertFalse(seatChoiceNews(main).isEmpty(), "CONTROL: the normal session received no seat-choice news: " + said);
            assertEquals(List.of(), seatChoiceNews(side), "the side session received seat-choice news");
            assertEquals(List.of(), updatesOf(side, "jawata_seat_choice"), "the side session received the old kind");
        } finally {
            server.closed();
        }
    }
}
