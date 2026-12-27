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
 * S10c-7a: the requests the person's debugger serves on top of the first set in {@link DapServerTest}: attach, terminate, restart,
 * setExceptionBreakpoints and setFunctionBreakpoints, and what initialize advertises for them. Like {@link DapServerTest}, a fake debug
 * tool stands in for the engine and records each call with the turn state and the caller at that moment.
 */
class DapServerMoreRequestsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The debug tool as the server sees it: it records each call, and answers by action. */
    private static final class FakeTools implements ToolCalls {

        final PersonDebugTurn turn;
        final List<JsonNode> calls = new CopyOnWriteArrayList<>();
        final List<Boolean> personDebugging = new CopyOnWriteArrayList<>();
        final List<CallerIdentity> callers = new CopyOnWriteArrayList<>();
        Function<JsonNode, ToolResponse> answer = arguments -> ToolResponse.success(Map.of("sessionId", "s-1"));
        final Map<String, Function<JsonNode, ToolResponse>> byAction = new HashMap<>();

        FakeTools(PersonDebugTurn turn) {
            this.turn = turn;
        }

        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            assertEquals("debug", name);
            calls.add(arguments);
            personDebugging.add(turn.personIsDebugging());
            callers.add(caller);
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

    private long eventCount(String event) {
        return said.stream().filter(m -> "event".equals(m.path("type").asText()) && event.equals(m.path("event").asText())).count();
    }

    /** Launches the program as request number one, so the requests a test sends next are numbered on from it. */
    private void launched() {
        send("launch", JSON.createObjectNode().put("mainClass", "p.Main").put("classpath", "/w/bin"));
    }

    private long countAction(String action) {
        return tools.calls.stream().filter(c -> action.equals(c.path("action").asText())).count();
    }

    @Test
    @DisplayName("initialize advertises terminate, restart, function breakpoints and the two exception filters")
    void initializeAdvertisesTheNewRequests() {
        send("initialize", JSON.createObjectNode().put("adapterID", "jawata"));

        JsonNode body = responseTo(1).path("body");
        assertTrue(body.path("supportsTerminateRequest").asBoolean(), body.toString());
        assertTrue(body.path("supportsRestartRequest").asBoolean(), body.toString());
        assertTrue(body.path("supportsFunctionBreakpoints").asBoolean(), body.toString());
        assertTrue(body.path("supportsConfigurationDoneRequest").asBoolean(), body.toString());
        JsonNode filters = body.path("exceptionBreakpointFilters");
        assertEquals(2, filters.size(), body.toString());
        assertEquals("caught", filters.path(0).path("filter").asText());
        assertEquals("Caught Exceptions", filters.path(0).path("label").asText());
        assertFalse(filters.path(0).path("default").asBoolean());
        assertEquals("uncaught", filters.path(1).path("filter").asText());
        assertEquals("Uncaught Exceptions", filters.path(1).path("label").asText());
        assertFalse(filters.path(1).path("default").asBoolean());
    }

    @Test
    @DisplayName("attach sends the pid to the debug tool as an editor, with the person's turn already begun, and tells the session")
    void attachSendsThePidAsAnEditorWithTheTurnBegun() {
        send("attach", JSON.createObjectNode().put("processId", 4242));

        assertTrue(responseTo(1).path("success").asBoolean(), responseTo(1).toString());
        JsonNode call = tools.calls.get(0);
        assertEquals("attach", call.path("action").asText());
        assertEquals(4242, call.path("pid").asInt());
        assertTrue(tools.personDebugging.get(0), "the turn was already the person's when the tool was asked");
        assertEquals(CallerIdentity.Origin.EDITOR, tools.callers.get(0).origin());
        assertEquals(1L, eventCount("jawata/session"));
    }

    @Test
    @DisplayName("attach without a processId is refused naming processId, with no tool call and the turn not the person's")
    void attachWithoutAProcessIdIsRefused() {
        send("attach", JSON.createObjectNode());

        JsonNode response = responseTo(1);
        assertFalse(response.path("success").asBoolean());
        assertTrue(response.path("message").asText().contains("processId"), response.toString());
        assertEquals(0, tools.calls.size(), "no tool call");
        assertFalse(turn.personIsDebugging());
    }

    @Test
    @DisplayName("attach while a program already runs under this debugger is refused")
    void attachWhileRunningIsRefused() {
        launched();

        send("attach", JSON.createObjectNode().put("processId", 4242));

        JsonNode response = responseTo(2);
        assertFalse(response.path("success").asBoolean());
        assertTrue(response.path("message").asText().contains("already running"), response.toString());
        assertEquals(0L, countAction("attach"), "the running program is not replaced by an attach");
    }

    @Test
    @DisplayName("attach the tool refuses gives the turn back and answers with the refusal")
    void aRefusedAttachGivesTheTurnBack() {
        tools.byAction.put("attach", arguments -> ToolResponse.error("INVALID_PARAMETER", "no such process", "pick a running JVM"));

        send("attach", JSON.createObjectNode().put("processId", 4242));

        JsonNode response = responseTo(1);
        assertFalse(response.path("success").asBoolean());
        assertTrue(response.path("message").asText().contains("no such process"), response.toString());
        assertFalse(turn.personIsDebugging());
    }

    @Test
    @DisplayName("terminate after a launch detaches, gives the turn back, answers success and tells the terminated event once")
    void terminateDetachesOnceAndTellsTheEventOnce() {
        launched();

        send("terminate", null);

        assertEquals("detach", tools.calls.get(1).path("action").asText());
        assertFalse(turn.personIsDebugging(), "the turn is the agent's again");
        assertTrue(responseTo(2).path("success").asBoolean());
        assertEquals(1L, eventCount("terminated"), "the editor is told the program ended exactly once");
    }

    @Test
    @DisplayName("terminate with nothing running answers success and asks the engine nothing")
    void terminateWithNothingRunningAnswersSuccess() {
        send("terminate", null);

        assertTrue(responseTo(1).path("success").asBoolean());
        assertEquals(0, tools.calls.size(), "no tool call");
    }

    @Test
    @DisplayName("restart after a launch detaches and launches again with the same main class and classpath, answering to restart")
    void restartLaunchesAgainWithTheSameArguments() {
        launched();

        send("restart", null);

        assertEquals("detach", tools.calls.get(1).path("action").asText());
        JsonNode again = tools.calls.get(2);
        assertEquals("launch", again.path("action").asText());
        assertEquals("p.Main", again.path("mainClass").asText());
        assertEquals("/w/bin", again.path("classpath").asText());
        JsonNode response = responseTo(2);
        assertEquals("restart", response.path("command").asText());
        assertTrue(response.path("success").asBoolean());
        assertEquals(2L, eventCount("jawata/session"), "the session of the first launch and the session of the restart");
    }

    @Test
    @DisplayName("restart with nothing launched is refused saying there was nothing to restart")
    void restartWithNothingLaunchedIsRefused() {
        send("restart", null);

        JsonNode response = responseTo(1);
        assertFalse(response.path("success").asBoolean());
        assertTrue(response.path("message").asText().contains("nothing was launched"), response.toString());
        assertEquals(0, tools.calls.size(), "no tool call");
    }

    @Test
    @DisplayName("restart after an attach is refused saying an attached program cannot be restarted")
    void restartAfterAnAttachIsRefused() {
        send("attach", JSON.createObjectNode().put("processId", 4242));

        send("restart", null);

        JsonNode response = responseTo(2);
        assertFalse(response.path("success").asBoolean());
        assertTrue(response.path("message").asText().contains("attached program cannot be restarted"), response.toString());
        assertEquals(0L, countAction("launch"), "no launch is made for the restart");
    }

    @Test
    @DisplayName("setExceptionBreakpoints with the caught filter arms one exception breakpoint on Throwable and answers it verified")
    void caughtFilterArmsOneExceptionBreakpoint() {
        tools.byAction.put("breakpoint_set", arguments -> ToolResponse.success(Map.of("breakpointId", "bp-1", "bound", true)));
        launched();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("filters").add("caught");

        send("setExceptionBreakpoints", arguments);

        JsonNode set = tools.calls.get(1);
        assertEquals("breakpoint_set", set.path("action").asText());
        assertEquals("exception", set.path("kind").asText());
        assertEquals("java.lang.Throwable", set.path("className").asText());
        JsonNode body = responseTo(2).path("body").path("breakpoints");
        assertEquals(1, body.size(), body.toString());
        assertTrue(body.path(0).path("verified").asBoolean());
    }

    @Test
    @DisplayName("setExceptionBreakpoints with both filters arms one breakpoint, not two")
    void bothFiltersArmOneBreakpoint() {
        tools.byAction.put("breakpoint_set", arguments -> ToolResponse.success(Map.of("breakpointId", "bp-1", "bound", true)));
        launched();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("filters").add("caught").add("uncaught");

        send("setExceptionBreakpoints", arguments);

        assertEquals(1L, countAction("breakpoint_set"), "one exception breakpoint for both filters");
    }

    @Test
    @DisplayName("a second setExceptionBreakpoints clears the earlier exception breakpoint before arming again")
    void aSecondRequestClearsTheEarlierOne() {
        tools.byAction.put("breakpoint_set", arguments -> ToolResponse.success(Map.of("breakpointId", "bp-1", "bound", true)));
        launched();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("filters").add("caught");
        send("setExceptionBreakpoints", arguments);

        send("setExceptionBreakpoints", arguments.deepCopy());

        assertEquals("breakpoint_clear", tools.calls.get(2).path("action").asText());
        assertEquals("bp-1", tools.calls.get(2).path("breakpointId").asText());
        assertEquals("breakpoint_set", tools.calls.get(3).path("action").asText());
    }

    @Test
    @DisplayName("setExceptionBreakpoints with empty filters only clears and arms nothing")
    void emptyFiltersOnlyClear() {
        tools.byAction.put("breakpoint_set", arguments -> ToolResponse.success(Map.of("breakpointId", "bp-1", "bound", true)));
        launched();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("filters").add("caught");
        send("setExceptionBreakpoints", arguments);

        send("setExceptionBreakpoints", JSON.createObjectNode().set("filters", JSON.createArrayNode()));

        assertEquals(1L, countAction("breakpoint_set"), "no new breakpoint was armed");
        assertEquals(1L, countAction("breakpoint_clear"));
        assertEquals(0, responseTo(3).path("body").path("breakpoints").size());
    }

    @Test
    @DisplayName("setExceptionBreakpoints without a launched program is refused")
    void exceptionBreakpointsWithoutAProgramAreRefused() {
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("filters").add("caught");

        send("setExceptionBreakpoints", arguments);

        JsonNode response = responseTo(1);
        assertFalse(response.path("success").asBoolean());
        assertTrue(response.path("message").asText().contains("no program has been launched"), response.toString());
        assertEquals(0, tools.calls.size(), "no tool call");
    }

    @Test
    @DisplayName("setFunctionBreakpoints with p.Main.run arms a method breakpoint on p.Main run and answers it verified")
    void functionBreakpointArmsAMethodBreakpoint() {
        tools.byAction.put("breakpoint_set", arguments -> ToolResponse.success(Map.of("breakpointId", "bp-1", "bound", true)));
        launched();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("breakpoints").addObject().put("name", "p.Main.run");

        send("setFunctionBreakpoints", arguments);

        JsonNode set = tools.calls.get(1);
        assertEquals("breakpoint_set", set.path("action").asText());
        assertEquals("method", set.path("kind").asText());
        assertEquals("p.Main", set.path("className").asText());
        assertEquals("run", set.path("method").asText());
        JsonNode body = responseTo(2).path("body").path("breakpoints");
        assertEquals(1, body.size(), body.toString());
        assertTrue(body.path(0).path("verified").asBoolean());
    }

    @Test
    @DisplayName("a function breakpoint name without a dot is answered unverified, naming the form, with no tool call")
    void aNameWithoutADotIsAnsweredUnverified() {
        launched();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("breakpoints").addObject().put("name", "run");

        send("setFunctionBreakpoints", arguments);

        JsonNode response = responseTo(2);
        JsonNode entry = response.path("body").path("breakpoints").path(0);
        assertFalse(entry.path("verified").asBoolean());
        assertTrue(entry.path("message").asText().contains("package.Class.method"), response.toString());
        assertEquals(1, tools.calls.size(), "only the launch reached the engine");
    }

    @Test
    @DisplayName("a second setFunctionBreakpoints clears the earlier function breakpoints before arming again")
    void aSecondFunctionRequestClearsTheEarlierOnes() {
        tools.byAction.put("breakpoint_set", arguments -> ToolResponse.success(Map.of("breakpointId", "bp-1", "bound", true)));
        launched();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("breakpoints").addObject().put("name", "p.Main.run");
        send("setFunctionBreakpoints", arguments);

        send("setFunctionBreakpoints", arguments.deepCopy());

        assertEquals("breakpoint_clear", tools.calls.get(2).path("action").asText());
        assertEquals("bp-1", tools.calls.get(2).path("breakpointId").asText());
        assertEquals("breakpoint_set", tools.calls.get(3).path("action").asText());
    }

    /*
     * S10c mcp4: a restart whose launch succeeded says the event initialized again, so the editor sends its breakpoints and configurationDone
     * again; without it the restarted program is held and no stop reaches the editor. A refused restart says no initialized.
     */
    @Test
    @DisplayName("a restart whose launch succeeds says initialized again, once")
    void aRestartSaysInitializedAgain() {
        launched();

        send("restart", null);

        assertTrue(responseTo(2).path("success").asBoolean(), responseTo(2).toString());
        assertEquals(1L, eventCount("initialized"), "the editor is told to send its breakpoints and configurationDone again");
    }

    @Test
    @DisplayName("a restart with nothing launched says no initialized")
    void aRefusedRestartWithNothingLaunchedSaysNoInitialized() {
        send("restart", null);

        assertFalse(responseTo(1).path("success").asBoolean());
        assertEquals(0L, eventCount("initialized"));
    }

    @Test
    @DisplayName("a restart after an attach says no initialized")
    void aRefusedRestartAfterAnAttachSaysNoInitialized() {
        send("attach", JSON.createObjectNode().put("processId", 4242));

        send("restart", null);

        assertFalse(responseTo(2).path("success").asBoolean());
        assertEquals(0L, eventCount("initialized"));
    }

    @Test
    @DisplayName("a restart the engine refuses to launch answers success false and says no initialized")
    void aRestartTheEngineRefusesSaysNoInitialized() {
        launched();
        tools.byAction.put("launch", arguments -> ToolResponse.error("INVALID_PARAMETER", "launch refused", "fix the classpath"));

        send("restart", null);

        assertFalse(responseTo(2).path("success").asBoolean(), responseTo(2).toString());
        assertEquals(0L, eventCount("initialized"));
    }

    @Test
    @DisplayName("setFunctionBreakpoints without a launched program is refused")
    void functionBreakpointsWithoutAProgramAreRefused() {
        ObjectNode arguments = JSON.createObjectNode();
        arguments.putArray("breakpoints").addObject().put("name", "p.Main.run");

        send("setFunctionBreakpoints", arguments);

        JsonNode response = responseTo(1);
        assertFalse(response.path("success").asBoolean());
        assertTrue(response.path("message").asText().contains("no program has been launched"), response.toString());
        assertEquals(0, tools.calls.size(), "no tool call");
    }
}
