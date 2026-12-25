package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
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
 * Every reader of his words reads only the sessions of the person's own conversations (3.3r record fix, Part A): the typed readers
 * ({@link TranscriptStore#typedMessages(Instant)} and the pages behind {@code typedPage}), {@code hisMessages}, {@code recent}, the check of a
 * quote ({@code findHisWords}) and the postings it reads. A session is the person's when {@link PersonsSession#isPersons} says so for its
 * client and its title. The rows are built the way TranscriptTypedReadTest builds them, with the clients and first words named in each test.
 */
class TranscriptPersonsOnlyTest {

    private static final Instant T0 = Instant.parse("2026-11-20T10:00:00Z");

    private static final String A = "Amber harbour pilot signals tonight.";
    private static final String B = "Basalt machinery pilot signals tonight.";
    private static final String C = "Cobalt nullclient pilot signals tonight.";
    private static final String D = "Dahlia blankclient pilot signals tonight.";
    private static final String E = "You are the chief engineer seat. Do this: Ebony seatprompt pilot signals tonight.";
    private static final String F = "You are jawata, the principal. Fuchsia principal pilot signals tonight.";

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private ExperienceTool tool;
    private ObjectMapper json;
    private String savedSwitch;
    private int keys;

    @BeforeEach
    void setUp() {
        savedSwitch = System.getProperty(TranscriptStore.ENABLED_PROPERTY);
        System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        store = H2ExperienceStore.openMemory();
        lane = new TranscriptStore(store);
        tool = new ExperienceTool(() -> null, store);
        tool.setTranscriptStore(lane);
        json = new ObjectMapper();
        keys = 0;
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

    /** Appends one turn of {@code session} with the given client, holding exactly one typed segment: {@code text}. */
    private void turn(String session, Instant ts, String client, String text) {
        assertEquals(TranscriptStore.Appended.STORED, lane.append(
            new TranscriptStore.Turn(session, "k" + keys++, ts, client, "turn", text, "an answer", List.of())));
    }

    /** The six sessions A to F, one turn each, a second apart: A is the person's, B to F are left out. */
    private void sixSessions() {
        turn("sA", T0, "claude-code", A);
        turn("sB", T0.plusSeconds(1), "claude-code-machine", B);
        turn("sC", T0.plusSeconds(2), null, C);
        turn("sD", T0.plusSeconds(3), "", D);
        turn("sE", T0.plusSeconds(4), "claude-code", E);
        turn("sF", T0.plusSeconds(5), "claude-code", F);
    }

    /** Persons' sessions p1, p2, p3 with a left-out session between each two, a second apart. */
    private void personsWithLeftOutBetween() {
        turn("p1", T0, "claude-code", "First person message here.");
        turn("m1", T0.plusSeconds(1), "claude-code-machine", "First machine message here.");
        turn("p2", T0.plusSeconds(2), "claude-code", "Second person message here.");
        turn("m2", T0.plusSeconds(3), "claude-code-machine", "Second machine message here.");
        turn("p3", T0.plusSeconds(4), "claude-code", "Third person message here.");
    }

    private static List<String> texts(List<TranscriptStore.TypedMessage> rows) {
        List<String> out = new ArrayList<>();
        for (TranscriptStore.TypedMessage row : rows) {
            out.add(row.text());
        }
        return out;
    }

    private TranscriptStore.TypedPage page(TranscriptStore from, int skip, int rows) {
        return from.typedPage(skip, rows, TranscriptAnswer.TYPED_PAGE_CHARS);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> door(int skip, int limit) {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "recall");
        a.putArray("lanes").add("transcript");
        a.put("typed", true);
        a.put("skip", skip);
        a.put("limit", limit);
        ToolResponse r = tool.execute(a);
        assertTrue(r.isSuccess(), () -> "the call must be answered: " + r.getError());
        return (Map<String, Object>) r.getData();
    }

    @SuppressWarnings("unchecked")
    private static List<String> doorTexts(Map<String, Object> data) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> row : (List<Map<String, Object>>) data.get("typed")) {
            out.add(String.valueOf(row.get("text")));
        }
        return out;
    }

    /** How many postings of his words the table holds for the turns of {@code session}. */
    private int postingsOf(String session) throws Exception {
        try (PreparedStatement ps = store.sharedConnection().prepareStatement(
                "SELECT COUNT(*) FROM transcript_his_term h JOIN transcript_turn t ON t.id = h.turn_id WHERE t.session_id = ?")) {
            ps.setString(1, session);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    @Test
    @DisplayName("typedMessages returns only the segment of the person's own session")
    void typedMessagesHoldOnlyThePersonsSession() {
        sixSessions();

        assertEquals(List.of(A), texts(lane.typedMessages(null)));
    }

    @Test
    @DisplayName("typedPage returns only the person's segment and more is false")
    void typedPageHoldsOnlyThePersonsSession() {
        sixSessions();

        TranscriptStore.TypedPage page = page(lane, 0, 500);

        assertEquals(List.of(A), texts(page.rows()));
        assertFalse(page.more());
    }

    @Test
    @DisplayName("through the door, with left-out rows between two persons' sessions and one row per page, of, skip and next count only the person's rows")
    void theDoorCountsOnlyThePersonsRows() {
        personsWithLeftOutBetween();

        Map<String, Object> all = door(0, 500);
        assertEquals(List.of("First person message here.", "Second person message here.", "Third person message here."), doorTexts(all));
        assertEquals(3, all.get("of"));

        Map<String, Object> second = door(1, 1);
        assertEquals(List.of("Second person message here."), doorTexts(second));
        assertEquals(1, second.get("of"));
        assertEquals(1, second.get("skip"));
        assertEquals(2, second.get("next"));

        Map<String, Object> third = door(2, 1);
        assertEquals(List.of("Third person message here."), doorTexts(third));
        assertNull(third.get("next"));
    }

    @Test
    @DisplayName("a page resumed from the remembered position equals a fresh read when left-out rows lie between")
    void aResumedPageEqualsAFreshReadWithLeftOutRowsBetween() {
        personsWithLeftOutBetween();

        TranscriptStore.TypedPage first = page(lane, 0, 1);
        assertEquals(List.of("First person message here."), texts(first.rows()));
        assertTrue(first.more());

        TranscriptStore.TypedPage second = page(lane, 1, 1);
        assertEquals(List.of("Second person message here."), texts(second.rows()));
        assertTrue(second.more());
        assertEquals(page(new TranscriptStore(store), 1, 1), second);

        TranscriptStore.TypedPage third = page(lane, 2, 1);
        assertEquals(List.of("Third person message here."), texts(third.rows()));
        assertFalse(third.more());
        assertEquals(page(new TranscriptStore(store), 2, 1), third);
    }

    @Test
    @DisplayName("hisMessages returns only the person's words")
    void hisMessagesHoldOnlyThePersonsWords() {
        sixSessions();

        assertEquals(List.of(A), lane.hisMessages(null));
    }

    @Test
    @DisplayName("recent for all sessions returns only the person's words, and for the session of a machine client nothing")
    void recentHoldsOnlyThePersonsWords() {
        sixSessions();

        List<String> quotes = new ArrayList<>();
        for (TranscriptStore.Hit hit : lane.recent(null, 50).hits()) {
            quotes.add(hit.quote());
        }
        assertEquals(List.of(A), quotes);
        assertTrue(lane.recent("sB", 5).hits().isEmpty());
    }

    @Test
    @DisplayName("a sentence that stands only in a machine, engine-prompt or seat-prompt session is not found, the same words typed by the person are")
    void aQuoteIsFoundOnlyAmongThePersonsWords() {
        sixSessions();

        assertEquals(TranscriptStore.Verdict.NOT_FOUND, lane.findHisWords("Basalt machinery pilot signals tonight.").verdict());
        assertEquals(TranscriptStore.Verdict.NOT_FOUND, lane.findHisWords("Ebony seatprompt pilot signals tonight.").verdict());
        assertEquals(TranscriptStore.Verdict.NOT_FOUND, lane.findHisWords("Fuchsia principal pilot signals tonight.").verdict());
        TranscriptStore.Said said = lane.findHisWords("Amber harbour pilot signals tonight.");
        assertEquals(TranscriptStore.Verdict.FOUND, said.verdict());
        assertEquals("sA", said.hit().sessionId());
    }

    @Test
    @DisplayName("more left-out turns than MAX_QUOTE_CANDIDATES holding the words, newer than the person's turn, do not push the person's turn out")
    void leftOutTurnsDoNotPushThePersonsTurnPastTheCap() {
        String words = "Zephyr quartz meadow lantern ritual.";
        turn("sOwn", T0, "claude-code", words);
        for (int i = 0; i < TranscriptStore.MAX_QUOTE_CANDIDATES + 1; i++) {
            turn("machine-" + i, T0.plusSeconds(1 + i), "claude-code-machine", words);
        }

        TranscriptStore.Said said = lane.findHisWords(words);

        assertEquals(TranscriptStore.Verdict.FOUND, said.verdict());
        assertEquals("sOwn", said.hit().sessionId());
    }

    @Test
    @DisplayName("more seat-prompt turns than MAX_QUOTE_CANDIDATES holding the words (posted, as their client passes), newer than the person's turn, do not push the person's turn out")
    void seatPromptTurnsDoNotPushThePersonsTurnPastTheCap() {
        String words = "Zephyr quartz meadow lantern ritual.";
        turn("sOwn", T0, "claude-code", words);
        for (int i = 0; i < TranscriptStore.MAX_QUOTE_CANDIDATES + 1; i++) {
            turn("seat-" + i, T0.plusSeconds(1 + i), "claude-code", "You are the chief engineer seat. Do this: " + words);
        }

        TranscriptStore.Said said = lane.findHisWords(words);

        assertEquals(TranscriptStore.Verdict.FOUND, said.verdict());
        assertEquals("sOwn", said.hit().sessionId());
    }

    @Test
    @DisplayName("the sentence reader refuses the turn of a left-out session even when it is handed that turn directly, and gives the person's turn")
    void theSentenceReaderRefusesALeftOutTurnHandedToIt() throws Exception {
        turn("sMachine", T0, "x-machine", A);
        turn("sOwn", T0.plusSeconds(1), "claude-code", A);
        java.sql.Connection conn = store.sharedConnection();
        java.lang.reflect.Method judge = TranscriptStore.class.getDeclaredMethod("leftOutSessions", java.sql.Connection.class);
        judge.setAccessible(true);
        Object leftOut = judge.invoke(null, conn);
        java.lang.reflect.Method normalise = TranscriptStore.class.getDeclaredMethod("normalise", String.class);
        normalise.setAccessible(true);
        Object wanted = normalise.invoke(lane, A);
        java.lang.reflect.Method sentence = TranscriptStore.class.getDeclaredMethod(
            "hisSentenceContaining", java.sql.Connection.class, long.class, String.class, leftOut.getClass());
        sentence.setAccessible(true);

        assertNull(sentence.invoke(lane, conn, turnIdOf("sMachine"), wanted, leftOut));
        assertEquals("sOwn", ((TranscriptStore.Hit) sentence.invoke(lane, conn, turnIdOf("sOwn"), wanted, leftOut)).sessionId());
    }

    /** The id of the one turn of {@code session}. */
    private long turnIdOf(String session) throws Exception {
        try (PreparedStatement ps = store.sharedConnection().prepareStatement("SELECT id FROM transcript_turn WHERE session_id = ?")) {
            ps.setString(1, session);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    @Test
    @DisplayName("after a store, a turn of client x-machine has no posting of his words and a turn of claude-code has")
    void aMachineTurnGetsNoPostingWhenItIsStored() throws Exception {
        turn("sMachine", T0, "x-machine", A);
        turn("sOwn", T0.plusSeconds(1), "claude-code", A);

        assertEquals(0, postingsOf("sMachine"));
        assertTrue(postingsOf("sOwn") > 0);
    }

    @Test
    @DisplayName("after the drop and refill of the postings the machine turn still has none")
    void aMachineTurnGetsNoPostingWhenThePostingsAreRefilled() throws Exception {
        turn("sMachine", T0, "x-machine", A);
        turn("sOwn", T0.plusSeconds(1), "claude-code", A);
        try (Statement s = store.sharedConnection().createStatement()) {
            s.execute("DROP TABLE transcript_his_term");
        }

        new TranscriptStore(store);

        assertEquals(0, postingsOf("sMachine"));
        assertTrue(postingsOf("sOwn") > 0);
    }

    @Test
    @DisplayName("a posting row that already exists for a machine turn never makes findHisWords answer found")
    void anExistingPostingOfAMachineTurnNeverMakesAQuoteFound() throws Exception {
        String words = "Zephyr quartz meadow lantern ritual.";
        turn("sMachine", T0, "x-machine", words);
        turn("sOwn", T0.plusSeconds(1), "claude-code", "Something else entirely.");
        try (Statement s = store.sharedConnection().createStatement()) {
            for (String term : List.of("zephyr", "quartz", "meadow", "lantern", "ritual")) {
                s.execute("MERGE INTO transcript_his_term (term, turn_id) KEY (term, turn_id) SELECT '" + term
                    + "', id FROM transcript_turn WHERE session_id = 'sMachine'");
            }
        }
        new TranscriptStore(store);

        assertEquals(TranscriptStore.Verdict.NOT_FOUND, lane.findHisWords(words).verdict());
    }

    @Test
    @DisplayName("leftOutOfHis counts the segments of B, C and D by the client rule and of E and F by the title rule")
    void leftOutOfHisCountsTheSegmentsByReason() {
        sixSessions();

        TranscriptStore.LeftOut left = lane.leftOutOfHis();

        assertEquals(3, left.byClient());
        assertEquals(2, left.byTitle());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("the typed page with skip 0 carries leftOut with those numbers and a page with skip 1 carries none")
    void theTypedPageCarriesLeftOutOnlyAtSkipZero() {
        sixSessions();
        turn("sA", T0.plusSeconds(10), "claude-code", "Amber second message of the person.");

        Map<String, Object> first = door(0, 1);
        Map<String, Object> left = (Map<String, Object>) first.get("leftOut");
        assertEquals(3, left.get("byClient"));
        assertEquals(2, left.get("byTitle"));

        assertNull(door(1, 1).get("leftOut"));
    }
}
