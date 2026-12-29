package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes 28hb-74 (a): a brain that takes a conversation over is handed the turns the server holds when the recording setting wrote none of
 * them to the transcript lane. What a brain is handed is read from a brain that logs its {@code reopen} calls, the way AgentHistoryTest reads it.
 */
class ABrainSwitchOfAnUnrecordedConversationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String REGISTRY = "{\"claude-code\":{\"command\":[\"claude-agent-acp\"],\"vendor\":\"anthropic\"},"
        + "\"codex\":{\"command\":[\"codex-acp\"],\"vendor\":\"openai\"}}";

    private final List<String> handed = new ArrayList<>();
    private final List<JsonNode> said = new ArrayList<>();

    /**
     * The servers of this class hand their turns to the shared door, which keeps them as its context; the next class on the same JVM
     * must not feed them.
     */
    @AfterEach
    void resetTheSharedDoor() {
        CompletionDoor.shared().contextResumed("", "");
    }

    /** A brain that answers ANSWERWORD and logs each conversation it is handed as {@code conversation | question>answer;...}. */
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

    private AcpServer serverOver(AgentRecorder recorder) {
        AcpServer server = new AcpServer(loggingBrain(), List::of, m -> said.add(JSON.valueToTree(m)), TurnBoundary.open(), recorder, null);
        server.offerBrains(() -> REGISTRY);
        return server;
    }

    private String open(AcpServer server, int id) {
        said.clear();
        server.receive(JsonRpcMessage.request(id, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    private void prompt(AcpServer server, String session, String text) {
        ObjectNode params = JSON.createObjectNode().put("sessionId", session);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        server.receive(JsonRpcMessage.request(9, "session/prompt", params));
    }

    private void switchToCodex(AcpServer server, String session) {
        server.receive(JsonRpcMessage.request(5, "session/set_config_option", JSON.createObjectNode().put("sessionId", session)
            .put("configId", AcpServer.PRINCIPAL_BRAIN).put("value", "codex")));
    }

    /** A lane that keeps nothing and answers every recall with one turn of its own: LANEQUESTION and LANEANSWER. */
    private static ToolCalls aLaneHoldingOneTurn() {
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                if ("recall".equals(arguments.path("kind").asText())) {
                    return ToolResponse.success(Map.of("turns", List.of(Map.of("his", List.of("LANEQUESTION"), "agent", List.of("LANEANSWER"),
                        "tools", List.of()))));
                }
                return ToolResponse.success(Map.of("appended", "stored"));
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    @Test
    @DisplayName("(a) with recording off, a finished principal turn is held by the server, and a switch of brain hands the new brain that turn")
    void aSwitchHandsTheTurnTheServerHolds() {
        AcpServer server = serverOver(AgentRecorder.off());
        String session = open(server, 1);
        prompt(server, session, "QUESTIONWORD");

        switchToCodex(server, session);

        assertEquals(List.of(session + " | QUESTIONWORD>ANSWERWORD"), handed, "THE CLAIM: the new brain was handed nothing of a conversation the recorder did not write");
    }

    @Test
    @DisplayName("(a) with recording off, a turn of a conversation that comes back after another one is handed to the brain from the held turns")
    void aConversationComingBackIsHandedItsHeldTurns() {
        AcpServer server = serverOver(AgentRecorder.off());
        String a = open(server, 1);
        prompt(server, a, "Q1");
        prompt(server, a, "Q2");
        String b = open(server, 2);
        prompt(server, b, "QB");
        prompt(server, a, "Q3");

        assertEquals(List.of(b + " | ", a + " | Q1>ANSWERWORD;Q2>ANSWERWORD"), handed,
            "THE CLAIM: the brain coming back into a conversation was handed nothing of the turns the server held");
    }

    @Test
    @DisplayName("(b) CONTROL: with recording on, the turns the lane holds are the ones handed over, as before")
    void theRecordersTurnsAreUsedWhenThereAreSome() {
        AcpServer server = serverOver(new AgentRecorder(aLaneHoldingOneTurn(), AgentRecorder.Depth.ALL));
        String session = open(server, 1);
        prompt(server, session, "QUESTIONWORD");

        switchToCodex(server, session);

        // the lane answers a turn from the first prompt on, so the first prompt hands it over too; the switch hands it over once more
        assertEquals(session + " | LANEQUESTION>LANEANSWER", handed.get(handed.size() - 1), "the lane's own turns were not the ones handed over");
    }

    @Test
    @DisplayName("(c) the turns held are bounded: the 21st turn of a conversation drops its first")
    void aConversationKeepsItsLastTwentyTurns() {
        AgentRecorder held = AgentRecorder.off();
        for (int i = 1; i <= 21; i++) {
            held.record(AgentRecorder.Level.PRINCIPAL, new PrincipalSession("c", "", false), "k" + i, "q" + i, "answer", List.of());
        }

        List<AgentRecorder.Turn> kept = held.turns("c");

        assertEquals(20, kept.size(), "a conversation holds its last twenty turns");
        assertEquals("q2", kept.get(0).his().get(0), "the first turn was not the one dropped");
        assertEquals("q21", kept.get(19).his().get(0));
    }

    @Test
    @DisplayName("(c) the turns held are bounded: the 51st conversation drops the oldest, and a conversation never held has no turns")
    void theServerKeepsAtMostFiftyConversations() {
        AgentRecorder held = AgentRecorder.off();
        for (int i = 1; i <= 51; i++) {
            held.record(AgentRecorder.Level.PRINCIPAL, new PrincipalSession("conv" + i, "", false), "k" + i, "q", "answer", List.of());
        }

        assertTrue(held.turns("conv1").isEmpty(), "the oldest conversation was not dropped");
        assertEquals(1, held.turns("conv2").size());
        assertEquals(1, held.turns("conv51").size());
        assertTrue(held.turns("never-held").isEmpty(), "CONTROL: a conversation never held has turns");
    }

    @Test
    @DisplayName("(d) a conversation with no turn at all and none recorded hands nothing: the brain is not reopened")
    void aConversationWithNothingHandsNothing() {
        AcpServer server = serverOver(AgentRecorder.off());
        String session = open(server, 1);

        switchToCodex(server, session);

        assertEquals(List.of(), handed, "a brain was reopened on a conversation that had no turn");
    }
}
