package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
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
 * 28hb-228, the own-name half: a program that names its own session (Claude Code's adapter does, in a {@code session_info_update}) has that
 * name listed as the session's title, the latest one; a session with none keeps the first words the person typed; a store written before the
 * name had a column opens with every row kept and lists its old titles.
 */
class SessionOwnNameTest {

    private static final String SESSION = "12649565-f024-4047-adde-8b98f65efa98";

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private String savedSwitch;

    @BeforeEach
    void setUp() {
        savedSwitch = System.getProperty(TranscriptStore.ENABLED_PROPERTY);
        System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        store = H2ExperienceStore.openMemory();
        lane = new TranscriptStore(store);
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

    private void turn(int no, String his, String name) {
        lane.append(new TranscriptStore.Turn(SESSION, "record-" + no, Instant.parse("2026-10-18T10:0" + no + ":00Z"), "jawata-agent", null,
            his, "an answer", List.of(), name));
    }

    private String titleOfTheSession() {
        List<TranscriptStore.SessionRow> rows = lane.sessions(10);
        assertEquals(1, rows.size(), "the lane holds the one session");
        return rows.get(0).title();
    }

    @Test
    @DisplayName("a session whose own name is stored is listed with that name as its title, not with the first message")
    void anOwnNameIsTheTitle() {
        turn(1, "Reply with exactly the single word pong", "Analyze latency");

        assertEquals("Analyze latency", titleOfTheSession());
    }

    @Test
    @DisplayName("the latest own name is the title, and a turn that carries none leaves the name the session already has")
    void theLatestNameWins() {
        turn(1, "first words", "Analyze latency");
        turn(2, "second words", "Plan the release");
        turn(3, "third words", null);

        assertEquals("Plan the release", titleOfTheSession());
    }

    @Test
    @DisplayName("a session no program named keeps the first words the person typed as its title")
    void aSessionWithNoNameKeepsItsFirstWords() {
        turn(1, "Reply with exactly the single word pong", null);
        turn(2, "and again", null);

        assertEquals("Reply with exactly the single word pong", titleOfTheSession());
    }

    @Test
    @DisplayName("a store written before the name had a column opens with every row kept and lists the old titles; a name sent afterwards is kept")
    void anOlderStoreOpensAndKeepsItsRows() throws Exception {
        turn(1, "Reply with exactly the single word pong", null);
        turn(2, "and again", null);
        Connection conn = store.sharedConnection();
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE transcript_turn DROP COLUMN IF EXISTS session_name");
        }

        lane = new TranscriptStore(store);

        assertEquals(2, lane.count(), "a row of the older store was lost by opening it");
        assertEquals("Reply with exactly the single word pong", titleOfTheSession());
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("SELECT COUNT(session_name) FROM transcript_turn")) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1), "the older rows hold no name");
        }
        turn(3, "third words", "Analyze latency");
        assertEquals("Analyze latency", titleOfTheSession());
    }

    @Test
    @DisplayName("the transcript_append call of the experience tool carries session_name to the store")
    @SuppressWarnings("unchecked")
    void theToolCarriesTheName() {
        ExperienceTool tool = new ExperienceTool(() -> null, store);
        tool.setTranscriptStore(lane);
        ObjectMapper json = new ObjectMapper();
        ObjectNode named = json.createObjectNode().put("kind", "transcript_append").put("session", SESSION).put("key", "record-1")
            .put("client", "jawata-agent").put("his", "Reply with exactly the single word pong").put("agent", "pong").put("session_name", "Analyze latency");
        ToolResponse stored = tool.execute(named);
        assertTrue(stored.isSuccess(), () -> "the call must be answered: " + stored.getError());
        assertEquals("stored", ((Map<String, Object>) stored.getData()).get("appended"));

        assertEquals("Analyze latency", titleOfTheSession());
    }
}
