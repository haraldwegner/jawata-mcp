package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * C3 engine P1: the request {@code _jawata/complete/flags} on the host channel sets the two switch flags of the connection,
 * answers an empty result, hands the model flag to the door, and refuses a missing or non-boolean flag as invalid params.
 * What the door was told is read from its model slot: a flip to off releases the loaded model, a flip to on loads it again.
 */
class AcpServerCompletionFlagsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String METHOD = "_jawata/complete/flags";

    private static final class Brain implements AgentBrain {
        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            chunks.accept("ok");
        }
    }

    private static final class Plan implements StepLedger {
        @Override
        public List<Pending> pending(PrincipalSession session) {
            return List.of();
        }

        @Override
        public boolean planKnown(PrincipalSession session) {
            return true;
        }
    }

    private final List<JsonNode> sent = new CopyOnWriteArrayList<>();
    private final List<AcpServer> opened = new ArrayList<>();
    private final CompletionDoor door = new CompletionDoor(() -> null, () -> List.of());
    private int ids = 500;

    /** A server over the test door, its chat counted open on that door and the model loaded. */
    private AcpServer server() {
        AcpServer server = new AcpServer(new Brain(), List::of, message -> sent.add(JSON.valueToTree(message)),
            new TurnBoundary(new Plan(), new AttemptLedger()), AgentRecorder.off(), null);
        server.completionDoor = () -> door;
        opened.add(server);
        door.modelSlot().install(() -> () -> { });
        door.chatOpened(server);
        door.flagsChanged(server, true, true);
        return server;
    }

    @AfterEach
    void closeTheServers() {
        opened.forEach(door::chatClosed);
        opened.forEach(AcpServer::closed);
    }

    private JsonNode answerOf(int id) {
        for (JsonNode message : sent) {
            if (message.path("id").asInt(-1) == id && (message.has("result") || message.has("error"))) {
                return message;
            }
        }
        throw new AssertionError("no answer to request " + id + " was sent");
    }

    private JsonNode ask(AcpServer server, Channel from, ObjectNode params) {
        int id = ++ids;
        server.receive(JsonRpcMessage.request(id, METHOD, params), from);
        return answerOf(id);
    }

    /** The host's flags request answers an empty result and the door is told this connection's model flag, off and on. */
    @Test
    void theFlagsRequestAnswersEmptyAndReachesTheDoorWithTheModelFlag() {
        AcpServer server = server();
        assertTrue(door.modelSlot().isLoaded(), "CONTROL: the model is loaded before the request");

        JsonNode answer = ask(server, Channel.HOST,
            JSON.createObjectNode().put("useList", true).put("useModel", false).put("sessionId", "ignored"));

        assertTrue(answer.has("result"), "" + answer);
        assertEquals(0, answer.path("result").size(), "the result is empty: " + answer);
        assertFalse(door.modelSlot().isLoaded(), "the model flag off must release the model");

        ask(server, Channel.HOST, JSON.createObjectNode().put("useList", false).put("useModel", true));
        assertTrue(door.modelSlot().isLoaded(), "the model flag on must load the model again");
    }

    /** A flag that is missing is refused as invalid params naming the field, and the model stays. */
    @Test
    void aMissingModelFlagIsRefusedNamingTheField() {
        AcpServer server = server();

        JsonNode answer = ask(server, Channel.HOST, JSON.createObjectNode().put("useList", true));

        assertEquals(-32602, answer.path("error").path("code").asInt(), "" + answer);
        assertTrue(answer.path("error").path("message").asText().contains("useModel"), "" + answer);
        assertTrue(door.modelSlot().isLoaded());
    }

    /** A flag that is not a boolean is refused as invalid params naming the field, and the model stays. */
    @Test
    void aFlagThatIsNotABooleanIsRefusedNamingTheField() {
        AcpServer server = server();

        JsonNode answer = ask(server, Channel.HOST, JSON.createObjectNode().put("useList", "yes").put("useModel", false));

        assertEquals(-32602, answer.path("error").path("code").asInt(), "" + answer);
        assertTrue(answer.path("error").path("message").asText().contains("useList"), "" + answer);
        assertTrue(door.modelSlot().isLoaded());
    }

    /** A flags request that is not on the host channel is not a method of that channel, and the model stays. */
    @Test
    void aFlagsRequestOnTheBrainChannelIsNotFound() {
        AcpServer server = server();

        JsonNode answer = ask(server, Channel.BRAIN, JSON.createObjectNode().put("useList", true).put("useModel", false));

        assertEquals(-32601, answer.path("error").path("code").asInt(), "" + answer);
        assertTrue(door.modelSlot().isLoaded());
    }
}
