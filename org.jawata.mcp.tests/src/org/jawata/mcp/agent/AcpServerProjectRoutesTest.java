package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, step 1.4 part 1.4c-2: the ACP face routes the project record's snapshot, his commands and its changed news, and decides nothing:
 * the channel a request arrived on is handed to the record, which refuses what is not his.
 */
class AcpServerProjectRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** What the server sent, every message as the host would read it. */
    private final List<JsonNode> said = new CopyOnWriteArrayList<>();

    private AcpServer serverOver(ProjectRecord record) {
        AcpServer server = new AcpServer((prompt, chunks) -> chunks.accept("ok"), List::of, message -> said.add(JSON.valueToTree(message)),
            TurnBoundary.open(), AgentRecorder.off(), null);
        if (record != null) {
            server.offerProjectRecord(() -> record);
        }
        return server;
    }

    private ProjectRecord recordWithOneStage() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28j").addStage("1", "", "One", "from the plan");
        return record;
    }

    private JsonNode answerTo(int id) {
        return said.stream().filter(message -> message.has("id") && message.path("id").asInt(-1) == id).findFirst().orElseThrow();
    }

    private static JsonRpcMessage markRequest(int id, String name) {
        ObjectNode params = JSON.createObjectNode().put("name", name);
        params.putObject("arguments").put("sprint", "28j").put("stage", "1");
        return JsonRpcMessage.request(id, "_jawata/project/command", params);
    }

    private static boolean markedStageOne(ProjectRecord record) {
        return record.sprint("28j").orElseThrow().stages().get(0).toDo().marked();
    }

    /** The sessions the server opened, by id, each told by its own {@code session/new}. */
    private String openSession(AcpServer server, int id) {
        server.receive(JsonRpcMessage.request(id, "session/new", JSON.createObjectNode().put("cwd", "/workspace")));
        return answerTo(id).path("result").path("sessionId").asText();
    }

    /** How many times the {@code jawata/project} news was sent to the session. */
    private long projectNewsTo(String sessionId) {
        return said.stream().filter(message -> "session/update".equals(message.path("method").asText()))
            .filter(message -> sessionId.equals(message.path("params").path("sessionId").asText()))
            .filter(message -> message.path("params").path("update").path("_meta").has("jawata/project")).count();
    }

    @Test
    @DisplayName("the snapshot request answers format 1 of the record handed to it")
    void theSnapshotRequestAnswersFormatOne() {
        ProjectRecord record = recordWithOneStage();
        AcpServer server = serverOver(record);

        server.receive(JsonRpcMessage.request(7, "_jawata/project/snapshot", JSON.createObjectNode()));

        JsonNode result = answerTo(7).path("result");
        assertEquals(1, result.path("format").asInt());
        assertEquals("28j", result.path("sprints").get(0).path("name").asText());
        assertEquals(ProjectSnapshot.of(record).toString(), result.toString());
    }

    @Test
    @DisplayName("the command request from the person's channel applies mark and answers ok")
    void aMarkFromHostIsApplied() {
        ProjectRecord record = recordWithOneStage();
        AcpServer server = serverOver(record);

        server.receive(markRequest(8, "mark"), Channel.HOST);

        assertTrue(answerTo(8).path("result").path("ok").asBoolean());
        assertTrue(markedStageOne(record));
    }

    @Test
    @DisplayName("the same command request from a channel that is not the person's is refused and the record is unchanged")
    void aMarkFromAnotherChannelIsRefused() {
        ProjectRecord record = recordWithOneStage();
        AcpServer server = serverOver(record);

        server.receive(markRequest(9, "mark"), Channel.BRAIN);

        JsonNode result = answerTo(9).path("result");
        assertFalse(result.path("ok").asBoolean(true));
        assertFalse(result.path("refused").asText().isEmpty());
        assertFalse(markedStageOne(record));
    }

    @Test
    @DisplayName("an unknown command name is answered as refused and the refusal names it")
    void anUnknownCommandIsRefusedByName() {
        AcpServer server = serverOver(recordWithOneStage());

        server.receive(markRequest(10, "frobnicate"), Channel.HOST);

        JsonNode result = answerTo(10).path("result");
        assertFalse(result.path("ok").asBoolean(true));
        assertTrue(result.path("refused").asText().contains("frobnicate"), result.toString());
    }

    @Test
    @DisplayName("a change to the record sends the jawata/project news to each of two open sessions, and none after the connection closed")
    void aChangeIsToldToEverySessionUntilTheConnectionCloses() {
        ProjectRecord record = recordWithOneStage();
        AcpServer server = serverOver(record);
        String first = openSession(server, 1);
        String second = openSession(server, 2);
        assertEquals(0, projectNewsTo(first) + projectNewsTo(second));

        record.sprint("28j").orElseThrow().addStage("2", "", "Two", "from the plan");

        assertEquals(1, projectNewsTo(first));
        assertEquals(1, projectNewsTo(second));
        JsonNode news = said.stream().filter(message -> message.path("params").path("update").path("_meta").has("jawata/project")).findFirst()
            .orElseThrow().path("params").path("update");
        assertEquals("session_info_update", news.path("sessionUpdate").asText());
        assertTrue(news.path("_meta").path("jawata/project").path("changed").asBoolean());

        server.closed();
        record.sprint("28j").orElseThrow().addStage("3", "", "Three", "from the plan");

        assertEquals(1, projectNewsTo(first));
        assertEquals(1, projectNewsTo(second));
    }

    @Test
    @DisplayName("with no record offered both requests are refused saying the engine has no project record, and nothing else is sent")
    void withNoRecordTheRequestsAreRefused() {
        AcpServer server = serverOver(null);

        server.receive(JsonRpcMessage.request(11, "_jawata/project/snapshot", JSON.createObjectNode()));
        server.receive(markRequest(12, "mark"), Channel.HOST);

        JsonNode snapshot = answerTo(11);
        assertTrue(snapshot.path("result").isMissingNode(), snapshot.toString());
        assertTrue(snapshot.path("error").path("message").asText().contains("no project record"), snapshot.toString());
        JsonNode command = answerTo(12).path("result");
        assertFalse(command.path("ok").asBoolean(true));
        assertTrue(command.path("refused").asText().contains("no project record"), command.toString());
        assertEquals(2, said.size(), said.toString());
    }
}
