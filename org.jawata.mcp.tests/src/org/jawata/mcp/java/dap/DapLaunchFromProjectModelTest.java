package org.jawata.mcp.java.dap;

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
 * Sprint 28i, Stage 25, decision 22 (A3d): a launch that names neither a classpath nor a main class takes both from the loaded project that
 * holds its program, or its folder. The debug tool and the project model are scripted fakes, as in {@link DapServerTest}.
 */
class DapLaunchFromProjectModelTest {

    private static final ObjectMapper JSON = new ObjectMapper();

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
            server = new DapServer(tools, CallerIdentity.editor("dap-test"), message -> said.add(message.getParams()), turn,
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

    @Test
    @DisplayName("a launch that names only its program sends the debug tool the classpath and the main class of the project that holds the program")
    void aLaunchWithOnlyAProgramTakesItsClasspathAndMainClassFromTheProjectModel() {
        Path program = Path.of("/w/src/p/Main.java");
        model = folder -> Optional.of(new DapProjectModel.ProjectLaunch("/w/bin:/w/lib/dep.jar",
            List.of(new DapProjectModel.MainClass("p.Main", program))));

        send("launch", JSON.createObjectNode().put("program", program.toString()).put("cwd", "/w"));

        assertTrue(responseTo(1).path("success").asBoolean(), responseTo(1).toString());
        JsonNode call = tools.calls.get(0);
        assertEquals("p.Main", call.path("mainClass").asText());
        assertEquals("/w/bin:/w/lib/dep.jar", call.path("classpath").asText());
    }

    @Test
    @DisplayName("a launch that names its main class and its classpath sends those, not the classpath the project model answers")
    void aLaunchNamingItsClasspathAndMainClassKeepsThem() {
        Path program = Path.of("/w/src/p/Main.java");
        model = folder -> Optional.of(new DapProjectModel.ProjectLaunch("/model/bin",
            List.of(new DapProjectModel.MainClass("p.Other", program))));

        send("launch", JSON.createObjectNode().put("mainClass", "p.Main").put("classpath", "/w/bin").put("cwd", "/w"));

        assertTrue(responseTo(1).path("success").asBoolean(), responseTo(1).toString());
        JsonNode call = tools.calls.get(0);
        assertEquals("p.Main", call.path("mainClass").asText());
        assertEquals("/w/bin", call.path("classpath").asText());
    }

    @Test
    @DisplayName("a launch with no program, from a project with two main classes, is refused and names both")
    void aLaunchWithNoProgramIsRefusedNamingEveryMainClassWhenSeveralQualify() {
        model = folder -> Optional.of(new DapProjectModel.ProjectLaunch("/w/bin",
            List.of(new DapProjectModel.MainClass("p.A", Path.of("/w/src/p/A.java")),
                new DapProjectModel.MainClass("p.B", Path.of("/w/src/p/B.java")))));

        send("launch", JSON.createObjectNode().put("cwd", "/w"));

        JsonNode response = responseTo(1);
        assertFalse(response.path("success").asBoolean(), response.toString());
        assertTrue(response.path("message").asText().contains("p.A"), response.toString());
        assertTrue(response.path("message").asText().contains("p.B"), response.toString());
        assertTrue(tools.calls.isEmpty(), "the debug tool is not asked to launch a program it cannot name");
        assertFalse(turn.personIsDebugging(), "the turn is the agent's again");
    }

    @Test
    @DisplayName("a launch from a folder that no loaded project holds is refused with the sentence that no loaded project holds it")
    void aLaunchFromAFolderNoLoadedProjectHoldsIsRefused() {
        model = folder -> Optional.empty();

        send("launch", JSON.createObjectNode().put("cwd", "/elsewhere"));

        JsonNode response = responseTo(1);
        assertFalse(response.path("success").asBoolean(), response.toString());
        assertTrue(response.path("message").asText().contains("no loaded project holds /elsewhere"), response.toString());
        assertTrue(tools.calls.isEmpty(), "the debug tool is not asked to launch");
        assertFalse(turn.personIsDebugging(), "the turn is the agent's again");
    }
}
