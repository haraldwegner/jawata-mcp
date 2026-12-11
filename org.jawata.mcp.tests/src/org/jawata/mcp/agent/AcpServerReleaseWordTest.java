package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, step 1.9 (a), I2: the person's typed release word, arriving on the host's prompt path, gives the chat's project record his one release
 * order; the same word on any other path, and any text that is not the word, gives none.
 */
class AcpServerReleaseWordTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** What the server sent, every message as the host would read it. */
    private final List<JsonNode> said = new CopyOnWriteArrayList<>();

    /** A server whose principal brain presents its own key on its tool calls, as the real one does, over the record. */
    private AcpServer serverOver(ProjectRecord record) {
        String key = "release-word-" + System.nanoTime();
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                chunks.accept("ok");
            }

            @Override
            public Optional<String> toolSessionKey() {
                return Optional.of(key);
            }
        };
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.offerProjectRecord(() -> record);
        return server;
    }

    /** A server whose principal brain presents no tool-session key at all, over the record. */
    private AcpServer keylessServerOver(ProjectRecord record) {
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                chunks.accept("ok");
            }

            @Override
            public Optional<String> toolSessionKey() {
                return Optional.empty();
            }
        };
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.offerProjectRecord(() -> record);
        return server;
    }

    private String openSession(AcpServer server) {
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/workspace")));
        return answerTo(1).path("result").path("sessionId").asText();
    }

    private JsonNode answerTo(int id) {
        return said.stream().filter(message -> message.has("id") && message.path("id").asInt(-1) == id).findFirst().orElseThrow();
    }

    private void typed(AcpServer server, String session, int id, String text, Channel from) {
        ObjectNode params = JSON.createObjectNode().put("sessionId", session);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        server.receive(JsonRpcMessage.request(id, "session/prompt", params), from);
    }

    @Test
    @DisplayName("28i 1.9 I2: a host-typed release word that names a tag leaves one OPEN order, how TYPED_WORD, whose release stage is the tag")
    void aTypedReleaseWordWithATagOpensTheOrder() {
        ProjectRecord record = ProjectRecord.inMemory();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, "release v1.2.3", Channel.HOST);

        ReleaseOrder order = record.releaseOrder().orElseThrow(() -> new AssertionError("no release order was opened"));
        assertEquals(ReleaseOrder.State.OPEN, order.state());
        assertEquals(ReleaseOrder.How.TYPED_WORD, order.how());
        assertEquals("v1.2.3", order.releaseStage());
    }

    @Test
    @DisplayName("28i 1.9 I4a2: a host-typed release word opens the order also when the brain presents no tool-session key")
    void aTypedReleaseWordOpensTheOrderWithoutAToolSessionKey() {
        ProjectRecord record = ProjectRecord.inMemory();
        AcpServer server = keylessServerOver(record);
        String session = openSession(server);

        typed(server, session, 2, "release v1.2.3", Channel.HOST);

        ReleaseOrder order = record.releaseOrder().orElseThrow(() -> new AssertionError("no release order was opened for a brain with no key"));
        assertEquals(ReleaseOrder.State.OPEN, order.state());
        assertEquals(ReleaseOrder.How.TYPED_WORD, order.how());
        assertEquals("v1.2.3", order.releaseStage());
    }

    @Test
    @DisplayName("28i 1.9 I2: a host-typed release word that names no tag leaves one OPEN order whose release stage is the empty string")
    void aTypedReleaseWordWithoutATagOpensTheOrderWithNoStage() {
        ProjectRecord record = ProjectRecord.inMemory();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, "release", Channel.HOST);

        ReleaseOrder order = record.releaseOrder().orElseThrow(() -> new AssertionError("no release order was opened"));
        assertEquals(ReleaseOrder.State.OPEN, order.state());
        assertEquals(ReleaseOrder.How.TYPED_WORD, order.how());
        assertEquals("", order.releaseStage());
    }

    @Test
    @DisplayName("28i 1.9 I2: a second release word while an order is OPEN leaves exactly the first order, and the prompt still answers")
    void aSecondReleaseWordLeavesTheFirstOrder() {
        ProjectRecord record = ProjectRecord.inMemory();
        AcpServer server = serverOver(record);
        String session = openSession(server);
        typed(server, session, 2, "release v1.2.3", Channel.HOST);
        ReleaseOrder first = record.releaseOrder().orElseThrow(() -> new AssertionError("CONTROL: the first word opened no order"));

        typed(server, session, 3, "release v9.9.9", Channel.HOST);

        assertEquals(first, record.releaseOrder().orElseThrow());
        JsonNode answer = answerTo(3);
        assertFalse(answer.has("error"), answer.toString());
        assertEquals("end_turn", answer.path("result").path("stopReason").asText(), answer.toString());
    }

    @Test
    @DisplayName("28i 1.9 I2: a host-typed text that is not a release word leaves the record with no release order")
    void aTextThatIsNotTheWordOpensNoOrder() {
        ProjectRecord record = ProjectRecord.inMemory();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, "go on", Channel.HOST);
        typed(server, session, 3, "release notes look wrong, fix them", Channel.HOST);

        assertTrue(record.releaseOrder().isEmpty(), record.releaseOrder().toString());
    }

    @Test
    @DisplayName("28i 1.9 I2: the release word typed on a channel that is not the host's opens no order")
    void aReleaseWordOnAnotherChannelOpensNoOrder() {
        ProjectRecord record = ProjectRecord.inMemory();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, "release v1.2.3", Channel.BRAIN);

        assertTrue(record.releaseOrder().isEmpty(), record.releaseOrder().toString());
    }
}
