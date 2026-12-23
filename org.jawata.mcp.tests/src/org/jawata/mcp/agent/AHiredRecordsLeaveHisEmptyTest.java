package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.tools.ExperienceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, step 3.0 part M0: the records the engine writes about a hire (the person's verdict on a proposal, "verdict_", and a fix sent for an
 * earlier hire, "fixed_") are the engine's own words and not the person's. They are written with an empty {@code his} and the engine's sentence in
 * {@code agent}, as the record of a hire's end ("ended_") already is, so the check of what the person said never finds the engine's sentence among
 * his words. The records are driven through the production paths of {@code AcpServer} (the answer to a permission request, the registry's judged
 * event) and read twice: as the turn the recorder asked the lane to keep, and through the real lane, an in-memory store behind the real
 * {@code experience} tool, with {@code TranscriptStore#findHisWords}.
 */
class AHiredRecordsLeaveHisEmptyTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Counts the connections, so each hire of a test has a tool call id no other test's hire has. */
    private static final AtomicInteger IDS = new AtomicInteger();

    private static final String CHANGED = "{\"data\":{\"cleanExit\":true,\"answer\":\"done\",\"changedFiles\":[\"src/A.java\",\"src/B.java\"],"
        + "\"changes\":[{\"path\":\"src/A.java\",\"oldText\":null,\"newText\":\"a\\n\"},{\"path\":\"src/B.java\",\"oldText\":\"b\\n\",\"newText\":\"bb\\n\"}]}}";

    /** The engine's own words of the verdict record and of the fix record, as a person could quote them back. */
    private static final String ENGINE_VERDICT_WORDS = "answer to the proposal of";
    private static final String ENGINE_FIX_WORDS = "A fix was sent for the result of";

    /** What the person typed, which the lane must go on finding as his. */
    private static final String TYPED = "please build the quarterly widget budget review";

    private H2ExperienceStore store;
    private ExperienceTool experience;
    private TranscriptStore lane;
    /** Every call the recorder made to the tool surface, as the lane was asked to keep it. */
    private final List<ObjectNode> written = new CopyOnWriteArrayList<>();
    private final List<AcpServer> servers = new CopyOnWriteArrayList<>();

    @BeforeEach
    void openTheLane() {
        store = H2ExperienceStore.openMemory();
        experience = new ExperienceTool(() -> null, store);
        lane = new TranscriptStore(store);
        experience.setTranscriptStore(lane);
    }

    @AfterEach
    void closeEverything() {
        servers.forEach(AcpServer::closed);
        store.close();
    }

    /** The engine's tool surface as the agent sees it: only {@code experience}, backed by the real transcript lane; every call is kept for the test to read. */
    private ToolCalls tools() {
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                ObjectNode copy = arguments.deepCopy();
                written.add(copy);
                return "experience".equals(name) ? experience.execute(arguments) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    /** A brain that hires once in its first turn (seat developer, the given tool call id, ending with the given answer) and answers "ok" after. */
    private static AgentBrain hiringBrain(String id, String answerJson) {
        List<String> prompts = new CopyOnWriteArrayList<>();
        return new AgentBrain() {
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
                started.putObject("rawInput").put("hirer", "chief-engineer").put("seat", "developer").put("brief", "build it");
                toolCalls.accept(started);
                ObjectNode ended = JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", id).put("status", "completed")
                    .put("title", "mcp__jawata-javata-dev__hire");
                ended.put("rawOutput", answerJson);
                toolCalls.accept(ended);
                chunks.accept("ok");
            }
        };
    }

    /** A brain that hires a worker in its first turn and, in its second, hires again naming the first hire's plan in {@code fixes}. */
    private static AgentBrain fixingBrain(String firstId, String secondId, String plan) {
        AtomicInteger turns = new AtomicInteger();
        return new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                answer(prompt, chunks, call -> { });
            }

            @Override
            public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls) {
                int turn = turns.incrementAndGet();
                String id = turn == 1 ? firstId : secondId;
                ObjectNode start = JSON.createObjectNode().put("sessionUpdate", "tool_call").put("toolCallId", id)
                    .put("title", "mcp__jawata-javata-dev__hire").put("status", "pending");
                ObjectNode input = start.putObject("rawInput").put("hirer", "chief-engineer").put("seat", "worker").put("brief", "turn " + turn);
                if (turn == 2) {
                    input.put("fixes", plan);
                }
                toolCalls.accept(start);
                if (turn == 1) {
                    toolCalls.accept(JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", firstId).put("status", "completed")
                        .put("rawOutput", "{\"cleanExit\":true,\"plan\":\"" + plan + "\"}"));
                }
                chunks.accept("done");
            }
        };
    }

    /** One connection of the agent over the lane, recording every turn, with the messages it sent the host. */
    private final class Connection {
        final List<JsonNode> said = new CopyOnWriteArrayList<>();
        final AcpServer server;
        final String session;
        private int requests = 1;

        Connection(AgentBrain brain) {
            server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(),
                new AgentRecorder(tools(), AgentRecorder.Depth.ALL), null);
            servers.add(server);
            server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        }

        void personSays(String words) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", words);
            server.receive(JsonRpcMessage.request(++requests, "session/prompt", params));
        }

        JsonNode question() {
            return said.stream().filter(m -> "session/request_permission".equals(m.path("method").asText())).findFirst().orElseThrow();
        }

        void personChooses(String optionId) {
            ObjectNode result = JSON.createObjectNode();
            result.set("outcome", JSON.createObjectNode().put("outcome", "selected").put("optionId", optionId));
            server.receive(JsonRpcMessage.successResponse(question().path("id").asText(), result), Channel.HOST);
        }
    }

    /** A connection whose hire of the given id ended well and changed files, after the person typed {@link #TYPED}. */
    private Connection aProposalIsOut(String id) {
        Connection connection = new Connection(hiringBrain(id, CHANGED));
        connection.personSays(TYPED);
        return connection;
    }

    /** A connection in which a worker's hire was fixed by a later hire and the lead's accepted-with-fix was judged on the earlier plan. */
    private void aFixIsSent(String firstId, String secondId) {
        String plan = "plan-m0-fix-" + System.nanoTime();
        Connection connection = new Connection(fixingBrain(firstId, secondId, plan));
        connection.personSays("hire a worker");
        connection.personSays("hire a worker to fix it");
        org.jawata.mcp.execution.HireRegistry.shared().judge(plan, new org.jawata.mcp.execution.Judgement(org.jawata.mcp.execution.Judgement.By.LEAD,
            org.jawata.mcp.execution.Judgement.ACCEPTED_WITH_FIX, java.util.Optional.empty(), java.util.Optional.empty()));
    }

    /** The turn the recorder asked the lane to keep under this key. */
    private ObjectNode turnKeptUnder(String key) {
        return written.stream().filter(args -> key.equals(args.path("key").asText())).findFirst()
            .orElseThrow(() -> new AssertionError("no turn was recorded under " + key + ": " + written));
    }

    @Test
    @DisplayName("28i 3.0 M0: after the person accepts a proposal, the verdict turn has an empty his and its agent holds the engine's sentence naming the seat, the plan id and accepted")
    void anAcceptedVerdictLeavesHisEmpty() {
        String id = "m0v" + IDS.incrementAndGet();
        Connection connection = aProposalIsOut(id);

        connection.personChooses("accept");

        ObjectNode verdict = turnKeptUnder("verdict_" + id);
        String agent = verdict.path("agent").asText();
        assertEquals("", verdict.path("his").asText(), "the engine's sentence stands in his: " + verdict);
        assertTrue(agent.contains("answer to the proposal of developer (" + id + ")") && agent.contains("accepted"), "agent: " + verdict);
    }

    @Test
    @DisplayName("28i 3.0 M0: after the person rejects a proposal, the verdict turn has an empty his and its agent names rejected and holds the words that nothing was put back")
    void aRejectedVerdictLeavesHisEmpty() throws InterruptedException {
        String id = "m0v" + IDS.incrementAndGet();
        Connection connection = aProposalIsOut(id);

        connection.personChooses("reject");
        // a no reaches the lead as a turn of its own on a thread of its own; wait for its answer before the connection is closed
        for (int i = 0; i < 100 && connection.said.stream().filter(m -> "agent_message_chunk".equals(m.path("params").path("update").path("sessionUpdate").asText())).count() < 2; i++) {
            Thread.sleep(50);
        }

        ObjectNode verdict = turnKeptUnder("verdict_" + id);
        String agent = verdict.path("agent").asText();
        assertEquals("", verdict.path("his").asText(), "the engine's sentence stands in his: " + verdict);
        assertTrue(agent.contains("rejected") && agent.contains("Not accepted. Nothing was put back; your agent is asked to fix it."), "agent: " + verdict);
    }

    @Test
    @DisplayName("28i 3.0 M0: a fix record, key fixed_<planId>, has an empty his and its agent holds the sentence naming the seat, the plan id and accepted-with-fix")
    void aFixRecordLeavesHisEmpty() {
        int n = IDS.incrementAndGet();
        String firstId = "m0f" + n + "a";

        aFixIsSent(firstId, "m0f" + n + "b");

        ObjectNode fixed = turnKeptUnder("fixed_" + firstId);
        String agent = fixed.path("agent").asText();
        assertEquals("", fixed.path("his").asText(), "the engine's sentence stands in his: " + fixed);
        assertTrue(agent.contains("fix was sent for the result of worker (" + firstId + ")") && agent.contains("accepted-with-fix"), "agent: " + fixed);
    }

    @Test
    @DisplayName("28i 3.0 M0: with the verdict and the fix record in the lane, a quote of the engine's own words is not found among his words")
    void theEnginesWordsAreNotFoundAsHis() {
        int n = IDS.incrementAndGet();
        Connection connection = aProposalIsOut("m0q" + n);
        connection.personChooses("accept");
        aFixIsSent("m0q" + n + "a", "m0q" + n + "b");

        assertEquals(TranscriptStore.Verdict.NOT_FOUND, lane.findHisWords(ENGINE_VERDICT_WORDS).verdict(),
            "the engine's verdict sentence was found among his words: " + written);
        assertEquals(TranscriptStore.Verdict.NOT_FOUND, lane.findHisWords(ENGINE_FIX_WORDS).verdict(),
            "the engine's fix sentence was found among his words: " + written);
    }

    @Test
    @DisplayName("28i 3.0 M0 control: a turn whose his is the person's typed text is still found among his words, beside the verdict record")
    void whatThePersonTypedIsStillFound() {
        Connection connection = aProposalIsOut("m0c" + IDS.incrementAndGet());
        connection.personChooses("accept");

        TranscriptStore.Said said = lane.findHisWords(TYPED);

        assertEquals(TranscriptStore.Verdict.FOUND, said.verdict(), "the lane does not find what the person typed, so the other tests prove nothing: " + written);
    }
}
