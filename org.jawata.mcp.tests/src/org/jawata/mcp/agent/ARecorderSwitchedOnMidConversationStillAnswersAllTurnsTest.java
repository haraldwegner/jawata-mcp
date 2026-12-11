package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-130: with the recording setting switched on in the middle of a conversation the transcript lane holds only the turns since the switch,
 * so a brain that takes the conversation over must still be handed every turn the server ran, in order, and not the lane's partial copy.
 * What a brain is handed is read from a brain that logs its {@code reopen} calls, the way ABrainSwitchOfAnUnrecordedConversationTest reads it.
 */
class ARecorderSwitchedOnMidConversationStillAnswersAllTurnsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String REGISTRY = "{\"claude-code\":{\"command\":[\"claude-agent-acp\"],\"vendor\":\"anthropic\"},"
        + "\"codex\":{\"command\":[\"codex-acp\"],\"vendor\":\"openai\"}}";

    private final List<String> handed = new ArrayList<>();
    private final List<JsonNode> said = new ArrayList<>();

    private AgentBrain loggingBrain() {
        return new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                chunks.accept("ANSWERWORD");
            }

            @Override
            public boolean useBrain(String registry, String name) {
                return true;
            }

            @Override
            public void reopen(String conversation, List<AgentRecorder.Turn> turns) {
                handed.add(conversation + " | " + String.join(";", turns.stream()
                    .map(turn -> String.join("", turn.his()) + ">" + String.join("", turn.agent())).toList()));
            }
        };
    }

    /** A lane that keeps the turns appended to it only while it is switched on, and answers a recall with the turns it kept. */
    private static ToolCalls aLaneSwitchedOnLater(AtomicBoolean on, List<Map<String, Object>> kept) {
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                if ("recall".equals(arguments.path("kind").asText())) {
                    return ToolResponse.success(Map.of("turns", List.copyOf(kept)));
                }
                if (on.get()) {
                    kept.add(Map.of("his", List.of(arguments.path("his").asText()), "agent", List.of(arguments.path("agent").asText()), "tools", List.of()));
                }
                return ToolResponse.success(Map.of("appended", "stored"));
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    private void prompt(AcpServer server, String session, String text) {
        ObjectNode params = JSON.createObjectNode().put("sessionId", session);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        server.receive(JsonRpcMessage.request(9, "session/prompt", params));
    }

    @Test
    @DisplayName("28hb-130: recording switched on before the fourth of five turns, a brain taking the conversation over is handed all five turns in order")
    void aBrainIsHandedAllFiveTurnsWhenRecordingStartedAtTheFourth() {
        AtomicBoolean recording = new AtomicBoolean(false);
        AcpServer server = new AcpServer(loggingBrain(), List::of, m -> said.add(JSON.valueToTree(m)), TurnBoundary.open(),
            new AgentRecorder(aLaneSwitchedOnLater(recording, new ArrayList<>()), AgentRecorder.Depth.ALL), null);
        server.offerBrains(() -> REGISTRY);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String session = said.stream().filter(m -> m.has("id") && m.get("id").asInt() == 1).findFirst().orElseThrow().path("result").path("sessionId").asText();
        for (int turn = 1; turn <= 5; turn++) {
            if (turn == 4) {
                recording.set(true);
            }
            prompt(server, session, "Q" + turn);
        }

        server.receive(JsonRpcMessage.request(5, "session/set_config_option", JSON.createObjectNode().put("sessionId", session)
            .put("configId", AcpServer.PRINCIPAL_BRAIN).put("value", "codex")));

        assertEquals(session + " | Q1>ANSWERWORD;Q2>ANSWERWORD;Q3>ANSWERWORD;Q4>ANSWERWORD;Q5>ANSWERWORD", handed.get(handed.size() - 1),
            "THE CLAIM: the brain taking the conversation over was not handed all five turns, in order");
    }
}
