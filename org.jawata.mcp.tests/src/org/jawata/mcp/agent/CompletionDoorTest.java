package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step 3.1b: the door of the completion package. A request {@code _jawata/complete} from the person's channel answers the
 * candidates for the text before the cursor, his own words first and the loaded projects' names after; a hire's channel is
 * refused as for the project commands; the request runs while a prompt is running.
 */
class CompletionDoorTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Instant T1 = Instant.parse("2026-10-17T10:00:00Z");

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private String savedSwitch;
    private int nextId = 100;
    private int turnNo;

    @BeforeEach
    void setUp() {
        savedSwitch = System.getProperty(TranscriptStore.ENABLED_PROPERTY);
        System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        store = H2ExperienceStore.openMemory();
        lane = new TranscriptStore(store);
    }

    @AfterEach
    void tearDown() {
        CompletionDoor.installStore(null);
        CompletionDoor.installNames(null);
        if (savedSwitch == null) {
            System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        } else {
            System.setProperty(TranscriptStore.ENABLED_PROPERTY, savedSwitch);
        }
        store.close();
    }

    private void said(String his, String agent) {
        turnNo++;
        assertEquals(TranscriptStore.Appended.STORED, lane.append(new TranscriptStore.Turn("s1", "k" + turnNo,
            T1.plusSeconds(turnNo), "claude-code", "turn", his, agent, List.of())));
    }

    private ObjectNode params(String before, String prefix) {
        ObjectNode params = JSON.createObjectNode();
        if (before != null) {
            params.put("before", before);
        }
        if (prefix != null) {
            params.put("prefix", prefix);
        }
        return params;
    }

    /** The shared door, as the engine installs it, behind a real server: the request goes through {@code AcpServer#receive}. */
    private JsonNode throughTheServer(ObjectNode params, Channel from) {
        AcpServer server = new AcpServer((prompt, chunks) -> chunks.accept("ok"), List::of, message -> said.add(JSON.valueToTree(message)),
            TurnBoundary.open(), AgentRecorder.off(), null);
        int id = nextId++;
        server.receive(JsonRpcMessage.request(id, "_jawata/complete", params), from);
        return said.stream().filter(message -> message.path("id").asInt(-1) == id).findFirst().orElseThrow();
    }

    private static List<String> candidatesOf(JsonNode answer) {
        assertTrue(answer.path("result").path("candidates").isArray(), "the answer holds a candidates array: " + answer);
        List<String> out = new ArrayList<>();
        answer.path("result").path("candidates").forEach(c -> out.add(c.asText()));
        return out;
    }

    private JsonNode direct(CompletionDoor door, ObjectNode params, Channel from) {
        return JSON.valueToTree(door.answer(nextId++, params, from));
    }

    @Test
    @DisplayName("a request from the person's channel answers his words by count, within the limit")
    void hostGetsHisWordsByCount() {
        said("plan plan plan power power problem play", "an agent text");
        CompletionDoor.installStore(() -> lane);
        CompletionDoor.installNames(() -> List.of());

        JsonNode answer = throughTheServer(params("go on ", null), Channel.HOST);

        // his counted words first, then the English words (the last source, ranked below his counts and the names), cut at 20
        assertEquals(List.of("plan", "power", "play", "problem",
            "a", "i", "am", "an", "as", "at", "be", "by", "cs", "do", "go", "he", "if", "in", "is", "it"), candidatesOf(answer));
        assertTrue(candidatesOf(answer).size() <= CompletionDoor.CANDIDATE_LIMIT);
    }

    @Test
    @DisplayName("the same request from a hire's channel is refused as an unknown method, with no candidates")
    void brainIsRefused() {
        said("plan plan power", "a");
        CompletionDoor.installStore(() -> lane);

        JsonNode answer = throughTheServer(params("go on ", null), Channel.BRAIN);

        assertEquals(-32601, answer.path("error").path("code").asInt(), "answer was " + answer);
        assertEquals("Method not found: _jawata/complete", answer.path("error").path("message").asText());
        assertTrue(answer.path("result").isMissingNode() || answer.path("result").isNull(), "no candidates: " + answer);
    }

    @Test
    @DisplayName("an explicit prefix answers only words that start with it: his words first, then the project names")
    void anExplicitPrefixAnswersOnlyWordsThatStartWithIt() {
        said("plan plan plan power power problem play", "a");
        CompletionDoor.installStore(() -> lane);
        CompletionDoor.installNames(() -> List.of("PlanBoard", "Widget"));

        JsonNode answer = throughTheServer(params("go on ", "pl"), Channel.HOST);

        // his words, then the names that start with pl, then the English words that start with pl, cut at 20
        assertEquals(List.of("plan", "play", "PlanBoard",
            "plea", "plot", "plug", "plus", "place", "plain", "plane", "plans", "plant", "plays", "plots", "placed",
            "places", "plan's", "planet", "played", "please"), candidatesOf(answer));
    }

    @Test
    @DisplayName("a request without before, or with a before that is not text, is answered with invalid params")
    void aRequestWithoutBeforeIsInvalid() {
        CompletionDoor.installStore(() -> lane);

        JsonNode missing = throughTheServer(params(null, "pl"), Channel.HOST);
        assertEquals(-32602, missing.path("error").path("code").asInt(), "answer was " + missing);
        assertEquals("before must be text", missing.path("error").path("message").asText());

        ObjectNode number = JSON.createObjectNode();
        number.put("before", 7);
        JsonNode notText = throughTheServer(number, Channel.HOST);
        assertEquals(-32602, notText.path("error").path("code").asInt(), "answer was " + notText);
    }

    @Test
    @DisplayName("the request runs while a prompt is running, and a method not in the list does not")
    void theRequestRunsBesideARunningPrompt() {
        assertTrue(AgentFace.runsAtOnce("_jawata/complete"), "a completion would queue behind the running turn");
        assertFalse(AgentFace.runsAtOnce("_jawata/other"), "a made-up method must stay queued");
    }

    @Test
    @DisplayName("a door with no supplier installed offers only the English words, not an error")
    void aDoorWithNothingInstalledAnswersEmpty() {
        JsonNode answer = direct(new CompletionDoor(), params("go on ", "pl"), Channel.HOST);

        // no his words and no names: the English words are the source the constructor always gives, so they are offered
        assertEquals(List.of("plan",
            "play", "plea", "plot", "plug", "plus", "place", "plain", "plane", "plans", "plant", "plays", "plots",
            "placed", "places", "plan's", "planet", "played", "please", "plenty"), candidatesOf(answer));
        assertTrue(answer.path("error").isMissingNode() || answer.path("error").isNull(), "no error: " + answer);
    }

    @Test
    @DisplayName("the words offered come only from his typed text: a word only the agent said is never offered")
    void onlyHisWordsAreOffered() {
        said("progress is slow", "the problem is power");
        CompletionDoor door = new CompletionDoor(() -> lane, () -> List.of());

        JsonNode answer = direct(door, params("so ", "pro"), Channel.HOST);

        // his word first; every further candidate is an English word that starts with pro, cut at 20
        assertEquals(List.of("progress",
            "prone", "proof", "prove", "prompt", "proper", "proved", "proves", "problem", "process", "produce",
            "product", "program", "project", "promise", "propose", "protect", "protest", "provide", "proving"), candidatesOf(answer));
    }

    @Test
    @DisplayName("the answer holds at most the candidate limit, which is 20")
    void theAnswerIsCutAtTheLimit() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            names.add("zq" + (i < 10 ? "0" : "") + i);
        }
        CompletionDoor door = new CompletionDoor(() -> lane, () -> names);

        JsonNode answer = direct(door, params("x ", "zq"), Channel.HOST);

        assertEquals(20, CompletionDoor.CANDIDATE_LIMIT);
        assertEquals(CompletionDoor.CANDIDATE_LIMIT, candidatesOf(answer).size());
    }

    /** The door's answer, or an assertion failure naming what it threw: a request must never break on a source. */
    private JsonNode neverThrows(CompletionDoor door, ObjectNode params) {
        try {
            return direct(door, params, Channel.HOST);
        } catch (RuntimeException e) {
            throw new AssertionError("the door threw instead of answering: " + e, e);
        }
    }

    @Test
    @DisplayName("a store that cannot answer gives an empty candidate list, not an error and not an exception")
    void aStoreThatThrowsGivesNoCandidates() {
        CompletionDoor door = new CompletionDoor(() -> {
            throw new IllegalStateException("the store did not answer");
        }, () -> List.of("PlanBoard"));

        JsonNode answer = neverThrows(door, params("go on ", "zz"));

        assertEquals(List.of(), candidatesOf(answer));
        assertTrue(answer.path("error").isMissingNode() || answer.path("error").isNull(), "no error: " + answer);
    }

    @Test
    @DisplayName("a names supplier that throws leaves his words alone")
    void aNamesSupplierThatThrowsLeavesHisWords() {
        said("plan plan", "a");
        CompletionDoor door = new CompletionDoor(() -> lane, () -> {
            throw new IllegalStateException("the model is gone");
        });

        JsonNode answer = neverThrows(door, params("go on ", "pl"));

        // his word first, then the English words that start with pl, cut at 20
        assertEquals(List.of("plan",
            "play", "plea", "plot", "plug", "plus", "place", "plain", "plane", "plans", "plant", "plays", "plots",
            "placed", "places", "plan's", "planet", "played", "please", "plenty"), candidatesOf(answer));
    }

    @Test
    @DisplayName("a word he typed after the connection opened is offered once the next connection opens")
    void aNewConnectionRefreshesHisWords() {
        said("plan plan", "a");
        CompletionDoor door = new CompletionDoor(() -> lane, () -> List.of());
        assertEquals(List.of("plan",
            "play", "plea", "plot", "plug", "plus", "place", "plain", "plane", "plans", "plant", "plays", "plots",
            "placed", "places", "plan's", "planet", "played", "please", "plenty"),
            candidatesOf(direct(door, params("x ", "pl"), Channel.HOST)));

        said("play play play", "a");
        assertEquals(List.of("plan",
            "play", "plea", "plot", "plug", "plus", "place", "plain", "plane", "plans", "plant", "plays", "plots",
            "placed", "places", "plan's", "planet", "played", "please", "plenty"),
            candidatesOf(direct(door, params("x ", "pl"), Channel.HOST)),
            "the counts are rebuilt only when a connection opens");

        door.connectionOpened();
        assertEquals(List.of("play", "plan",
            "plea", "plot", "plug", "plus", "place", "plain", "plane", "plans", "plant", "plays", "plots",
            "placed", "places", "plan's", "planet", "played", "please", "plenty"),
            candidatesOf(direct(door, params("x ", "pl"), Channel.HOST)));
    }
}
