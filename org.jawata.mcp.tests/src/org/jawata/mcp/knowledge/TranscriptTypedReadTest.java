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

    // ---- the page: typed=true answers one page, with skip and limit ----

    private static String message(int i, int chars) {
        String head = i + "-";
        return head + "x".repeat(Math.max(0, chars - head.length()));
    }

    /** {@code n} turns of one message each, message i of {@code chars} characters, a second apart. */
    private void laneOf(int n, int chars) {
        for (int i = 0; i < n; i++) {
            turn("s1", "k" + i, T1.plusSeconds(i), message(i, chars), "a", List.of());
        }
    }

    private ToolResponse pageCall(Integer skip, Integer limit) {
        ObjectNode a = recall("transcript");
        a.put("typed", true);
        if (skip != null) {
            a.put("skip", skip.intValue());
        }
        if (limit != null) {
            a.put("limit", limit.intValue());
        }
        return tool.execute(a);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> pageData(Integer skip, Integer limit) {
        ToolResponse r = pageCall(skip, limit);
        assertTrue(r.isSuccess(), () -> "the call must be answered: " + r.getError());
        return (Map<String, Object>) r.getData();
    }

    @SuppressWarnings("unchecked")
    private static List<String> textsOf(Map<String, Object> data) {
        List<String> out = new java.util.ArrayList<>();
        for (Map<String, Object> row : (List<Map<String, Object>>) data.get("typed")) {
            out.add(String.valueOf(row.get("text")));
        }
        return out;
    }

    @Test
    @DisplayName("3.2r page: the first page of 505 one-row turns without skip holds 500 rows and next is 500")
    void theFirstPageHolds500RowsAndNextIs500() {
        laneOf(505, 20);

        Map<String, Object> data = pageData(null, null);

        assertEquals(500, textsOf(data).size());
        assertEquals(500, data.get("of"));
        assertEquals(0, data.get("skip"));
        assertEquals(500, data.get("next"));
    }

    @Test
    @DisplayName("3.2r page: the pages chained by next hold the whole lane in order, no message twice or missing")
    void pagesChainedByNextHoldTheWholeLaneInOrder() {
        List<String> expected = new java.util.ArrayList<>();
        for (int i = 0; i < 11; i++) {
            if (i == 4) {
                turn("s1", "k" + i, T1.plusSeconds(i),
                    "m4a" + '\u0000' + TranscriptStore.Who.HE.code() + "m4b", "a", List.of());
                expected.add("m4a");
                expected.add("m4b");
            } else {
                turn("s1", "k" + i, T1.plusSeconds(i), "m" + i, "a", List.of());
                expected.add("m" + i);
            }
        }

        List<String> got = new java.util.ArrayList<>();
        int pages = 0;
        Integer skip = null;
        do {
            Map<String, Object> data = pageData(skip, 5);
            got.addAll(textsOf(data));
            skip = (Integer) data.get("next");
            pages++;
        } while (skip != null && pages < 10);

        assertEquals(expected, got);
        assertEquals(3, pages);
    }

    @Test
    @DisplayName("3.2r page: next is null on the last page and present on every other page")
    void nextIsNullOnTheLastPageAndPresentOnTheOthers() {
        laneOf(7, 20);

        Map<String, Object> first = pageData(null, 3);
        Map<String, Object> second = pageData(3, 3);
        Map<String, Object> last = pageData(6, 3);

        assertEquals(3, first.get("next"));
        assertEquals(6, second.get("next"));
        assertEquals(1, textsOf(last).size());
        assertTrue(last.containsKey("next"), "next is named on the last page: " + last.keySet());
        org.junit.jupiter.api.Assertions.assertNull(last.get("next"));
    }

    @Test
    @DisplayName("3.2r page: the page after a page cut by the 400000-character bound starts at the message after the cut")
    void thePageAfterACutPageStartsAfterTheCut() {
        laneOf(5, 250000);

        Map<String, Object> first = pageData(null, null);
        Map<String, Object> second = pageData((Integer) first.get("next"), null);
        Map<String, Object> third = pageData((Integer) second.get("next"), null);

        assertEquals(2, textsOf(first).size());
        assertEquals(2, first.get("next"));
        assertTrue(textsOf(first).get(0).startsWith("0-") && textsOf(first).get(1).startsWith("1-"));
        assertEquals(2, textsOf(second).size());
        assertTrue(textsOf(second).get(0).startsWith("2-"), "the second page starts at " + textsOf(second).get(0).substring(0, 3));
        assertEquals(4, second.get("next"));
        assertEquals(1, textsOf(third).size());
        assertTrue(textsOf(third).get(0).startsWith("4-"));
        org.junit.jupiter.api.Assertions.assertNull(third.get("next"));
    }

    @Test
    @DisplayName("3.2r page: a page holds at least one row even when its first message passes 400000 characters")
    void aPageHoldsAtLeastOneRow() {
        laneOf(2, 450000);

        Map<String, Object> first = pageData(null, null);
        Map<String, Object> second = pageData((Integer) first.get("next"), null);

        assertEquals(1, textsOf(first).size());
        assertEquals(1, first.get("next"));
        assertEquals(1, textsOf(second).size());
        org.junit.jupiter.api.Assertions.assertNull(second.get("next"));
    }

    @Test
    @DisplayName("3.2r page: a limit lower than 500 sets the page size, and the default page is 500 rows")
    void aLimitSetsThePageSizeAndTheDefaultIs500() {
        laneOf(505, 20);

        Map<String, Object> small = pageData(null, 3);
        Map<String, Object> dflt = pageData(null, null);

        assertEquals(3, textsOf(small).size());
        assertEquals(3, small.get("next"));
        assertEquals(500, TranscriptAnswer.TYPED_PAGE_ROWS);
        assertEquals(500, textsOf(dflt).size());
    }

    @Test
    @DisplayName("3.2r page: a skip beyond the end answers no rows and next null")
    void aSkipBeyondTheEndAnswersNoRows() {
        laneOf(3, 20);

        Map<String, Object> data = pageData(10, null);

        assertEquals(0, textsOf(data).size());
        assertEquals(0, data.get("of"));
        assertEquals(10, data.get("skip"));
        org.junit.jupiter.api.Assertions.assertNull(data.get("next"));
    }

    @Test
    @DisplayName("3.2r page: a negative skip is an invalid parameter naming skip")
    void aNegativeSkipIsRefusedNamingSkip() {
        laneOf(3, 20);

        ToolResponse r = pageCall(-1, null);

        assertFalse(r.isSuccess());
        assertEquals("INVALID_PARAMETER", r.getError().getCode());
        assertTrue(r.getError().getMessage().contains("skip"), r.getError().getMessage());
    }

    @Test
    @DisplayName("3.2r page: typed with skip and another lane named is still refused as before")
    void typedWithSkipAndAnotherLaneIsStillRefused() {
        ObjectNode a = recall("transcript", "experience");
        a.put("typed", true);
        a.put("skip", 5);

        ToolResponse r = tool.execute(a);

        assertFalse(r.isSuccess());
        assertEquals("INVALID_PARAMETER", r.getError().getCode());
        assertTrue(r.getError().getMessage().contains("typed"), r.getError().getMessage());
    }

    @Test
    @DisplayName("3.2r page: the serialised default page of 505 messages of 200 characters holds 500 rows and is under 500000 characters")
    void theDefaultPageIsUnder500000Characters() throws Exception {
        laneOf(505, 200);

        Map<String, Object> data = pageData(null, null);
        int size = json.writeValueAsString(data).length();

        System.out.println("REPLYSIZE default page of 505 messages of 200 characters (" + textsOf(data).size()
            + " rows): " + size + " characters");
        assertEquals(500, textsOf(data).size());
        assertTrue(size < 500000, "the reply is " + size + " characters");
    }

    @Test
    @DisplayName("3.2r page: a page of messages of 300000 characters stops after the row that passes 400000 and holds two rows")
    void aPageOfHugeMessagesStopsAfterTheRowThatPassesTheBound() throws Exception {
        laneOf(3, 300000);

        Map<String, Object> data = pageData(null, null);
        int size = json.writeValueAsString(data).length();

        System.out.println("REPLYSIZE page cut by the 400000-character bound (" + textsOf(data).size()
            + " rows of 300000 characters): " + size + " characters");
        assertEquals(2, textsOf(data).size());
        assertEquals(2, data.get("next"));
    }

    // ---- the page memory: where each page ended, so the next page starts at its turn ----

    private static final int CHARS = TranscriptAnswer.TYPED_PAGE_CHARS;

    /** A second store object over the same rows: it has no page memory. */
    private TranscriptStore freshLane() {
        return new TranscriptStore(store);
    }

    @Test
    @DisplayName("3.2r memory: the second page read through the memory equals the second page read on a fresh store")
    void aPageReadThroughTheMemoryEqualsThePageOfAFreshStore() {
        laneOf(6, 20);

        lane.typedPage(0, 2, CHARS);
        TranscriptStore.TypedPage viaMemory = lane.typedPage(2, 2, CHARS);

        assertEquals(freshLane().typedPage(2, 2, CHARS), viaMemory);
        assertEquals(2, viaMemory.rows().size());
        assertTrue(viaMemory.more());
    }

    @Test
    @DisplayName("3.2r memory: on a lane of 6 turns with a page of 2 the second page decodes at most 3 turns through the memory and 5 on a fresh store")
    void theMemorySavesTheTurnsBeforeThePage() {
        laneOf(6, 20);

        lane.typedPage(0, 2, CHARS);
        lane.typedPage(2, 2, CHARS);
        int viaMemory = lane.turnsDecodedByLastTypedPage();
        TranscriptStore fresh = freshLane();
        fresh.typedPage(2, 2, CHARS);

        assertTrue(viaMemory <= 3, "through the memory the page decoded " + viaMemory + " turns");
        assertEquals(5, fresh.turnsDecodedByLastTypedPage());
    }

    @Test
    @DisplayName("3.2r memory: after a turn is appended before a remembered page end, the page equals the page of a fresh store")
    void anAppendBeforeARememberedPositionMakesTheMemoryForgetIt() {
        laneOf(6, 20);
        lane.typedPage(0, 2, CHARS);

        turn("s2", "kx", T1.plusMillis(500), "inserted early", "a", List.of());

        assertEquals(0, lane.pageStopsHeld());
        assertEquals(freshLane().typedPage(2, 2, CHARS), lane.typedPage(2, 2, CHARS));
    }

    @Test
    @DisplayName("3.2r memory: after purge no position is held and the page equals the page of a fresh store")
    void afterPurgeNoPositionIsHeld() {
        laneOf(6, 20);
        lane.typedPage(0, 2, CHARS);
        assertEquals(1, lane.pageStopsHeld());

        lane.purge();

        assertEquals(0, lane.pageStopsHeld());
        laneOf(6, 20);
        assertEquals(freshLane().typedPage(2, 2, CHARS), lane.typedPage(2, 2, CHARS));
    }

    @Test
    @DisplayName("3.2r memory: no more than 64 positions are held after more than 64 pages")
    void noMoreThan64PositionsAreHeld() {
        laneOf(70, 10);

        for (int i = 0; i < 69; i++) {
            lane.typedPage(i, 1, CHARS);
        }

        assertEquals(64, lane.pageStopsHeld());
    }

    @Test
    @DisplayName("3.2r memory: a remembered position whose first turn is no longer the remembered turn falls back to the scan and answers the same rows")
    void aPositionWhoseTurnIsGoneFallsBackToTheScan() throws Exception {
        laneOf(6, 20);
        lane.typedPage(0, 2, CHARS);
        assertEquals(1, lane.pageStopsHeld());
        try (java.sql.Statement s = store.sharedConnection().createStatement()) {
            s.executeUpdate("DELETE FROM transcript_term WHERE turn_id IN (SELECT id FROM transcript_turn WHERE turn_key = 'k2')");
            s.executeUpdate("DELETE FROM transcript_his_term WHERE turn_id IN (SELECT id FROM transcript_turn WHERE turn_key = 'k2')");
            s.executeUpdate("DELETE FROM transcript_turn WHERE turn_key = 'k2'");
        }

        TranscriptStore fresh = freshLane();
        TranscriptStore.TypedPage expected = fresh.typedPage(2, 2, CHARS);
        TranscriptStore.TypedPage got = lane.typedPage(2, 2, CHARS);

        assertEquals(expected, got);
        assertEquals(fresh.turnsDecodedByLastTypedPage(), lane.turnsDecodedByLastTypedPage());
    }
}
