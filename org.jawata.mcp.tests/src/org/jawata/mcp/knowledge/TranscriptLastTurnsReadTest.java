package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ExperienceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes K7: the read of a conversation's last N turns ({@code recall lane=transcript session=... turns=N}) reads those N turns and
 * not the whole conversation. It used to read and decode every turn and keep the last N, so each summary of a long conversation cost the
 * whole of it. Shown by a turn before the last N that cannot be decoded: a read of the whole conversation fails on it, the read of the
 * last turns never touches it.
 */
class TranscriptLastTurnsReadTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private ExperienceTool experience;
    private String savedSwitch;

    @BeforeEach
    void openTheLane() {
        savedSwitch = System.getProperty(TranscriptStore.ENABLED_PROPERTY);
        System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        store = H2ExperienceStore.openMemory();
        lane = new TranscriptStore(store);
        experience = new ExperienceTool(() -> null, store);
        experience.setTranscriptStore(lane);
    }

    @AfterEach
    void closeTheLane() {
        if (savedSwitch == null) {
            System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        } else {
            System.setProperty(TranscriptStore.ENABLED_PROPERTY, savedSwitch);
        }
        store.close();
    }

    @Test
    @DisplayName("K7: turns=N gives a conversation's last N turns and the count of all of them without reading the turns before: one of those that cannot be decoded does not cost the answer")
    void theLastTurnsAreReadWithoutTheTurnsBeforeThem() throws Exception {
        for (int turn = 1; turn <= 5; turn++) {
            assertEquals(TranscriptStore.Appended.STORED, lane.append(new TranscriptStore.Turn("conv-a", "k" + turn,
                Instant.parse("2026-12-07T10:0" + turn + ":00Z"), "jawata-agent", "turn", "question " + turn, "answer " + turn, List.of())));
        }
        lane.append(new TranscriptStore.Turn("conv-b", "other", Instant.parse("2026-12-07T10:09:00Z"), "jawata-agent", "turn",
            "other question", "other answer", List.of()));
        synchronized (store) {
            try (PreparedStatement broken = store.sharedConnection().prepareStatement("UPDATE transcript_turn SET body = ? WHERE session_id = ?"
                    + " AND turn_no = (SELECT MIN(turn_no) FROM transcript_turn WHERE session_id = ?)")) {
                broken.setBytes(1, new byte[] {1, 2, 3});
                broken.setString(2, "conv-a");
                broken.setString(3, "conv-a");
                assertEquals(1, broken.executeUpdate(), "the conversation's first turn was not found to break");
            }
        }
        assertTrue(lane.turnsOf("conv-a").isEmpty(), "CONTROL: a read of the whole conversation meets the broken turn and gives nothing");

        ObjectNode asked = JSON.createObjectNode().put("kind", "recall").put("lane", "transcript").put("session", "conv-a").put("turns", 2);
        ToolResponse answered = experience.execute(asked);

        assertTrue(answered.isSuccess(), () -> "the last two turns were not given: " + answered.getError());
        JsonNode data = JSON.valueToTree(answered.getData());
        assertEquals(2, data.path("turns").size(), data::toString);
        String older = data.path("turns").get(0).toString();
        String newest = data.path("turns").get(1).toString();
        assertTrue(older.contains("question 4") && older.contains("answer 4"), "the first of the two is not the turn before the last, both sides: " + data);
        assertTrue(newest.contains("question 5") && newest.contains("answer 5"), "the second of the two is not the last turn, both sides: " + data);
        assertEquals(5, data.path("of").asInt(), "the count is not that of all the conversation's turns: " + data);
        assertTrue(!data.toString().contains("other question"), "a turn of another conversation was given: " + data);
    }

    @Test
    @DisplayName("K7: asked for more turns than a conversation holds, turns=N gives them all in order; an unknown conversation is still refused by name")
    void fewerTurnsThanAskedAndAnUnknownConversation() {
        for (int turn = 1; turn <= 2; turn++) {
            lane.append(new TranscriptStore.Turn("conv-a", "k" + turn, Instant.parse("2026-12-07T10:0" + turn + ":00Z"), "jawata-agent", "turn",
                "question " + turn, "answer " + turn, List.of()));
        }

        ToolResponse all = experience.execute(JSON.createObjectNode().put("kind", "recall").put("lane", "transcript").put("session", "conv-a").put("turns", 9));
        ToolResponse nobody = experience.execute(JSON.createObjectNode().put("kind", "recall").put("lane", "transcript").put("session", "conv-nobody").put("turns", 2));

        assertTrue(all.isSuccess(), () -> String.valueOf(all.getError()));
        JsonNode data = JSON.valueToTree(all.getData());
        assertEquals(2, data.path("turns").size(), data::toString);
        assertTrue(data.path("turns").get(0).toString().contains("question 1") && data.path("turns").get(1).toString().contains("question 2"),
            "the turns are not in their order: " + data);
        assertEquals(2, data.path("of").asInt(), data::toString);
        assertTrue(!nobody.isSuccess() && nobody.getError().getMessage().contains("conv-nobody"), () -> "an unknown conversation was not refused by name: "
            + (nobody.isSuccess() ? nobody.getData() : nobody.getError().getMessage()));
    }
}
