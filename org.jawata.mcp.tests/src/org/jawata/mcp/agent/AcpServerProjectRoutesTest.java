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
        record.addSprint("28j").addStage("1", "", "One", "from the plan", "", false, "");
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
        assertEquals(2, result.path("format").asInt());
        assertEquals("28j", result.path("sprints").get(0).path("name").asText());
        // D2b-2: the route now carries the chat's run block; a connection with no session answers chat null, paused false, mode single
        assertEquals(ProjectSnapshot.of(record, new ProjectSnapshot.RunBlock(null, false, "single")).toString(), result.toString());
    }

    /** The {@code run} block of the snapshot the route answers for a connection, as the host reads it. */
    private JsonNode snapshotRun(AcpServer server, int id) {
        server.receive(JsonRpcMessage.request(id, "_jawata/project/snapshot", JSON.createObjectNode()));
        return answerTo(id).path("result").path("run");
    }

    /** The person sets the option {@code mode} of the session. */
    private void setMode(AcpServer server, String sessionId, String value) {
        server.receive(JsonRpcMessage.request(500, "session/set_config_option",
            JSON.createObjectNode().put("sessionId", sessionId).put("configId", "mode").put("value", value)), Channel.HOST);
    }

    @Test
    @DisplayName("the snapshot of a connection whose chat holds a paused run in Single answers run chat = the session, paused true, mode single")
    void theSnapshotCarriesThePausedRunOfTheChat() {
        AcpServer server = serverOver(recordWithOneStage());
        String chat = openSession(server, 1);
        ServerRunFixture.runOn(server, chat).run().pause();

        JsonNode run = snapshotRun(server, 20);

        assertEquals(chat, run.path("chat").asText());
        assertTrue(run.path("paused").asBoolean(), run.toString());
        assertEquals("single", run.path("mode").asText());
    }

    @Test
    @DisplayName("the snapshot of a connection whose chat holds no run, set to Team, answers run chat null, paused false, mode team")
    void theSnapshotOfAChatWithNoRunInTeam() {
        AcpServer server = serverOver(recordWithOneStage());
        String chat = openSession(server, 1);
        setMode(server, chat, "team");

        JsonNode run = snapshotRun(server, 21);

        assertTrue(run.path("chat").isNull(), run.toString());
        assertFalse(run.path("paused").asBoolean(true), run.toString());
        assertEquals("team", run.path("mode").asText());
    }

    @Test
    @DisplayName("the snapshot of a connection that opened no session answers run chat null, paused false, mode single")
    void theSnapshotWithNoSession() {
        AcpServer server = serverOver(recordWithOneStage());

        JsonNode run = snapshotRun(server, 22);

        assertTrue(run.path("chat").isNull(), run.toString());
        assertFalse(run.path("paused").asBoolean(true), run.toString());
        assertEquals("single", run.path("mode").asText());
    }

    @Test
    @DisplayName("the jawata/project news after the person's run command carries run chat = the session, paused false, the mode as set, and changed true")
    void theNewsAfterTheRunCommandCarriesTheRunBlock() {
        AcpServer server = serverOver(recordWithOneStage());
        String chat = openSession(server, 1);
        setMode(server, chat, "team");
        ServerRunFixture.runOn(server, chat);
        long before = projectNewsTo(chat);

        ServerRunFixture.runCommandOn(server, chat);

        assertTrue(projectNewsTo(chat) > before, "the run command told the project news");
        JsonNode news = said.stream().filter(message -> message.path("params").path("update").path("_meta").has("jawata/project"))
            .reduce((first, second) -> second).orElseThrow().path("params").path("update").path("_meta").path("jawata/project");
        assertTrue(news.path("changed").asBoolean(), news.toString());
        assertEquals(chat, news.path("run").path("chat").asText(), news.toString());
        assertFalse(news.path("run").path("paused").asBoolean(true), news.toString());
        assertEquals("team", news.path("run").path("mode").asText());
    }

    /** The {@code jawata/project} news the server sent to the session, oldest first. */
    private List<JsonNode> projectNewsOf(String sessionId) {
        return said.stream().filter(message -> "session/update".equals(message.path("method").asText()))
            .filter(message -> sessionId.equals(message.path("params").path("sessionId").asText()))
            .filter(message -> message.path("params").path("update").path("_meta").has("jawata/project"))
            .map(message -> message.path("params").path("update").path("_meta").path("jawata/project")).toList();
    }

    /** The last {@code jawata/project} news sent to the session; the test fails when none was sent. */
    private JsonNode lastProjectNewsOf(String sessionId) {
        List<JsonNode> all = projectNewsOf(sessionId);
        assertFalse(all.isEmpty(), "no jawata/project news was sent");
        return all.get(all.size() - 1);
    }

    /** The person's ordinary message to the session, on the person's channel. */
    private void personSays(AcpServer server, String sessionId, String text) {
        ObjectNode params = JSON.createObjectNode().put("sessionId", sessionId);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        server.receive(JsonRpcMessage.request(600, "session/prompt", params), Channel.HOST);
    }

    @Test
    @DisplayName("D2b-3: the person's first run command on a chat that holds no run: the last news after it carries run chat = the session, paused false")
    void theNewsOfTheFirstRunCommandCarriesTheStartedRun() {
        AcpServer server = serverOver(recordWithOneStage());
        String chat = openSession(server, 1);
        assertEquals(null, server.sessionById(chat).run(), "CONTROL: the chat holds no run");
        said.clear();

        ServerRunFixture.runCommandOn(server, chat);

        JsonNode run = lastProjectNewsOf(chat).path("run");
        assertEquals(chat, run.path("chat").asText(), run.toString());
        assertFalse(run.path("paused").asBoolean(true), run.toString());
    }

    @Test
    @DisplayName("D2b-3: the person's ordinary message in Single while the run is held: the last news after the turn carries paused true; his go on then: paused false")
    void theNewsFollowsThePauseAndTheGoOn() {
        AcpServer server = serverOver(recordWithOneStage());
        String chat = openSession(server, 1);
        ServerRunFixture.runOn(server, chat);
        said.clear();

        personSays(server, chat, "hello");

        assertTrue(lastProjectNewsOf(chat).path("run").path("paused").asBoolean(), lastProjectNewsOf(chat).toString());
        said.clear();

        personSays(server, chat, "go on");

        JsonNode run = lastProjectNewsOf(chat).path("run");
        assertFalse(run.path("paused").asBoolean(true), run.toString());
        assertEquals(chat, run.path("chat").asText(), run.toString());
    }

    @Test
    @DisplayName("D2b-3: the mode option set to team and then to single: a news follows each, whose run.mode is that mode")
    void theNewsFollowsTheModeOption() {
        AcpServer server = serverOver(recordWithOneStage());
        String chat = openSession(server, 1);
        said.clear();

        setMode(server, chat, "team");

        assertEquals("team", lastProjectNewsOf(chat).path("run").path("mode").asText());
        said.clear();

        setMode(server, chat, "single");

        assertEquals("single", lastProjectNewsOf(chat).path("run").path("mode").asText());
    }

    @Test
    @DisplayName("D2b-3: a session with no run and the mode option set: the news carries chat null")
    void theNewsOfTheModeOptionOfASessionWithNoRunCarriesChatNull() {
        AcpServer server = serverOver(recordWithOneStage());
        String chat = openSession(server, 1);
        said.clear();

        setMode(server, chat, "team");

        JsonNode run = lastProjectNewsOf(chat).path("run");
        assertTrue(run.path("chat").isNull(), run.toString());
        assertEquals("team", run.path("mode").asText());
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

        record.sprint("28j").orElseThrow().addStage("2", "", "Two", "from the plan", "", false, "");

        assertEquals(1, projectNewsTo(first));
        assertEquals(1, projectNewsTo(second));
        JsonNode news = said.stream().filter(message -> message.path("params").path("update").path("_meta").has("jawata/project")).findFirst()
            .orElseThrow().path("params").path("update");
        assertEquals("session_info_update", news.path("sessionUpdate").asText());
        assertTrue(news.path("_meta").path("jawata/project").path("changed").asBoolean());

        server.closed();
        record.sprint("28j").orElseThrow().addStage("3", "", "Three", "from the plan", "", false, "");

        assertEquals(1, projectNewsTo(first));
        assertEquals(1, projectNewsTo(second));
    }

    @Test
    @DisplayName("release_order sent over the route from the person's channel is answered ok false as an unknown command, listing his commands, and opens no order")
    void releaseOrderOverTheRouteIsRefusedAsUnknownAndOpensNoOrder() {
        ProjectRecord record = recordWithOneStage();
        ObjectNode chosen = JSON.createObjectNode().put("sprint", "28j").put("stage", "1");
        assertTrue(record.command(Channel.HOST, "mark", chosen).path("ok").asBoolean());
        assertTrue(record.command(Channel.HOST, "release_yes", chosen).path("ok").asBoolean());
        AcpServer server = serverOver(record);

        server.receive(markRequest(13, "release_order"), Channel.HOST);

        JsonNode result = answerTo(13).path("result");
        assertFalse(result.path("ok").asBoolean(true), result.toString());
        assertTrue(result.path("refused").asText().startsWith("no command named release_order; his commands are "), result.toString());
        assertFalse(result.path("refused").asText().replace("no command named release_order", "").contains("release_order"), result.toString());
        assertTrue(record.releaseOrder().isEmpty(), "an order was opened");
    }

    @Test
    @DisplayName("release_order sent over the route from a channel that is not the person's is refused and opens no order")
    void releaseOrderOverTheRouteFromAnotherChannelOpensNoOrder() {
        ProjectRecord record = recordWithOneStage();
        AcpServer server = serverOver(record);

        server.receive(markRequest(14, "release_order"), Channel.BRAIN);

        JsonNode result = answerTo(14).path("result");
        assertFalse(result.path("ok").asBoolean(true), result.toString());
        assertFalse(result.path("refused").asText().isEmpty(), result.toString());
        assertTrue(record.releaseOrder().isEmpty(), "an order was opened");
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

    @Test
    @DisplayName("28i R1.1 E7: use_plans_folder over the route is refused while a chat of the connection holds a run, here a paused one, and is applied over a connection whose chat holds none and after the connection with the run has ended")
    void usePlansFolderOverTheRouteIsRefusedWhileAChatHoldsARun(@org.junit.jupiter.api.io.TempDir java.nio.file.Path named) {
        ObjectNode params = JSON.createObjectNode().put("name", "use_plans_folder");
        params.putObject("arguments").put("path", named.toString());
        ProjectRecord record = recordWithOneStage();
        AcpServer server = serverOver(record);
        ServerRunFixture.runOn(server, openSession(server, 1)).run().pause();
        ProjectRecord another = recordWithOneStage();
        AcpServer withoutARun = serverOver(another);
        openSession(withoutARun, 2);

        server.receive(JsonRpcMessage.request(30, "_jawata/project/command", params), Channel.HOST);
        boolean stayed = record.plansFolder().isEmpty();
        withoutARun.receive(JsonRpcMessage.request(31, "_jawata/project/command", params), Channel.HOST);
        server.closed();
        JsonNode afterTheConnectionEnded = record.command(Channel.HOST, "use_plans_folder", params.path("arguments"));

        JsonNode whileARunExists = answerTo(30).path("result");
        assertFalse(whileARunExists.path("ok").asBoolean(true), whileARunExists.toString());
        assertTrue(whileARunExists.path("refused").asText().contains("while a run exists"), whileARunExists.toString());
        assertTrue(stayed, "the record was moved under the run");
        assertTrue(answerTo(31).path("result").path("ok").asBoolean(), "the CONTROL: over a connection whose chat holds no run the record moves: " + answerTo(31));
        assertEquals(java.util.Optional.of(named), another.plansFolder());
        assertTrue(afterTheConnectionEnded.path("ok").asBoolean(), "a connection that has ended holds no run any more: " + afterTheConnectionEnded);
    }
}
