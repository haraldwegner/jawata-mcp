package org.jawata.mcp.java.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.spi.host.PersonDebugTurn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * S10c run 9g: a frame whose class has no known file still has a name the editor can open, through a source reference, and a
 * source request for that reference answers the class's text, or the one line that says none is known. A frame with a known file keeps
 * its path and gets no reference.
 */
class DapServerFrameWithoutFileTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The debug tool as the server sees it: it answers each action from a map, and the snapshot is set per test. */
    private static final class FakeTools implements ToolCalls {

        final Map<String, ToolResponse> byAction = new HashMap<>();

        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            ToolResponse own = byAction.get(arguments.path("action").asText());
            return own != null ? own : ToolResponse.success(Map.of("sessionId", "s-1"));
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    private final FakeTools tools = new FakeTools();
    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private DapServer server;
    private int seq;

    /** Ends the debugging each test began, so no stop-watching thread outlives its test. */
    @AfterEach
    void endTheDebugging() {
        if (server != null) {
            server.closed();
        }
    }

    /** Builds the server: with no text function the five-argument constructor is used, otherwise the seven-argument one. */
    private void open(Function<String, Optional<Path>> sources, Function<String, Optional<String>> text) {
        PersonDebugTurn turn = new PersonDebugTurn();
        if (text == null) {
            server = new DapServer(tools, CallerIdentity.editor("dap-test"), message -> said.add(message.getParams()), turn, sources);
        } else {
            server = new DapServer(tools, CallerIdentity.editor("dap-test"), message -> said.add(message.getParams()), turn, sources,
                DapProjectModel.NONE, text);
        }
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

    private void launch() {
        send("launch", JSON.createObjectNode().put("mainClass", "p.Main").put("classpath", "/w/bin"));
    }

    private static Map<String, Object> frame(String className, String method, String file, int index) {
        return Map.of("class", className, "method", method, "line", 1, "source", file, "frameIndex", index);
    }

    /** Sets the stack the debug tool's snapshot answers with, asks the server for the stack of thread 42, and returns its frames. */
    private JsonNode stackOf(List<Map<String, Object>> stack) {
        tools.byAction.put("snapshot", ToolResponse.success(Map.of("threadId", 42L, "stackDepth", stack.size(), "stack", stack)));
        send("stackTrace", JSON.createObjectNode().put("threadId", 42));
        return responseTo(seq).path("body").path("stackFrames");
    }

    /** T1: a frame whose class has no known file has its name and a positive source reference, never only a name. */
    @Test
    void aFrameWithoutAFileGivesAReference() {
        open(className -> Optional.empty(), null);
        launch();

        JsonNode source = stackOf(List.of(frame("java.util.List", "of", "List.java", 0))).path(0).path("source");

        assertEquals("List.java", source.path("name").asText(), "" + source);
        assertTrue(source.path("sourceReference").asInt() > 0, "a class with no file needs a positive reference: " + source);
    }

    /** T2: a frame whose class has a known file keeps its path and carries no source reference. */
    @Test
    void aFrameWithAFileKeepsItsPathAndGivesNoReference() {
        open(className -> "p.Main".equals(className) ? Optional.of(Path.of("/w/src/p/Main.java")) : Optional.empty(), null);
        launch();

        JsonNode source = stackOf(List.of(frame("p.Main", "run", "Main.java", 0))).path(0).path("source");

        assertEquals(Path.of("/w/src/p/Main.java").toString(), source.path("path").asText(), "" + source);
        assertFalse(source.has("sourceReference"), "a frame with a file gets no reference: " + source);
    }

    /** T3: the same class without a file always gets the same reference, and another class gets a different one. */
    @Test
    void theSameClassGivesTheSameReferenceAndAnotherClassADifferentOne() {
        open(className -> Optional.empty(), null);
        launch();

        JsonNode both = stackOf(List.of(frame("java.util.List", "of", "List.java", 0), frame("java.util.Map", "of", "Map.java", 1)));
        int listReference = both.path(0).path("source").path("sourceReference").asInt();
        int mapReference = both.path(1).path("source").path("sourceReference").asInt();
        assertTrue(listReference > 0 && mapReference > 0, "" + both);
        assertTrue(listReference != mapReference, "two classes need two references: " + both);

        JsonNode again = stackOf(List.of(frame("java.util.List", "of", "List.java", 0)));
        assertEquals(listReference, again.path(0).path("source").path("sourceReference").asInt(),
            "the same class gives the same reference: " + again);
    }

    /** T4: a source request for the reference of such a frame answers the text the seven-argument server's function gives. */
    @Test
    void aSourceRequestAnswersTheTextOfTheClass() {
        open(className -> Optional.empty(), className -> "java.util.List".equals(className) ? Optional.of("package java.util;") : Optional.empty());
        launch();
        int reference = stackOf(List.of(frame("java.util.List", "of", "List.java", 0))).path(0).path("source")
            .path("sourceReference").asInt();

        send("source", JSON.createObjectNode().put("sourceReference", reference));

        JsonNode answer = responseTo(seq);
        assertTrue(answer.path("success").asBoolean(), "" + answer);
        assertEquals("package java.util;", answer.path("body").path("content").asText(), "" + answer);
    }

    /** T5: a source request on a server with no text function answers the one line that says no source is known. */
    @Test
    void aSourceRequestWithoutATextFunctionSaysNoSourceIsAvailable() {
        open(className -> Optional.empty(), null);
        launch();
        int reference = stackOf(List.of(frame("java.util.List", "of", "List.java", 0))).path(0).path("source")
            .path("sourceReference").asInt();

        send("source", JSON.createObjectNode().put("sourceReference", reference));

        JsonNode answer = responseTo(seq);
        assertEquals("// No source is available for java.util.List", answer.path("body").path("content").asText(), "" + answer);
    }

    /** T6: a source request for a reference the debugger never gave is refused with the sentence the editor is told. */
    @Test
    void aSourceRequestForAReferenceNeverGivenIsRefused() {
        open(className -> Optional.empty(), null);
        launch();

        send("source", JSON.createObjectNode().put("sourceReference", 999));

        JsonNode answer = responseTo(seq);
        assertFalse(answer.path("success").asBoolean(), "" + answer);
        assertEquals("the source reference is not one this debugger gave the editor", answer.path("message").asText(), "" + answer);
    }
}
