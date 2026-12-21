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

    /** A server over the record whose brain keeps every prompt it was given. */
    private AcpServer recordingServerOver(ProjectRecord record, List<String> prompts) {
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                prompts.add(prompt);
                chunks.accept("ok");
            }

            @Override
            public Optional<String> toolSessionKey() {
                return Optional.of("release-word-" + System.nanoTime());
            }
        };
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.offerProjectRecord(() -> record);
        return server;
    }

    private static final String REFUSED = "the release order is refused: 28p S1 checkpoint C1 is not audited; nothing was ordered";

    @Test
    @DisplayName("28i R1.1 pre-J S7: a typed release word on a record whose order a checkpoint refuses puts the record's sentence into the brain's prompt, once and unprefixed")
    void aTypedReleaseWordOnARecordWhoseOrderIsRefusedGivesThePersonTheRecordsSentence() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28p").addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        List<String> prompts = new CopyOnWriteArrayList<>();
        AcpServer server = recordingServerOver(record, prompts);
        String session = openSession(server);

        typed(server, session, 2, "release", Channel.HOST);

        assertEquals(1, prompts.size(), prompts.toString());
        String given = prompts.get(0);
        int at = given.indexOf(REFUSED);
        assertTrue(at >= 0, "the brain was not given the record's sentence: " + given);
        assertEquals(-1, given.indexOf(REFUSED, at + 1), "the sentence came more than once: " + given);
        assertEquals("", given.substring(0, at).strip(), "something stands before the sentence: " + given);
        assertTrue(record.releaseOrder().isEmpty(), record.releaseOrder().toString());
    }

    /** The texts of the agent_message_chunk updates the server sent to one chat after the first {@code from} messages, in the order sent. */
    private List<String> agentChunksTo(String session, int from) {
        List<String> texts = new java.util.ArrayList<>();
        for (JsonNode message : said.subList(from, said.size())) {
            JsonNode params = message.path("params");
            if (session.equals(params.path("sessionId").asText()) && "agent_message_chunk".equals(params.path("update").path("sessionUpdate").asText())) {
                texts.add(params.path("update").path("content").path("text").asText());
            }
        }
        return texts;
    }

    @Test
    @DisplayName("28i R1.1 pre-J S10: a typed release word on a record whose order a checkpoint refuses sends the person's chat the record's sentence whole as one agent_message_chunk, before the brain's answer; on a record that accepts it no refusal chunk is sent")
    void aTypedReleaseWordOnARecordWhoseOrderIsRefusedSendsThePersonsChatTheSentenceAsAChunk() {
        ProjectRecord refusing = ProjectRecord.inMemory();
        refusing.addSprint("28p").addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        AcpServer server = recordingServerOver(refusing, new CopyOnWriteArrayList<>());
        String session = openSession(server);

        typed(server, session, 2, "release", Channel.HOST);

        List<String> chunks = agentChunksTo(session, 0);
        assertEquals(1, chunks.stream().filter(text -> text.contains("the release order is refused")).count(), chunks.toString());
        assertEquals(List.of(REFUSED, "ok"), chunks, "the sentence whole, then the brain's answer: " + chunks);

        // the control: a record that accepts the order, in a second session, sends no refusal chunk to its chat
        AcpServer accepting = recordingServerOver(ProjectRecord.inMemory(), new CopyOnWriteArrayList<>());
        accepting.receive(JsonRpcMessage.request(11, "session/new", JSON.createObjectNode().put("cwd", "/workspace")));
        String second = answerTo(11).path("result").path("sessionId").asText();
        assertFalse(second.isEmpty(), "CONTROL: the second session was not opened");
        int mark = said.size();

        typed(accepting, second, 12, "release", Channel.HOST);

        List<String> after = agentChunksTo(second, mark);
        assertEquals(List.of("ok"), after, "CONTROL: the brain's answer did not arrive: " + after);
        assertTrue(after.stream().noneMatch(text -> text.contains("the release order is refused")), after.toString());
    }

    @Test
    @DisplayName("28i R1.1 pre-J S7: a typed release word on a record that accepts the order adds no refusal text to the message")
    void aTypedReleaseWordOnARecordThatAcceptsTheOrderAddsNothing() {
        ProjectRecord record = ProjectRecord.inMemory();
        List<String> prompts = new CopyOnWriteArrayList<>();
        AcpServer server = recordingServerOver(record, prompts);
        String session = openSession(server);

        typed(server, session, 2, "release", Channel.HOST);

        assertTrue(record.releaseOrder().isPresent(), "CONTROL: the order was not opened");
        assertEquals(1, prompts.size(), prompts.toString());
        assertFalse(prompts.get(0).contains("the release order is refused"), prompts.get(0));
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
