package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28k K1, instruction 1: the chat's slash-command list carries the program's own commands in group {@code utility} beside the engine's
 * seats and skills, and follows the person's choice of main's program. The stand-in brain below plays a program that has {@code compact} (the
 * Claude adapter's command) and a program that has none; no test here starts a real agent.
 */
class AcpServerAdvertisesProgramCommandsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String REGISTRY = "{\"claude-code\":{\"command\":[\"claude-agent-acp\"],\"vendor\":\"anthropic\",\"model\":\"opus\"},"
        + "\"codex\":{\"command\":[\"codex-acp\"],\"vendor\":\"openai\",\"model\":\"gpt-5\"}}";

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();

    /** The stand-in program: it answers every prompt with "ok", keeps the prompts, and lists {@code compact} only while it is the claude-code program. */
    private static final class ProgramBrain implements AgentBrain {
        String program;
        final List<String> prompts = new CopyOnWriteArrayList<>();

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            chunks.accept("ok");
        }

        @Override
        public Optional<String> currentBrain() {
            return Optional.ofNullable(program);
        }

        @Override
        public boolean useBrain(String registry, String name) {
            program = name;
            return true;
        }

        @Override
        public List<AdvertisedCommand> ownCommands() {
            return "claude-code".equals(program)
                ? List.of(new AdvertisedCommand("compact", "Compacts the conversation", "utility"))
                : List.of();
        }
    }

    private final ProgramBrain brain = new ProgramBrain();

    private AcpServer server() {
        AcpServer server = new AcpServer(brain,
            () -> List.of(new AdvertisedCommand("refactor", "Refactors the code", "seat"), new AdvertisedCommand("review", "Reviews a change", "skill")),
            message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), () -> brain);
        server.offerBrains(() -> REGISTRY);
        return server;
    }

    @AfterEach
    void dropTheProcessStore() {
        org.jawata.mcp.execution.SeatBrains.uninstall();
    }

    private String open(AcpServer server, int id) {
        server.receive(JsonRpcMessage.request(id, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        return said.stream().filter(m -> m.path("id").asInt() == id && m.path("result").has("sessionId")).findFirst().orElseThrow()
            .path("result").path("sessionId").asText();
    }

    /** The names and groups of the last command list the session was sent. */
    private List<String> lastAdvertised(String sessionId) {
        List<JsonNode> lists = said.stream().filter(m -> "session/update".equals(m.path("method").asText())
            && sessionId.equals(m.path("params").path("sessionId").asText())
            && "available_commands_update".equals(m.path("params").path("update").path("sessionUpdate").asText()))
            .map(m -> m.path("params").path("update").path("availableCommands")).toList();
        assertFalse(lists.isEmpty(), "no available_commands_update was sent to the session: " + said);
        List<String> named = new ArrayList<>();
        lists.get(lists.size() - 1).forEach(c -> named.add(c.path("name").asText() + "@" + c.path("_meta").path("jawata/group").asText()));
        return named;
    }

    @Test
    @DisplayName("a new session under the claude-code program is sent compact in group utility, with the seats and skills it had before")
    void aNewSessionOfTheClaudeProgramGetsCompact() {
        brain.program = "claude-code";
        AcpServer server = server();
        try {
            List<String> advertised = lastAdvertised(open(server, 1));
            assertTrue(advertised.contains("compact@utility"), "THE CLAIM: compact in group utility was not advertised: " + advertised);
            assertTrue(advertised.contains("refactor@seat") && advertised.contains("review@skill"), "the engine's seats and skills went missing: " + advertised);
        } finally {
            server.closed();
        }
    }

    @Test
    @DisplayName("under another program the session's command list holds no compact")
    void anotherProgramGetsNoCompact() {
        brain.program = "codex";
        AcpServer server = server();
        try {
            List<String> advertised = lastAdvertised(open(server, 1));
            assertFalse(advertised.stream().anyMatch(name -> name.startsWith("compact@")), "compact was advertised under codex: " + advertised);
        } finally {
            server.closed();
        }
    }

    @Test
    @DisplayName("changing main's program to claude-code sends a further list with compact, and away from it a further list without it")
    void changingTheProgramChangesTheList() {
        brain.program = "codex";
        AcpServer server = server();
        try {
            String session = open(server, 1);
            ObjectNode toClaude = JSON.createObjectNode().put("sessionId", session).put("configId", AcpServer.PRINCIPAL_BRAIN).put("value", "claude-code");
            server.receive(JsonRpcMessage.request(2, "session/set_config_option", toClaude), Channel.HOST);
            assertTrue(lastAdvertised(session).contains("compact@utility"), "no list with compact was sent after the switch to claude-code");

            ObjectNode toCodex = JSON.createObjectNode().put("sessionId", session).put("configId", AcpServer.PRINCIPAL_BRAIN).put("value", "codex");
            server.receive(JsonRpcMessage.request(3, "session/set_config_option", toCodex), Channel.HOST);
            assertFalse(lastAdvertised(session).stream().anyMatch(name -> name.startsWith("compact@")), "compact is still advertised after the switch away");
        } finally {
            server.closed();
        }
    }

    @Test
    @DisplayName("a typed /compact reaches the stand-in program unchanged")
    void aTypedCompactReachesTheProgram() throws InterruptedException {
        brain.program = "claude-code";
        AcpServer server = server();
        try {
            String session = open(server, 1);
            ObjectNode prompt = JSON.createObjectNode().put("sessionId", session);
            prompt.putArray("prompt").addObject().put("type", "text").put("text", "/compact");
            server.receive(JsonRpcMessage.request(4, "session/prompt", prompt), Channel.HOST);
            for (int waited = 0; waited < 5000 && brain.prompts.isEmpty(); waited += 20) {
                Thread.sleep(20);
            }
            assertEquals(List.of("/compact"), brain.prompts, "the program was given something other than the typed /compact");
        } finally {
            server.closed();
        }
    }
}
