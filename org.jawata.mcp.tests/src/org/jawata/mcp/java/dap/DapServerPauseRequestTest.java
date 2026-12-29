package org.jawata.mcp.java.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.spi.host.PersonDebugTurn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * S10c row 7: the DAP request pause, served by the server as the debug tool's action pause with the session id. A fake debug
 * tool stands in for the engine and records each call; the tests read the server's answers and the stopped events it tells.
 */
class DapServerPauseRequestTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The debug tool as the server sees it: it records each call, and answers by action. */
    private static final class FakeTools implements ToolCalls {

        final PersonDebugTurn turn;
        final List<JsonNode> calls = new CopyOnWriteArrayList<>();
        Function<JsonNode, ToolResponse> answer = arguments -> ToolResponse.success(Map.of("sessionId", "s-1"));
        final Map<String, Function<JsonNode, ToolResponse>> byAction = new HashMap<>();

        FakeTools(PersonDebugTurn turn) {
            this.turn = turn;
        }

        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            assertEquals("debug", name);
            calls.add(arguments);
            Function<JsonNode, ToolResponse> own = byAction.get(arguments.path("action").asText());
            return (own != null ? own : answer).apply(arguments);
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    private final PersonDebugTurn turn = new PersonDebugTurn();
    private final FakeTools tools = new FakeTools(turn);
    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private final DapServer server = new DapServer(tools, CallerIdentity.editor("dap-test"), message -> said.add(message.getParams()), turn,
        className -> java.util.Optional.empty());
    private int seq;

    /** Ends the debugging each test began, so no stop-watching thread outlives its test. */
    @AfterEach
    void endTheDebugging() {
        server.closed();
    }

    private void send(String command, ObjectNode arguments) {
        ObjectNode request = JSON.createObjectNode().put("seq", ++seq).put("type", "request").put("command", command);
        request.set("arguments", arguments == null ? JSON.createObjectNode() : arguments);
        server.receive(JsonRpcMessage.notification("dap", request));
    }

    private JsonNode responseTo(int requestSeq) {
        return said.stream().filter(m -> "response".equals(m.path("type").asText()) && m.path("request_seq").asInt() == requestSeq)
            .findFirst().orElseThrow(() -> new AssertionError("no response to request " + requestSeq + " in " + said));
    }

    private List<JsonNode> stoppedEvents() {
        return said.stream().filter(m -> "event".equals(m.path("type").asText()) && "stopped".equals(m.path("event").asText())).toList();
    }

    /**
     * Launches the program as request number one and starts it with configurationDone as request number two, as an editor does.
     * A pause sent before configurationDone is held until the program starts (DapServer.pause), so the pause a test sends next is
     * carried out at once and is numbered three.
     */
    private void launched() {
        send("launch", JSON.createObjectNode().put("mainClass", "p.Main").put("classpath", "/w/bin"));
        send("configurationDone", JSON.createObjectNode());
    }

    private List<JsonNode> pauseCalls() {
        return tools.calls.stream().filter(c -> "pause".equals(c.path("action").asText())).toList();
    }

    @Test
    @DisplayName("pause after a launch sends the debug tool action pause with the session id and no thread, answers success and tells one stopped event with reason pause")
    void pauseAfterLaunchTellsOneStoppedEvent() {
        tools.byAction.put("pause", arguments -> ToolResponse.success(Map.of("threadIds", List.of(7))));
        launched();

        send("pause", JSON.createObjectNode());

        assertEquals(1, pauseCalls().size(), tools.calls.toString());
        JsonNode call = pauseCalls().get(0);
        assertEquals("s-1", call.path("sessionId").asText(), call.toString());
        assertTrue(call.path("threadId").isMissingNode(), call.toString());
        assertTrue(responseTo(3).path("success").asBoolean(), responseTo(3).toString());
        assertEquals(1, stoppedEvents().size(), said.toString());
        JsonNode body = stoppedEvents().get(0).path("body");
        assertEquals("pause", body.path("reason").asText(), body.toString());
        assertEquals(7, body.path("threadId").asLong(), body.toString());
        assertTrue(body.path("allThreadsStopped").asBoolean(), body.toString());
    }

    @Test
    @DisplayName("pause naming a thread sends that threadId to the debug tool as a number")
    void pauseNamingAThreadSendsItAsANumber() {
        tools.byAction.put("pause", arguments -> ToolResponse.success(Map.of("threadIds", List.of(7))));
        launched();

        send("pause", JSON.createObjectNode().put("threadId", 7));

        JsonNode call = pauseCalls().get(0);
        assertTrue(call.path("threadId").isNumber(), call.toString());
        assertEquals(7, call.path("threadId").asLong(), call.toString());
    }

    @Test
    @DisplayName("pause with no program launched is refused with the no-program message and calls no tool")
    void pauseWithNoProgramIsRefused() {
        send("pause", JSON.createObjectNode());

        assertFalse(responseTo(1).path("success").asBoolean(), responseTo(1).toString());
        assertTrue(responseTo(1).path("message").asText().contains("no program has been launched"), responseTo(1).toString());
        assertEquals(0, pauseCalls().size(), tools.calls.toString());
    }

    @Test
    @DisplayName("a pause the tool refuses answers the tool's message and tells no stopped event")
    void aRefusedPauseTellsNoStoppedEvent() {
        tools.byAction.put("pause", arguments -> ToolResponse.error("NOT_RUNNING", "the program is not running", null));
        launched();

        send("pause", JSON.createObjectNode());

        assertFalse(responseTo(3).path("success").asBoolean(), responseTo(3).toString());
        assertTrue(responseTo(3).path("message").asText().contains("the program is not running"), responseTo(3).toString());
        assertEquals(0, stoppedEvents().size(), said.toString());
    }
}
