package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ExperienceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.2r: the whole lane of what he typed in one answer, at full length, with session, turn and time:
 * {@link TranscriptStore#typedMessages(Instant)} and the door call {@code recall lane=transcript typed=true}.
 */
class TranscriptTypedReadTest {

    private static final Instant T1 = Instant.parse("2026-10-17T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-10-17T11:00:00Z");
    private static final Instant T3 = Instant.parse("2026-10-17T12:00:00Z");

    /** 1000 characters with spaces in them, so a cut or a whitespace fold would change it. */
    private static final String LONG = "abcdefghi ".repeat(100);

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private ExperienceTool tool;
    private ObjectMapper json;
    private String savedSwitch;

    @BeforeEach
    void setUp() {
        savedSwitch = System.getProperty(TranscriptStore.ENABLED_PROPERTY);
        System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        store = H2ExperienceStore.openMemory();
        lane = new TranscriptStore(store);
        tool = new ExperienceTool(() -> null, store);
        tool.setTranscriptStore(lane);
        json = new ObjectMapper();
    }

    @AfterEach
    void tearDown() {
        if (savedSwitch == null) {
            System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        } else {
            System.setProperty(TranscriptStore.ENABLED_PROPERTY, savedSwitch);
        }
        store.close();
    }

    private void turn(String session, String key, Instant ts, String his, String agent, List<String> tools) {
        assertEquals(TranscriptStore.Appended.STORED, lane.append(
            new TranscriptStore.Turn(session, key, ts, "claude-code", "turn", his, agent, tools)));
    }

    private ObjectNode recall(String... lanes) {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "recall");
        com.fasterxml.jackson.databind.node.ArrayNode named = a.putArray("lanes");
        for (String l : lanes) {
            named.add(l);
        }
        return a;
    }

    @Test
    @DisplayName("3.2r: a message of 1000 characters comes back in full and unclipped")
    void aLongMessageComesBackInFull() {
        turn("s1", "k1", T1, LONG, "a", List.of());

        List<TranscriptStore.TypedMessage> typed = lane.typedMessages(null);

        assertEquals(1, typed.size(), "answered " + typed);
        assertEquals(1000, typed.get(0).text().length());
        assertEquals(LONG, typed.get(0).text());
    }

    @Test
    @DisplayName("3.2r: messages of two sessions come back oldest first, each with its own session, turn and time")
    void sessionsAreMergedOldestFirstWithSessionTurnAndTime() {
        turn("sB", "k1", T1, "first, session B", "a", List.of());
        turn("sA", "k1", T2, "second, session A", "a", List.of());
        turn("sB", "k2", T3, "third, session B", "a", List.of());

        assertEquals(List.of(
            new TranscriptStore.TypedMessage("sB", 1, T1, "first, session B"),
            new TranscriptStore.TypedMessage("sA", 1, T2, "second, session A"),
            new TranscriptStore.TypedMessage("sB", 2, T3, "third, session B")),
            lane.typedMessages(null));
    }

    @Test
    @DisplayName("3.2r: a turn with two messages of his gives two records with the same session, turn and time")
    void aTurnWithTwoMessagesGivesTwoRecords() {
        String twoSegments = "one message" + '\u0000' + TranscriptStore.Who.HE.code() + "another message";
        turn("s1", "k1", T1, twoSegments, "a", List.of());

        assertEquals(List.of(
            new TranscriptStore.TypedMessage("s1", 1, T1, "one message"),
            new TranscriptStore.TypedMessage("s1", 1, T1, "another message")),
            lane.typedMessages(null));
    }

    @Test
    @DisplayName("3.2r: what the agent and the tools said is never in the records")
    void onlyHisWordsAreInTheRecords() {
        turn("s1", "k1", T1, "what he typed", "what the agent said", List.of("Read plan.md ok"));
        turn("s1", "k2", T2, "", "only the agent spoke", List.of("Bash mvn test failed"));

        List<TranscriptStore.TypedMessage> typed = lane.typedMessages(null);

        assertEquals(List.of(new TranscriptStore.TypedMessage("s1", 1, T1, "what he typed")), typed);
    }

    @Test
    @DisplayName("3.2r: since is inclusive and cuts the turns before it")
    void sinceIsInclusiveAndCutsEarlierTurns() {
        turn("s1", "k1", T1, "one", "a", List.of());
        turn("s1", "k2", T2, "two", "a", List.of());
        turn("s1", "k3", T3, "three", "a", List.of());

        List<String> texts = lane.typedMessages(T2).stream().map(TranscriptStore.TypedMessage::text).toList();

        assertEquals(List.of("two", "three"), texts);
    }

    @Test
    @DisplayName("3.2r: a lane that is switched off gives an empty list")
    void aLaneThatIsOffGivesAnEmptyList() {
        turn("s1", "k1", T1, "one", "a", List.of());
        System.setProperty(TranscriptStore.ENABLED_PROPERTY, "off");

        List<TranscriptStore.TypedMessage> typed = lane.typedMessages(null);

        assertTrue(typed.isEmpty(), "answered " + typed);
    }

    @Test
    @DisplayName("3.2r: recall lane=transcript typed=true answers unclipped rows and their count equals of")
    @SuppressWarnings("unchecked")
    void theDoorAnswersTheWholeLaneUnclipped() {
        turn("s1", "k1", T1, LONG, "a", List.of());
        turn("s2", "k1", T2, "short one", "a", List.of());
        ObjectNode a = recall("transcript");
        a.put("typed", true);

        ToolResponse r = tool.execute(a);

        assertTrue(r.isSuccess(), () -> "the call must be answered: " + r.getError());
        Map<String, Object> data = (Map<String, Object>) r.getData();
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("typed");
        assertEquals(2, rows.size(), "rows " + rows);
        assertEquals(rows.size(), data.get("of"));
        assertEquals(LONG, rows.get(0).get("text"));
        assertEquals("s1", rows.get(0).get("session"));
        assertEquals(1, rows.get(0).get("turnNo"));
        assertEquals(T1.toString(), rows.get(0).get("ts"));
        assertEquals("short one", rows.get(1).get("text"));
    }

    @Test
    @DisplayName("3.2r: typed=true with another lane named besides transcript is refused as an invalid parameter")
    void typedWithAnotherLaneIsRefused() {
        ObjectNode a = recall("transcript", "experience");
        a.put("typed", true);

        ToolResponse r = tool.execute(a);

        assertFalse(r.isSuccess());
        assertEquals("INVALID_PARAMETER", r.getError().getCode());
        assertTrue(r.getError().getMessage().contains("typed"), r.getError().getMessage());
    }

    @Test
    @DisplayName("3.2r: recent=N still clips a long message to the old length")
    @SuppressWarnings("unchecked")
    void recentStillClips() {
        turn("s1", "k1", T1, LONG, "a", List.of());
        ObjectNode a = recall("transcript");
        a.put("recent", 1);

        ToolResponse r = tool.execute(a);

        assertTrue(r.isSuccess(), () -> "the call must be answered: " + r.getError());
        Map<String, Object> data = (Map<String, Object>) r.getData();
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("entries");
        assertEquals(1, rows.size());
        assertEquals(TranscriptStore.QUOTE_CHARS + 1, String.valueOf(rows.get(0).get("summary")).length());
    }
}
