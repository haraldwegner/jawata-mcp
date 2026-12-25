package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.stream.IntStream;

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
 * 28i R1.2 round 8, step 8c (engine half): opening a conversation replays only its last page of twenty turns and says that earlier turns exist,
 * {@code _jawata/session/older} answers the page before a cursor without sending any {@code session/update}, and {@code _jawata/session/runs}
 * lists the hires of the whole conversation. Everything is read over the wire from the real transcript lane, by a connection that did not record
 * the conversation, as {@link AgentHistoryTest} does it.
 */
class ReplayPagesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private H2ExperienceStore store;

    private String longSession;

    private String shortSession;

    /** Opens the lane and records the two conversations every test reads: one of 57 turns holding two hires, one of 12 turns holding none. */
    @BeforeEach
    void recordTheConversations() {
        store = H2ExperienceStore.openMemory();
        longSession = record(57, Map.of(5, "h-early", 30, "h-late"));
        shortSession = record(12, Map.of());
    }

    /** Closes the lane. */
    @AfterEach
    void closeTheLane() {
        store.close();
    }

    /** The engine's tool surface as the agent sees it: only {@code experience}, backed by the real transcript lane. */
    private ToolCalls tools() {
        ExperienceTool experience = new ExperienceTool(() -> null, store);
        experience.setTranscriptStore(new TranscriptStore(store));
        return new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "experience".equals(name) ? experience.execute(arguments) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    /** One connection of the agent: what it said to the host is kept, and a request is answered by the response carrying its id. */
    private final class Wire {
        final List<JsonNode> said = new ArrayList<>();
        final AcpServer server;
        final AgentRecorder recorder = new AgentRecorder(tools(), AgentRecorder.Depth.ALL);

        Wire() {
            server = new AcpServer((prompt, chunks) -> chunks.accept("ok"), List::of, m -> said.add(JSON.valueToTree(m)), TurnBoundary.open(), recorder, null);
        }

        JsonNode call(int id, String method, ObjectNode params) {
            said.clear();
            server.receive(JsonRpcMessage.request(id, method, params));
            return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow();
        }

        /** The {@code update} objects of the {@code session/update} notifications sent since the last call began. */
        List<JsonNode> updates() {
            return said.stream().filter(m -> "session/update".equals(m.path("method").asText())).map(m -> m.path("params").path("update")).toList();
        }
    }

    private static String typed(int turn) {
        return "what was typed in turn " + turn;
    }

    private static String answered(int turn) {
        return "what was answered in turn " + turn;
    }

    /** The card of a hire stored as it was when its conversation ended: still running. */
    private static HireEntry runningCard(String planId) {
        return new HireEntry(planId, "developer", Optional.empty(), Optional.empty(), HireEntry.RUNNING, 5L, 0L, OptionalDouble.empty(), "stored " + planId,
            Optional.empty(), Optional.empty(), Optional.empty(), 0, 0, OptionalLong.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "", Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** Records a conversation of {@code turns} turns, each one typed line and one answer, the turns named in {@code hires} also holding that hire's card line. */
    private String record(int turns, Map<Integer, String> hires) {
        Wire first = new Wire();
        String session = first.call(1, "session/new", JSON.createObjectNode().put("cwd", "/w")).path("result").path("sessionId").asText();
        for (int turn = 1; turn <= turns; turn++) {
            List<String> cards = hires.containsKey(turn) ? List.of(runningCard(hires.get(turn)).cardLine()) : List.of();
            first.recorder.record(AgentRecorder.Level.PRINCIPAL, first.server.sessionById(session), "turn-" + session + "-" + turn, typed(turn), answered(turn), cards);
        }
        first.server.closed();
        return session;
    }

    private static ObjectNode load(String session) {
        return JSON.createObjectNode().put("sessionId", session).put("cwd", "/w");
    }

    private static ObjectNode older(String session, String before) {
        return JSON.createObjectNode().put("sessionId", session).put("before", before);
    }

    private static List<String> typedIn(List<JsonNode> entries) {
        return entries.stream().filter(u -> "user_message_chunk".equals(u.path("sessionUpdate").asText())).map(u -> u.path("content").path("text").asText()).toList();
    }

    private static List<String> agentIn(List<JsonNode> entries) {
        return entries.stream().filter(u -> "agent_message_chunk".equals(u.path("sessionUpdate").asText())).map(u -> u.path("content").path("text").asText()).toList();
    }

    private static List<String> typedTexts(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(ReplayPagesTest::typed).toList();
    }

    private static List<String> answeredTexts(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(ReplayPagesTest::answered).toList();
    }

    /** All entries of the turns an older call answered, in the order answered. */
    private static List<JsonNode> entriesOf(JsonNode result) {
        List<JsonNode> all = new ArrayList<>();
        for (JsonNode turn : result.path("turns")) {
            turn.path("entries").forEach(all::add);
        }
        return all;
    }

    private static List<Integer> turnNumbers(JsonNode result) {
        List<Integer> numbers = new ArrayList<>();
        for (JsonNode turn : result.path("turns")) {
            numbers.add(turn.path("turn").asInt());
        }
        return numbers;
    }

    private static List<Integer> range(int from, int to) {
        return IntStream.rangeClosed(from, to).boxed().toList();
    }

    /** The test of (a): a load of the long conversation sends only the last page and says what it left out. */
    @Test
    @DisplayName("(a) session/load of a conversation of 57 turns sends only turns 38..57 and says so in _meta jawata/replay")
    void aLoadOfALongConversationSendsOnlyTheLastPage() {
        Wire later = new Wire();
        JsonNode loaded = later.call(2, "session/load", load(longSession));

        List<JsonNode> updates = later.updates();
        assertEquals(typedTexts(38, 57), typedIn(updates), "the typed texts sent");
        assertEquals(answeredTexts(38, 57), agentIn(updates), "the answers sent");
        JsonNode replay = loaded.path("result").path("_meta").path("jawata/replay");
        assertEquals(57, replay.path("total").asInt(-1), replay.toString());
        assertEquals(38, replay.path("first").asInt(-1), replay.toString());
        assertEquals(57, replay.path("last").asInt(-1), replay.toString());
        assertEquals(20, replay.path("page").asInt(-1), replay.toString());
        assertTrue(replay.path("earlier").isBoolean() && replay.path("earlier").asBoolean(), replay.toString());
        assertEquals("38", replay.path("cursor").asText("<absent>"), replay.toString());
        assertEquals(longSession, loaded.path("result").path("sessionId").asText(), "the sessionId of the result is unchanged");
    }

    /** The test of (b): a load of a conversation of one page or less replays all of it and says there is nothing earlier. */
    @Test
    @DisplayName("(b) session/load of a conversation of 12 turns sends all 12 turns and says total 12, first 1, earlier false and no cursor")
    void aLoadOfAShortConversationSendsAllOfIt() {
        Wire later = new Wire();
        JsonNode loaded = later.call(2, "session/load", load(shortSession));

        assertEquals(typedTexts(1, 12), typedIn(later.updates()));
        JsonNode replay = loaded.path("result").path("_meta").path("jawata/replay");
        assertEquals(12, replay.path("total").asInt(-1), replay.toString());
        assertEquals(1, replay.path("first").asInt(-1), replay.toString());
        assertEquals(12, replay.path("last").asInt(-1), replay.toString());
        assertTrue(replay.path("earlier").isBoolean() && !replay.path("earlier").asBoolean(), replay.toString());
        assertFalse(replay.has("cursor"), replay.toString());
    }

    /** The test of (c): the ids of replayed entries count turns over the whole recording, not over the page. */
    @Test
    @DisplayName("(c) the entries replayed of the 57-turn conversation keep absolute turn numbers in their ids")
    void theReplayedIdsNameAbsoluteTurnNumbers() {
        Wire later = new Wire();
        later.call(2, "session/load", load(longSession));

        List<String> agentIds = later.updates().stream().filter(u -> "agent_message_chunk".equals(u.path("sessionUpdate").asText()))
            .map(u -> u.path("messageId").asText()).toList();
        assertTrue(agentIds.stream().anyMatch(i -> i.endsWith("replay_57_a")), agentIds.toString());
        assertTrue(agentIds.stream().noneMatch(i -> i.endsWith("replay_1_a")), agentIds.toString());
        assertEquals(20, agentIds.size(), agentIds.toString());
    }

    /** The test of (d): an older call answers the page before its cursor, oldest turn first, and sends nothing to the host. */
    @Test
    @DisplayName("(d) _jawata/session/older before 38 answers turns 18..37 oldest first and sends no session/update; with size 5 it answers 33..37")
    void anOlderCallAnswersThePageBeforeTheCursorAndSendsNothing() {
        Wire later = new Wire();
        later.call(2, "session/load", load(longSession));

        JsonNode page = later.call(3, "_jawata/session/older", older(longSession, "38")).path("result");
        assertEquals(range(18, 37), turnNumbers(page), page.toString());
        assertEquals(typedTexts(18, 37), typedIn(entriesOf(page)));
        assertEquals(answeredTexts(18, 37), agentIn(entriesOf(page)));
        assertEquals(18, page.path("first").asInt(-1), page.toString());
        assertTrue(page.path("earlier").isBoolean() && page.path("earlier").asBoolean(), page.toString());
        assertEquals("18", page.path("cursor").asText("<absent>"), page.toString());
        assertTrue(later.updates().isEmpty(), "the older call sent session/update: " + later.updates());

        JsonNode small = later.call(4, "_jawata/session/older", older(longSession, "38").put("size", 5)).path("result");
        assertEquals(range(33, 37), turnNumbers(small), small.toString());
        assertEquals(33, small.path("first").asInt(-1), small.toString());
        assertEquals("33", small.path("cursor").asText("<absent>"), small.toString());
        assertTrue(later.updates().isEmpty(), "the older call sent session/update: " + later.updates());
    }

    /** The test of (e): the oldest page ends the paging, and the three pages together are the whole conversation with nothing twice. */
    @Test
    @DisplayName("(e) the load page, older before 38 and older before 18 together hold every typed text of turns 1..57 exactly once")
    void thePagesTogetherHoldTheWholeConversationOnce() {
        Wire later = new Wire();
        List<String> all = new ArrayList<>();
        later.call(2, "session/load", load(longSession));
        List<String> loadPage = typedIn(later.updates());
        JsonNode second = later.call(3, "_jawata/session/older", older(longSession, "38")).path("result");
        JsonNode oldest = later.call(4, "_jawata/session/older", older(longSession, "18")).path("result");

        assertEquals(range(1, 17), turnNumbers(oldest), oldest.toString());
        assertEquals(1, oldest.path("first").asInt(-1), oldest.toString());
        assertTrue(oldest.path("earlier").isBoolean() && !oldest.path("earlier").asBoolean(), oldest.toString());
        assertFalse(oldest.has("cursor"), oldest.toString());
        all.addAll(typedIn(entriesOf(oldest)));
        all.addAll(typedIn(entriesOf(second)));
        all.addAll(loadPage);
        assertEquals(typedTexts(1, 57), all);
    }

    /** The test of (f): a hire card of an older turn is an entry of that turn, shown as a hire that was cut off. */
    @Test
    @DisplayName("(f) the older page covering turn 30 holds the card of h-late as a tool_call, state failed, outcome CUT_OFF")
    void aHireCardIsAnEntryOfItsTurn() {
        Wire later = new Wire();
        JsonNode page = later.call(3, "_jawata/session/older", older(longSession, "38")).path("result");

        JsonNode hire = null;
        for (JsonNode entry : entriesOf(page)) {
            if ("h-late".equals(entry.path("toolCallId").asText())) {
                hire = entry;
            }
        }
        assertTrue(hire != null, "no entry of h-late in " + page);
        assertEquals("tool_call", hire.path("sessionUpdate").asText(), hire.toString());
        JsonNode card = hire.path("_meta").path("jawata/hire");
        assertEquals("failed", card.path("state").asText(), card.toString());
        assertEquals("CUT_OFF", card.path("outcome").path("kind").asText(), card.toString());
    }

    /** The test of (g): a cursor that is no turn number between 2 and the total, and a session nobody recorded, are refused as invalid parameters. */
    @Test
    @DisplayName("(g) an older call with before abc, before 1 or an unknown session answers INVALID_PARAMS with Not a cursor or No recorded session")
    void anOlderCallRefusesWhatItCannotPage() {
        Wire later = new Wire();
        JsonNode notANumber = later.call(2, "_jawata/session/older", older(longSession, "abc")).path("error");
        assertEquals(-32602, notANumber.path("code").asInt(), notANumber.toString());
        assertTrue(notANumber.path("message").asText().contains("Not a cursor: abc"), notANumber.toString());

        JsonNode tooLow = later.call(3, "_jawata/session/older", older(longSession, "1")).path("error");
        assertEquals(-32602, tooLow.path("code").asInt(), tooLow.toString());
        assertTrue(tooLow.path("message").asText().contains("Not a cursor: 1"), tooLow.toString());

        JsonNode unknown = later.call(4, "_jawata/session/older", older("no-such-session", "38")).path("error");
        assertEquals(-32602, unknown.path("code").asInt(), unknown.toString());
        assertTrue(unknown.path("message").asText().contains("No recorded session: no-such-session"), unknown.toString());
        assertTrue(later.updates().isEmpty(), "a refused call sent session/update: " + later.updates());
    }

    /** The test of (h): the runs call lists each hire of the whole conversation once, with the turn where it first appears and its last card. */
    @Test
    @DisplayName("(h) _jawata/session/runs of the 57-turn conversation answers h-early at turn 5 then h-late at turn 30, each failed and CUT_OFF, total 2, no session/update")
    void theRunsListTheHiresOfTheWholeConversation() {
        Wire later = new Wire();
        JsonNode result = later.call(2, "_jawata/session/runs", JSON.createObjectNode().put("sessionId", longSession)).path("result");

        assertEquals(2, result.path("runs").size(), result.toString());
        assertEquals(2, result.path("total").asInt(-1), result.toString());
        JsonNode early = result.path("runs").get(0);
        JsonNode late = result.path("runs").get(1);
        assertEquals("h-early", early.path("card").path("planId").asText(), early.toString());
        assertEquals(5, early.path("turn").asInt(-1), early.toString());
        assertEquals("h-late", late.path("card").path("planId").asText(), late.toString());
        assertEquals(30, late.path("turn").asInt(-1), late.toString());
        for (JsonNode run : List.of(early, late)) {
            assertEquals("failed", run.path("card").path("state").asText(), run.toString());
            assertEquals("CUT_OFF", run.path("card").path("outcome").path("kind").asText(), run.toString());
        }
        assertTrue(later.updates().isEmpty(), "the runs call sent session/update: " + later.updates());
    }

    /** The test of (i): a conversation that made no hire has no runs, and says so with an empty list and a total of 0. */
    @Test
    @DisplayName("(i) _jawata/session/runs of the 12-turn conversation without a hire answers an empty list and total 0")
    void aConversationWithoutAHireHasNoRuns() {
        Wire later = new Wire();
        JsonNode result = later.call(2, "_jawata/session/runs", JSON.createObjectNode().put("sessionId", shortSession)).path("result");

        assertTrue(result.path("runs").isArray() && result.path("runs").isEmpty(), result.toString());
        assertEquals(0, result.path("total").asInt(-1), result.toString());
    }
}
