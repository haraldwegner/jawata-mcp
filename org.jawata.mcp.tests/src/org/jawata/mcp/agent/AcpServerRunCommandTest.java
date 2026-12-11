package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.Run;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, step 1.5 part b-3 instruction 2: after the project record accepted his command {@code run} from the person's channel, the ACP face
 * starts the run on the session of the chat that sent it, or ends its pause, and starts nothing when the record refused. The record decides;
 * the server only gives the chat its run. The sessions are reached through {@code AcpServer#sessionById}.
 */
class AcpServerRunCommandTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();

    private AcpServer server;
    private int nextId = 100;

    private String aServerWithAChat() {
        server = new AcpServer((prompt, chunks) -> chunks.accept("ok"), List::of, message -> said.add(JSON.valueToTree(message)),
            TurnBoundary.open(), AgentRecorder.off(), null);
        ProjectRecord record = ProjectRecord.inMemory();
        server.offerProjectRecord(() -> record);
        return anotherChat();
    }

    private String anotherChat() {
        int id = nextId++;
        server.receive(JsonRpcMessage.request(id, "session/new", JSON.createObjectNode().put("cwd", "/workspace")));
        return said.stream().filter(message -> message.path("id").asInt(-1) == id).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    private JsonNode runFrom(String chat, Channel channel) {
        int id = nextId++;
        ObjectNode params = JSON.createObjectNode().put("name", "run").put("sessionId", chat);
        server.receive(JsonRpcMessage.request(id, "_jawata/project/command", params), channel);
        return said.stream().filter(message -> message.path("id").asInt(-1) == id).findFirst().orElseThrow().path("result");
    }

    @Test
    @DisplayName("a run from the person's channel gives the chat's session a run owned by that chat")
    void aRunFromHostStartsTheRunOfThatChat() {
        String chat = aServerWithAChat();
        assertNull(server.sessionById(chat).run(), "a new chat has no run");

        JsonNode answer = runFrom(chat, Channel.HOST);

        assertTrue(answer.path("ok").asBoolean(), "the record accepted: " + answer);
        Run started = server.sessionById(chat).run();
        assertNotNull(started, "the chat holds a run");
        assertEquals(chat, started.ownerChatId());
    }

    @Test
    @DisplayName("a second run while the run is going leaves the same run object")
    void aSecondRunKeepsTheSameRun() {
        String chat = aServerWithAChat();
        runFrom(chat, Channel.HOST);
        Run first = server.sessionById(chat).run();

        runFrom(chat, Channel.HOST);

        assertSame(first, server.sessionById(chat).run(), "no second Run is made");
        assertFalse(first.paused());
    }

    @Test
    @DisplayName("a run while the run is paused clears the pause on the same run object")
    void aRunWhilePausedClearsThePause() {
        String chat = aServerWithAChat();
        runFrom(chat, Channel.HOST);
        Run first = server.sessionById(chat).run();
        first.pause();

        runFrom(chat, Channel.HOST);

        assertSame(first, server.sessionById(chat).run(), "the paused run is the one that goes on");
        assertFalse(first.paused(), "the pause is cleared");
    }

    @Test
    @DisplayName("a run the record refused starts no run")
    void aRefusedRunStartsNoRun() {
        String chat = aServerWithAChat();

        JsonNode answer = runFrom(chat, Channel.BRAIN);

        assertFalse(answer.path("ok").asBoolean(true), "refused: " + answer);
        assertNull(server.sessionById(chat).run(), "a refused run gives the chat no run");
    }

    @Test
    @DisplayName("a run in one chat starts no run in another chat's session")
    void aRunInOneChatLeavesTheOtherChatWithoutARun() {
        String chat = aServerWithAChat();
        String other = anotherChat();

        runFrom(chat, Channel.HOST);

        assertNotNull(server.sessionById(chat).run());
        assertNull(server.sessionById(other).run(), "the other chat has no run");
    }
}
