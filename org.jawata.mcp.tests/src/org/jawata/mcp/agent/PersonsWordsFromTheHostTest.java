package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.jawata.mcp.execution.PersonsWords;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28h, D57 (j): a release is made only on his word, so what the release tool reads must be what HE typed. The agent face's prompt from
 * the host writes it, under the key the chat's principal brain presents on its tool calls; the same prompt from a hired brain does not.
 */
class PersonsWordsFromTheHostTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("28h D57 (j): his message from the host is recorded for the principal's key, and a brain's prompt on the same session is not")
    void onlyTheHostsPromptIsHisWord() {
        String key = "principal-words-" + System.nanoTime();
        List<JsonNode> said = new ArrayList<>();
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
        ProjectRecord record = ProjectRecord.inMemory();
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.offerProjectRecord(() -> record);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();

        server.receive(prompt(2, session, "Release it"), Channel.HOST);
        ReleaseOrder order = record.releaseOrder().orElseThrow(() -> new AssertionError("his word opened no order: " + PersonsWords.lastSaid(key)));
        assertEquals(ReleaseOrder.State.OPEN, order.state());
        assertEquals(Optional.of("Release it"), PersonsWords.lastSaid(key), "his word was not recorded as his last message");

        server.receive(prompt(3, session, "go on with the work"), Channel.BRAIN);
        assertEquals(Optional.of("Release it"), PersonsWords.lastSaid(key), "a brain's prompt was taken for his word");
        assertEquals(order, record.releaseOrder().orElseThrow(), "a brain's prompt changed the order");

        server.receive(prompt(4, session, "not yet, carry on"), Channel.HOST);
        assertEquals(Optional.of("not yet, carry on"), PersonsWords.lastSaid(key), "his later message was not recorded");
        assertEquals(order, record.releaseOrder().orElseThrow(), "a later message of his that is not the word changed the order");
    }

    @Test
    @DisplayName("28h C26 (architect finding 21): a message that only mentions a release is not the order to release; the command and the bare word are")
    void aSentenceAboutAReleaseIsNotTheOrder() {
        for (String ordered : List.of("release", "Release it", "RELEASE.", "/release", "/release v4.6.8", "release now", "please release it", "release it now", "please release it now", "release 4.6.8")) {
            assertTrue(PersonsWords.isReleaseWord(ordered), "'" + ordered + "' is the order and was not taken as it");
        }
        for (String mentioned : List.of("do not release yet", "don't release", "release notes look wrong, fix them", "is it ready to release?", "fix this, then we can release",
            "the log says: release failed", "not now, release later")) {
            assertFalse(PersonsWords.isReleaseWord(mentioned), "'" + mentioned + "' only mentions a release and was taken as the order");
        }
    }

    private static JsonRpcMessage prompt(int id, String session, String text) {
        ObjectNode params = JSON.createObjectNode().put("sessionId", session);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        return JsonRpcMessage.request(id, "session/prompt", params);
    }
}
