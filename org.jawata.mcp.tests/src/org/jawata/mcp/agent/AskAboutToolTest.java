package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes, 2d fix round, FX-E4, instruction 2: the host connection is the asker that puts a call of the resident's shell to the person,
 * as {@code session/request_permission} with the id {@code jawata-tool-N}. The brain's wire thread waits for the answer; the person's response is
 * read by the connection's own thread ({@code AgentFace.runsAtOnce} lets a response, which has no method, act at once beside a running prompt),
 * so the thread that waits is never the thread that completes the wait.
 */
class AskAboutToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String COMMAND = "mvn -q verify";

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private AcpServer server;
    private long minutesBefore;
    private TimeUnit unitBefore;

    @BeforeEach
    void openAConnection() {
        minutesBefore = AcpServer.TOOL_ANSWER_MINUTES;
        unitBefore = AcpServer.toolAnswerUnit;
        server = connection(said);
    }

    @AfterEach
    void putBackWhatWasChanged() {
        AcpServer.TOOL_ANSWER_MINUTES = minutesBefore;
        AcpServer.toolAnswerUnit = unitBefore;
        server.closed();
        AcpBrainSession.askThePersonWith(null);
        workers.shutdownNow();
    }

    /** A connection over a brain that says nothing, with one chat opened on it; what it sends the host goes to {@code into}. */
    private static AcpServer connection(List<JsonNode> into) {
        AgentBrain silent = (prompt, chunks) -> { };
        AcpServer opened = new AcpServer(silent, List::of, message -> into.add(JSON.valueToTree(message)));
        opened.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        return opened;
    }

    /** The {@code toolCall} the brain's permission request carries for a call of the resident's shell. */
    private static JsonNode shellCall() {
        ObjectNode call = JSON.createObjectNode().put("toolCallId", "t1").put("title", "mcp__jawata__shell");
        call.putObject("rawInput").put("command", COMMAND);
        return call;
    }

    /** The asker this connection installed, which the brain's wire thread would call. */
    private static AcpBrainSession.ToolAsker theInstalledAsker() {
        AcpBrainSession.ToolAsker asker = AcpBrainSession.installedAsker();
        assertNotNull(asker, "the connection installed no asker");
        return asker;
    }

    /** Calls the asker on a worker thread, as the brain's wire thread does, and answers at once with what it will return. */
    private Future<Optional<Boolean>> askOnAWorker(AcpBrainSession.ToolAsker asker) {
        return workers.submit(() -> asker.allows(shellCall()));
    }

    /** Waits for the one {@code session/request_permission} whose id starts {@code jawata-tool-} and returns it. */
    private static JsonNode theQuestion(List<JsonNode> from) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            for (JsonNode m : from) {
                if ("session/request_permission".equals(m.path("method").asText()) && m.path("id").asText().startsWith("jawata-tool-")) {
                    return m;
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no tool question was sent: " + from);
    }

    private void respond(JsonNode question, ObjectNode outcome, Channel from) {
        ObjectNode result = JSON.createObjectNode();
        result.set("outcome", outcome);
        server.receive(JsonRpcMessage.successResponse(question.path("id").asText(), result), from);
    }

    private static ObjectNode selected(String optionId) {
        return JSON.createObjectNode().put("outcome", "selected").put("optionId", optionId);
    }

    @Test
    @DisplayName("FX-E4 (h): the installed asker sends one request_permission with a jawata-tool- id, the command, accept and reject, the marker and no diff block")
    void theAskerPutsTheShellCallToTheHost() throws Exception {
        Future<Optional<Boolean>> asking = askOnAWorker(theInstalledAsker());
        JsonNode question = theQuestion(said);

        assertEquals(1, said.stream().filter(m -> "session/request_permission".equals(m.path("method").asText())).count(), said.toString());
        JsonNode params = question.path("params");
        assertEquals(said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText(),
            params.path("sessionId").asText());
        JsonNode call = params.path("toolCall");
        assertEquals("t1", call.path("toolCallId").asText());
        assertTrue(call.path("title").asText().contains(COMMAND), call.toString());
        assertEquals(COMMAND, call.path("rawInput").path("command").asText(), "the raw input is copied");
        assertEquals("pending", call.path("status").asText());
        assertEquals("execute", call.path("kind").asText());
        assertEquals(1, call.path("content").size(), call.toString());
        assertEquals(COMMAND, call.path("content").get(0).path("content").path("text").asText(), call.toString());
        assertTrue(call.path("content").toString().indexOf("\"diff\"") < 0, "a diff block was sent: " + call);
        assertEquals(2, params.path("options").size());
        assertEquals("accept", params.path("options").get(0).path("optionId").asText());
        assertEquals("allow_once", params.path("options").get(0).path("kind").asText());
        assertEquals("reject", params.path("options").get(1).path("optionId").asText());
        assertEquals("reject_once", params.path("options").get(1).path("kind").asText());
        JsonNode marker = params.path("_meta").path("jawata/toolRequest");
        assertEquals("shell", marker.path("tool").asText(), params.toString());
        assertEquals(COMMAND, marker.path("command").asText(), params.toString());

        respond(question, selected("accept"), Channel.HOST);
        asking.get(10, TimeUnit.SECONDS);
    }

    /** The {@code toolCall} of one call with this id, title and raw input. */
    private static JsonNode callTitled(String id, String title, ObjectNode rawInput) {
        ObjectNode call = JSON.createObjectNode().put("toolCallId", id).put("title", title);
        call.set("rawInput", rawInput);
        return call;
    }

    /** Asks the installed asker about one call on a worker, answers the question with accept, and returns the question. */
    private JsonNode askAboutCall(JsonNode call) throws Exception {
        Future<Optional<Boolean>> asking = workers.submit(() -> theInstalledAsker().allows(call));
        JsonNode question = theQuestionFor(call.path("toolCallId").asText());
        respond(question, selected("accept"), Channel.HOST);
        asking.get(10, TimeUnit.SECONDS);
        return question;
    }

    /** Waits for the one {@code session/request_permission} that answers the call with this id, and returns it. */
    private JsonNode theQuestionFor(String toolCallId) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            for (JsonNode m : said) {
                if ("session/request_permission".equals(m.path("method").asText())
                        && toolCallId.equals(m.path("params").path("toolCall").path("toolCallId").asText())) {
                    return m;
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no question for " + toolCallId + ": " + said);
    }

    /** The target the marker of the question for one call without a command names. */
    private String targetOf(String id, ObjectNode rawInput) throws Exception {
        JsonNode question = askAboutCall(callTitled(id, "mcp__jawata__files", rawInput));
        return question.path("params").path("_meta").path("jawata/toolRequest").path("target").asText();
    }

    @Test
    @DisplayName("P4 (b): a shell call with no command is not put to the person as an empty 'Run the command:' card but under its tool name")
    void aShellCallWithoutACommandNamesItsToolNotAnEmptyCommand() throws Exception {
        JsonNode question = askAboutCall(callTitled("t2", "mcp__jawata__shell", JSON.createObjectNode()));

        JsonNode call = question.path("params").path("toolCall");
        assertTrue(!call.path("title").asText().startsWith("Run the command"), call.toString());
        assertEquals("shell", call.path("title").asText(), call.toString());
        JsonNode marker = question.path("params").path("_meta").path("jawata/toolRequest");
        assertEquals("shell", marker.path("tool").asText(), question.toString());
        assertEquals("", marker.path("command").asText(), question.toString());
    }

    @Test
    @DisplayName("P4 (b): a call of another tool without a command is put with its tool name and its target, and the marker carries the target")
    void aCallOfAnotherToolNamesItsToolAndItsTarget() throws Exception {
        JsonNode question = askAboutCall(callTitled("t3", "mcp__jawata__files", JSON.createObjectNode().put("path", "/w/report.md")));

        JsonNode call = question.path("params").path("toolCall");
        assertTrue(call.path("title").asText().contains("files"), call.toString());
        assertTrue(call.path("title").asText().contains("/w/report.md"), call.toString());
        assertEquals(call.path("title").asText(), call.path("content").get(0).path("content").path("text").asText(), call.toString());
        JsonNode marker = question.path("params").path("_meta").path("jawata/toolRequest");
        assertEquals("files", marker.path("tool").asText(), question.toString());
        assertEquals("", marker.path("command").asText(), question.toString());
        assertEquals("/w/report.md", marker.path("target").asText(), question.toString());
    }

    @Test
    @DisplayName("P4 (b): the target of a call without a command is its path, else its file_path, else its folder, else its pattern")
    void theTargetIsTakenInTheOrderPathFilePathFolderPattern() throws Exception {
        assertEquals("/w/b.md", targetOf("t4", JSON.createObjectNode().put("file_path", "/w/b.md").put("pattern", "x")));
        assertEquals("/w/dir", targetOf("t5", JSON.createObjectNode().put("folder", "/w/dir").put("pattern", "x")));
        assertEquals("needle", targetOf("t6", JSON.createObjectNode().put("pattern", "needle")));
    }

    @Test
    @DisplayName("P4 (b): a shell call with a command keeps its shape, its title as before, and its marker carries no target")
    void aShellCallWithACommandKeepsItsShape() throws Exception {
        JsonNode question = askAboutCall(shellCall());

        assertEquals("Run the command: " + COMMAND, question.path("params").path("toolCall").path("title").asText(), question.toString());
        JsonNode marker = question.path("params").path("_meta").path("jawata/toolRequest");
        assertTrue(!marker.has("target"), question.toString());
    }

    @Test
    @DisplayName("FX-E4 (i): the person's accept makes the asker answer yes, reject makes it answer no")
    void theAnswerOfThePersonIsTheAnswerOfTheAsker() throws Exception {
        Future<Optional<Boolean>> yes = askOnAWorker(theInstalledAsker());
        respond(theQuestion(said), selected("accept"), Channel.HOST);
        assertEquals(Optional.of(true), yes.get(10, TimeUnit.SECONDS));

        said.clear();
        Future<Optional<Boolean>> no = askOnAWorker(theInstalledAsker());
        respond(theQuestion(said), selected("reject"), Channel.HOST);
        assertEquals(Optional.of(false), no.get(10, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("FX-E4 (i2): a cancelled outcome, an option nobody offered and an error response answer nothing")
    void noAnswerIsNoAnswer() throws Exception {
        Future<Optional<Boolean>> cancelled = askOnAWorker(theInstalledAsker());
        respond(theQuestion(said), JSON.createObjectNode().put("outcome", "cancelled"), Channel.HOST);
        assertEquals(Optional.empty(), cancelled.get(10, TimeUnit.SECONDS));

        said.clear();
        Future<Optional<Boolean>> unknown = askOnAWorker(theInstalledAsker());
        respond(theQuestion(said), selected("something-else"), Channel.HOST);
        assertEquals(Optional.empty(), unknown.get(10, TimeUnit.SECONDS));

        said.clear();
        Future<Optional<Boolean>> failed = askOnAWorker(theInstalledAsker());
        server.receive(JsonRpcMessage.errorResponse(theQuestion(said).path("id").asText(), -32000, "the host could not ask", null), Channel.HOST);
        assertEquals(Optional.empty(), failed.get(10, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("FX-E4 (i3): a response that arrives on the brain's own channel does not answer the person's question")
    void theBrainCannotAnswerItsOwnQuestion() throws Exception {
        AcpServer.TOOL_ANSWER_MINUTES = 400;
        AcpServer.toolAnswerUnit = TimeUnit.MILLISECONDS;
        Future<Optional<Boolean>> asking = askOnAWorker(theInstalledAsker());
        respond(theQuestion(said), selected("accept"), Channel.BRAIN);
        assertEquals(Optional.empty(), asking.get(10, TimeUnit.SECONDS), "the brain approved its own call");
    }

    @Test
    @DisplayName("FX-E4 (j): with no response the wait ends, the asker answers nothing and nothing stays pending")
    void noResponseEndsTheWaitAndLeavesNothingPending() throws Exception {
        AcpServer.TOOL_ANSWER_MINUTES = 300;
        AcpServer.toolAnswerUnit = TimeUnit.MILLISECONDS;

        Optional<Boolean> answer = askOnAWorker(theInstalledAsker()).get(10, TimeUnit.SECONDS);

        assertEquals(Optional.empty(), answer);
        assertTrue(server.toolAsks.isEmpty(), "a request stayed pending: " + server.toolAsks.keySet());
    }

    @Test
    @DisplayName("FX-E4 (k): the response to a jawata-tool- request is not handed to the proposal's answer: no verdict and nothing else is sent")
    void theResponseIsNotAProposalVerdict() throws Exception {
        Future<Optional<Boolean>> asking = askOnAWorker(theInstalledAsker());
        JsonNode question = theQuestion(said);
        int sentBefore = said.size();

        respond(question, selected("reject"), Channel.HOST);
        assertEquals(Optional.of(false), asking.get(10, TimeUnit.SECONDS));

        assertEquals(sentBefore, said.size(), "something was sent after the response: " + said.subList(sentBefore, said.size()));
        assertTrue(said.stream().noneMatch(m -> m.toString().contains("verdict")), said.toString());
        assertTrue(server.toolAsks.isEmpty());
    }

    @Test
    @DisplayName("FX-E4 (l): after the connection closes a pending ask answers nothing and the installed asker is no longer this server's")
    void closingTheConnectionEndsThePendingAskAndTakesTheAskerAway() throws Exception {
        Future<Optional<Boolean>> asking = askOnAWorker(theInstalledAsker());
        theQuestion(said);

        server.closed();

        assertEquals(Optional.empty(), asking.get(10, TimeUnit.SECONDS), "a brain stayed waiting after the connection closed");
        assertNull(AcpBrainSession.installedAsker(), "the closed server's asker is still installed");
    }

    @Test
    @DisplayName("FX-E4 (l2): a connection that closes does not take away the asker a later connection installed")
    void anOlderConnectionClosingKeepsTheNewerAsker() throws Exception {
        AcpServer later = connection(new CopyOnWriteArrayList<>());
        AcpBrainSession.ToolAsker theirs = theInstalledAsker();

        server.closed();

        assertSame(theirs, AcpBrainSession.installedAsker(), "the older connection removed the newer one's asker");
        later.closed();
    }
}
