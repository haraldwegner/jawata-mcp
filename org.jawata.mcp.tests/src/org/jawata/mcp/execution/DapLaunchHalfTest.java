package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.java.dap.DapProjectModel;
import org.jawata.mcp.java.dap.DapServer;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.spi.host.PersonDebugTurn;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-240: a debug launch that names only {@code mainClass} or only {@code classpath} gets the missing half from the project model, as
 * the launch that names neither already does; a launch that names both is taken as typed. The debug tool and the project model are
 * scripted stand-ins, as in the launch-from-the-project-model test of the dap folder.
 */
class DapLaunchHalfTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path PROGRAM = Path.of("/w/src/p/Main.java");

    /** The debug tool as the server sees it: it records each call it is asked for and answers a launch with a session. */
    private static final class FakeTools implements ToolCalls {

        final List<JsonNode> calls = new CopyOnWriteArrayList<>();

        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            assertEquals("debug", name);
            calls.add(arguments);
            return ToolResponse.success(Map.of("sessionId", "s-1"));
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    private final FakeTools tools = new FakeTools();
    private final PersonDebugTurn turn = new PersonDebugTurn();
    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    /** The project model the server is given; each test sets it before it sends the launch. */
    private Function<Path, Optional<DapProjectModel.ProjectLaunch>> model = folder -> Optional.empty();
    private DapServer server;
    private int seq;

    private DapServer server() {
        if (server == null) {
            server = new DapServer(tools, CallerIdentity.editor("dap-half-test"), message -> said.add(message.getParams()), turn,
                className -> Optional.empty(), folderOrFile -> model.apply(folderOrFile));
        }
        return server;
    }

    private void send(String command, ObjectNode arguments) {
        ObjectNode request = JSON.createObjectNode().put("seq", ++seq).put("type", "request").put("command", command);
        request.set("arguments", arguments);
        server().receive(JsonRpcMessage.notification("dap", request));
    }

    private JsonNode responseTo(int requestSeq) {
        return said.stream().filter(m -> "response".equals(m.path("type").asText()) && m.path("request_seq").asInt() == requestSeq)
            .findFirst().orElseThrow(() -> new AssertionError("no response to request " + requestSeq + " in " + said));
    }

    private void modelHoldsTheProject() {
        model = folder -> Optional.of(new DapProjectModel.ProjectLaunch("/model/bin:/model/lib/dep.jar",
            List.of(new DapProjectModel.MainClass("p.Main", PROGRAM))));
    }

    @Test
    @DisplayName("28hb-240: a launch that names only its main class gets the classpath from the project model and keeps the main class as typed")
    void aLaunchWithOnlyAMainClassGetsTheClasspathFromTheModel() {
        modelHoldsTheProject();

        send("launch", JSON.createObjectNode().put("mainClass", "p.Typed").put("cwd", "/w"));

        assertTrue(responseTo(1).path("success").asBoolean(), responseTo(1).toString());
        JsonNode call = tools.calls.get(0);
        assertEquals("p.Typed", call.path("mainClass").asText());
        assertEquals("/model/bin:/model/lib/dep.jar", call.path("classpath").asText());
    }

    @Test
    @DisplayName("28hb-240: a launch that names only its classpath gets the main class from the project model and keeps the classpath as typed")
    void aLaunchWithOnlyAClasspathGetsTheMainClassFromTheModel() {
        modelHoldsTheProject();

        send("launch", JSON.createObjectNode().put("classpath", "/typed/bin").put("cwd", "/w"));

        assertTrue(responseTo(1).path("success").asBoolean(), responseTo(1).toString());
        JsonNode call = tools.calls.get(0);
        assertEquals("p.Main", call.path("mainClass").asText());
        assertEquals("/typed/bin", call.path("classpath").asText());
    }

    @Test
    @DisplayName("28hb-240 control: a launch that names both reaches the debug tool exactly as typed, whatever the model holds")
    void aLaunchWithBothIsTakenAsTyped() {
        modelHoldsTheProject();

        send("launch", JSON.createObjectNode().put("mainClass", "p.Typed").put("classpath", "/typed/bin").put("cwd", "/w"));

        assertTrue(responseTo(1).path("success").asBoolean(), responseTo(1).toString());
        JsonNode call = tools.calls.get(0);
        assertEquals("p.Typed", call.path("mainClass").asText());
        assertEquals("/typed/bin", call.path("classpath").asText());
    }

    @Test
    @DisplayName("28hb-240 control: a launch that names neither gets both from the project model, as before")
    void aLaunchWithNeitherGetsBothFromTheModel() {
        modelHoldsTheProject();

        send("launch", JSON.createObjectNode().put("cwd", "/w"));

        assertTrue(responseTo(1).path("success").asBoolean(), responseTo(1).toString());
        JsonNode call = tools.calls.get(0);
        assertEquals("p.Main", call.path("mainClass").asText());
        assertEquals("/model/bin:/model/lib/dep.jar", call.path("classpath").asText());
    }

    @Test
    @DisplayName("28hb-240: a launch that names only its main class, from a folder no loaded project holds, is refused with the sentence the launch that names neither gets")
    void aHalfLaunchTheModelCannotCompleteIsRefused() {
        model = folder -> Optional.empty();

        send("launch", JSON.createObjectNode().put("mainClass", "p.Typed").put("cwd", "/elsewhere"));

        JsonNode response = responseTo(1);
        assertFalse(response.path("success").asBoolean(), response.toString());
        assertTrue(response.path("message").asText().contains("no loaded project holds /elsewhere"), response.toString());
        assertTrue(tools.calls.isEmpty(), "the debug tool is not asked to launch a half the model cannot complete");
        assertFalse(turn.personIsDebugging(), "the turn is the agent's again");
    }
}
