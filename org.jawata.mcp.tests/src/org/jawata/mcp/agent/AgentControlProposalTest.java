package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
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
 * Sprint 28h, S9, contract R7: a seat's proposal reaches the host as {@code session/request_permission}. When a hire has ended well and changed
 * files, the person is asked once whether to accept it; the answer is kept on the hire's entry and shown to the host, and the agent changes no
 * file on it. An answer that chose nothing, a hire that changed nothing and a hire that failed ask or record nothing.
 */
class AgentControlProposalTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Counts the connections, so each hire of a test has a tool call id no other test's hire has. */
    private static final java.util.concurrent.atomic.AtomicInteger IDS = new java.util.concurrent.atomic.AtomicInteger();

    /** An agent whose brain runs one hire (planId its own id, seat developer) that ends with the given answer, and the messages it sent the host. */
    private static final class Connection {
        final List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        /** Every prompt the brain was given, in order: the person's own, then what the engine gave it as turns of its own. */
        final List<String> prompts = new java.util.concurrent.CopyOnWriteArrayList<>();
        final AcpServer server;
        /** The tool call id of this connection's hire: its own, because the judgement of a hire is kept by the process-wide registry under that id. */
        final String id = "t" + IDS.incrementAndGet();

        Connection(String answerJson, String status) {
            this(answerJson, status, AgentRecorder.off(), "");
        }

        Connection(String answerJson, String status, AgentRecorder recorder, String workingDirectory) {
            AgentBrain brain = new AgentBrain() {
                @Override
                public void answer(String prompt, Consumer<String> chunks) {
                    answer(prompt, chunks, call -> { });
                }

                @Override
                public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls) {
                    prompts.add(prompt);
                    if (prompts.size() > 1) {
                        chunks.accept("ok");
                        return;
                    }
                    ObjectNode started = JSON.createObjectNode().put("sessionUpdate", "tool_call").put("toolCallId", id).put("status", "pending")
                        .put("title", "mcp__jawata-javata-dev__hire");
                    ObjectNode input = started.putObject("rawInput").put("hirer", "chief-engineer").put("seat", "developer").put("brief", "build it");
                    if (!workingDirectory.isEmpty()) {
                        input.put("workingDirectory", workingDirectory);
                    }
                    toolCalls.accept(started);
                    ObjectNode ended = JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", id).put("status", status)
                        .put("title", "mcp__jawata-javata-dev__hire");
                    ended.put("rawOutput", answerJson);
                    toolCalls.accept(ended);
                    chunks.accept("ok");
                }
            };
            server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), recorder, null);
            server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            String session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", "go");
            server.receive(JsonRpcMessage.request(2, "session/prompt", params));
        }

        List<JsonNode> questions() {
            return said.stream().filter(m -> "session/request_permission".equals(m.path("method").asText())).toList();
        }

        void answer(JsonNode question, ObjectNode outcome, Channel from) {
            ObjectNode result = JSON.createObjectNode();
            result.set("outcome", outcome);
            server.receive(JsonRpcMessage.successResponse(question.path("id").asText(), result), from);
        }

        ObjectNode selected(String optionId) {
            return JSON.createObjectNode().put("outcome", "selected").put("optionId", optionId);
        }

        /** The hire entry on the last update of the hire's tool call, as the host last saw it. */
        JsonNode lastEntry() {
            JsonNode entry = null;
            for (JsonNode m : said) {
                JsonNode update = m.path("params").path("update");
                if (id.equals(update.path("toolCallId").asText()) && update.path("_meta").has("jawata/hire")) {
                    entry = update.path("_meta").path("jawata/hire");
                }
            }
            return entry;
        }
    }

    private static final String CHANGED = "{\"data\":{\"cleanExit\":true,\"answer\":\"done\",\"changedFiles\":[\"src/A.java\",\"src/B.java\"],"
        + "\"changes\":[{\"path\":\"src/A.java\",\"oldText\":null,\"newText\":\"a\\n\"},{\"path\":\"src/B.java\",\"oldText\":\"b\\n\",\"newText\":\"bb\\n\"}]}}";

    @Test
    @DisplayName("a hire that ended well and changed files is put to the person once, as a permission request listing the files, with accept and reject")
    void aFinishedProposalIsPutToThePersonOnce() {
        Connection connection = new Connection(CHANGED, "completed");

        assertEquals(1, connection.questions().size(), connection.said.toString());
        JsonNode params = connection.questions().get(0).path("params");
        assertEquals(connection.id, params.path("toolCall").path("toolCallId").asText());
        assertTrue(params.path("toolCall").path("title").asText().contains("developer"), params.toString());
        assertTrue(params.path("toolCall").toString().contains("src/A.java") && params.path("toolCall").toString().contains("src/B.java"), params.toString());
        assertEquals("accept", params.path("options").get(0).path("optionId").asText());
        assertEquals("reject", params.path("options").get(1).path("optionId").asText());
        assertEquals("developer", params.path("_meta").path("jawata/hire").path("seat").asText());
    }

    @Test
    @DisplayName("28i C14-3: the permission request of a proposal carries the marker jawata/proposal naming the hire's plan id and its seat")
    void theRequestCarriesTheProposalMarkerWithPlanIdAndSeat() {
        Connection connection = new Connection(CHANGED, "completed");

        assertEquals(1, connection.questions().size(), connection.said.toString());
        JsonNode marker = connection.questions().get(0).path("params").path("_meta").path("jawata/proposal");
        assertEquals(connection.id, marker.path("planId").asText(), marker.toString());
        assertEquals("developer", marker.path("seat").asText(), marker.toString());
    }

    @Test
    @DisplayName("28i C14-3: the marker sits beside the existing jawata/hire meta, which keeps its seat and plan id, and its plan id is the tool call's id")
    void theProposalMarkerSitsBesideTheHireMeta() {
        Connection connection = new Connection(CHANGED, "completed");

        JsonNode params = connection.questions().get(0).path("params");
        JsonNode hire = params.path("_meta").path("jawata/hire");
        assertEquals("developer", hire.path("seat").asText(), hire.toString());
        assertEquals(connection.id, hire.path("planId").asText(), hire.toString());
        JsonNode marker = params.path("_meta").path("jawata/proposal");
        assertTrue(marker.isObject(), params.path("_meta").toString());
        assertEquals(params.path("toolCall").path("toolCallId").asText(), marker.path("planId").asText(), marker.toString());
    }

    @Test
    @DisplayName("the request carries each file the hire's answer could show as a diff block, names the rest as text, and is not put at all when there is nothing to draw")
    void theRequestCarriesTheDiffWhenThereIsOne() {
        String withDiff = "{\"data\":{\"cleanExit\":true,\"answer\":\"done\",\"changedFiles\":[\"src/A.java\",\"src/Big.java\"],"
            + "\"changes\":[{\"path\":\"src/A.java\",\"oldText\":\"int one;\\n\",\"newText\":\"int two;\\n\"}],\"changesOmitted\":[\"src/Big.java\"]}}";
        Connection shown = new Connection(withDiff, "completed");
        Connection bare = new Connection("{\"data\":{\"cleanExit\":true,\"answer\":\"done\",\"changedFiles\":[\"src/A.java\"]}}", "completed");

        JsonNode shownContent = shown.questions().get(0).path("params").path("toolCall").path("content");

        // The chat puts a request to the person only when it carries a diff block, so the file that could be shown is one, with its old and new text.
        assertEquals(2, shownContent.size(), shownContent.toString());
        assertEquals("diff", shownContent.get(0).path("type").asText());
        assertEquals("src/A.java", shownContent.get(0).path("path").asText());
        assertEquals("int one;\n", shownContent.get(0).path("oldText").asText());
        assertEquals("int two;\n", shownContent.get(0).path("newText").asText());
        // The file too large to carry is still named, as text.
        assertEquals("src/Big.java", shownContent.get(1).path("content").path("text").asText());
        // A hire with nothing the chat could draw is not put to anyone: the chat would answer "allow once" itself and record a yes nobody gave.
        assertEquals(0, bare.questions().size(), bare.said.toString());
    }

    @Test
    @DisplayName("the person's yes is kept on the hire's entry and shown to the host as an update of the hire's call")
    void anAcceptIsKeptAndShown() {
        Connection connection = new Connection(CHANGED, "completed");

        connection.answer(connection.questions().get(0), connection.selected("accept"), Channel.HOST);

        assertEquals("accepted", connection.lastEntry().path("verdict").asText(), connection.said.toString());
    }

    @Test
    @DisplayName("the person's no is kept as rejected, and nothing is asked a second time")
    void aRejectIsKept() {
        Connection connection = new Connection(CHANGED, "completed");

        connection.answer(connection.questions().get(0), connection.selected("reject"), Channel.HOST);

        assertEquals("rejected", connection.lastEntry().path("verdict").asText());
        assertEquals(1, connection.questions().size());
    }

    /** A git working tree with these tracked files committed, so a hire's changes have a HEAD to be compared with. */
    private static java.nio.file.Path repoWith(java.nio.file.Path folder, java.util.Map<String, String> tracked) throws Exception {
        for (var file : tracked.entrySet()) {
            java.nio.file.Path path = folder.resolve(file.getKey());
            java.nio.file.Files.createDirectories(path.getParent());
            java.nio.file.Files.writeString(path, file.getValue());
        }
        // no line-ending conversion in this repository whatever the machine's own git settings say: the test claims exact bytes, CRLF included
        for (String[] command : new String[][] { { "git", "init", "-q" }, { "git", "config", "core.autocrlf", "false" }, { "git", "add", "-A" },
            { "git", "-c", "user.email=t@t", "-c", "user.name=t", "commit", "-q", "-m", "base" } }) {
            Process git = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true).start();
            git.getInputStream().readAllBytes();
            assertEquals(0, git.waitFor(), String.join(" ", command));
        }
        return folder;
    }

    /** The hire's answer for these changes: path, text at HEAD (null for a new file), text now, and whether the file was clean before. */
    private static String answerChanging(Object[]... changes) throws Exception {
        ObjectNode data = JSON.createObjectNode().put("cleanExit", true).put("answer", "done");
        var files = data.putArray("changedFiles");
        var shown = data.putArray("changes");
        for (Object[] change : changes) {
            files.add((String) change[0]);
            ObjectNode one = shown.addObject().put("path", (String) change[0]);
            if (change[1] == null) {
                one.putNull("oldText");
            } else {
                one.put("oldText", (String) change[1]);
            }
            one.put("newText", (String) change[2]).put("cleanBefore", (Boolean) change[3]);
        }
        return JSON.createObjectNode().set("data", data).toString();
    }

    @Test
    @DisplayName("28h D58 (h): a no puts nothing back and reaches the lead as a new turn, 'not this, fix it', with the plan and its files; a yes starts no turn")
    void aNoReachesTheLeadAndChangesNoFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        repoWith(folder, java.util.Map.of("src/B.java", "b\n"));
        java.nio.file.Files.writeString(folder.resolve("src/B.java"), "bb\n");
        java.nio.file.Files.writeString(folder.resolve("src/A.java"), "a\n");
        String answer = answerChanging(new Object[] { "src/A.java", null, "a\n", true }, new Object[] { "src/B.java", "b\n", "bb\n", true });
        Connection no = new Connection(answer, "completed", AgentRecorder.off(), folder.toString());
        Connection yes = new Connection(answer, "completed", AgentRecorder.off(), folder.toString());

        yes.answer(yes.questions().get(0), yes.selected("accept"), Channel.HOST);
        no.answer(no.questions().get(0), no.selected("reject"), Channel.HOST);
        for (int i = 0; i < 100 && no.prompts.size() < 2; i++) {
            Thread.sleep(50);
        }

        assertEquals("bb\n", java.nio.file.Files.readString(folder.resolve("src/B.java")), "a file was put back");
        assertTrue(java.nio.file.Files.exists(folder.resolve("src/A.java")), "a file the hire created was deleted");
        assertEquals(2, no.prompts.size(), no.prompts.toString());
        String told = no.prompts.get(1);
        assertTrue(told.contains("not this, fix it") && told.contains(no.id) && told.contains("src/A.java") && told.contains("src/B.java"), told);
        assertEquals("rejected", no.lastEntry().path("verdict").asText());
        assertTrue(no.said.toString().contains("Nothing was put back"), no.said.toString());
        assertEquals(1, yes.prompts.size(), "a yes started a turn: " + yes.prompts);
    }

    @Test
    @DisplayName("an answer that chose nothing, or one that came from a hired agent, leaves no verdict")
    void noChoiceIsNoVerdict() {
        Connection cancelled = new Connection(CHANGED, "completed");
        cancelled.answer(cancelled.questions().get(0), JSON.createObjectNode().put("outcome", "cancelled"), Channel.HOST);
        Connection forged = new Connection(CHANGED, "completed");
        forged.answer(forged.questions().get(0), forged.selected("accept"), Channel.BRAIN);

        assertFalse(cancelled.lastEntry().has("verdict"), cancelled.lastEntry().toString());
        assertFalse(forged.lastEntry().has("verdict"), "a hired agent's message was taken for the person's yes: " + forged.lastEntry());
    }

    /** A recorder over a stand-in engine that keeps every call the agent makes to it, so a test reads what was written to the lane. */
    private static final class Lane {
        final List<ObjectNode> written = new ArrayList<>();
        final AgentRecorder recorder = new AgentRecorder(new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                written.add(arguments.deepCopy());
                return ToolResponse.success(java.util.Map.of());
            }

            @Override
            public List<java.util.Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        }, AgentRecorder.Depth.ALL);

        /** The turns written for the person's verdict on a proposal, whatever the key of the other turns. */
        List<ObjectNode> verdicts() {
            return written.stream().filter(args -> args.path("key").asText().startsWith("verdict_")).toList();
        }
    }

    @Test
    @DisplayName("D29: the person's yes or no on a proposal is recorded in the transcript lane under the hire's id, and a cancelled question records none")
    void theVerdictIsRecordedInTheLane() {
        Lane accepted = new Lane();
        Connection yes = new Connection(CHANGED, "completed", accepted.recorder, "");
        yes.answer(yes.questions().get(0), yes.selected("accept"), Channel.HOST);
        Lane rejected = new Lane();
        Connection no = new Connection(CHANGED, "completed", rejected.recorder, "");
        no.answer(no.questions().get(0), no.selected("reject"), Channel.HOST);
        Lane cancelled = new Lane();
        Connection nothing = new Connection(CHANGED, "completed", cancelled.recorder, "");
        nothing.answer(nothing.questions().get(0), JSON.createObjectNode().put("outcome", "cancelled"), Channel.HOST);

        assertEquals(1, accepted.verdicts().size(), accepted.written.toString());
        assertEquals("verdict_" + yes.id, accepted.verdicts().get(0).path("key").asText());
        assertTrue(accepted.verdicts().get(0).path("agent").asText().contains("accepted"), accepted.verdicts().toString());
        assertTrue(rejected.verdicts().get(0).path("agent").asText().contains("rejected"), rejected.verdicts().toString());
        assertEquals(0, cancelled.verdicts().size(), "a question that chose nothing was recorded as a verdict: " + cancelled.verdicts());
    }

    @Test
    @DisplayName("28h item (a): the person's verdict line in the lane carries the hire's updated card, so a session loaded later shows the verdict")
    void theVerdictLineCarriesTheUpdatedCard() {
        Lane lane = new Lane();
        Connection yes = new Connection(CHANGED, "completed", lane.recorder, "");
        yes.answer(yes.questions().get(0), yes.selected("accept"), Channel.HOST);

        JsonNode tools = lane.verdicts().get(0).path("tools");
        java.util.Optional<ObjectNode> card = tools.isArray() && tools.size() == 1 ? HireEntry.readCardLine(tools.get(0).asText()) : java.util.Optional.empty();

        assertTrue(card.isPresent(), "the verdict turn holds no card line: " + lane.verdicts());
        assertEquals(yes.id, card.get().path("planId").asText());
        assertEquals("accepted", card.get().path("verdict").asText(), "the card in the line is the one with the verdict: " + card.get());
    }

    @Test
    @DisplayName("a hire that changed nothing, a hire that failed, and an answer to a question never asked put nothing to the person")
    void nothingToAskIsNotAsked() {
        Connection none = new Connection("{\"data\":{\"cleanExit\":true,\"answer\":\"read only\",\"changedFiles\":[]}}", "completed");
        Connection failed = new Connection("{\"data\":{\"cleanExit\":false,\"timedOut\":true,\"changedFiles\":[\"src/A.java\"]}}", "completed");
        none.server.receive(JsonRpcMessage.successResponse("jawata-proposal-99", JSON.createObjectNode()), Channel.HOST);

        assertEquals(0, none.questions().size());
        assertEquals(0, failed.questions().size());
    }
}
