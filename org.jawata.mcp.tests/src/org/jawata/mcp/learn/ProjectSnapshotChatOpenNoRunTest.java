package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * R1.2-4 (F4): "no chat is open" is said only when no chat is open. A chat that is open and holds no run (chat null, open true) is a chat, and
 * an order that waits beside it gets no such reason.
 */
class ProjectSnapshotChatOpenNoRunTest {

    @Test
    @DisplayName("a waiting order beside an open chat that holds no run has no reason to wait; with no chat open the reason is no chat is open")
    void anOpenChatWithoutARunIsAChat() {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "plans").applied());

        JsonNode openWithoutRun = ProjectSnapshot.of(record, new RunBlock(null, false, "single", false, true)).path("orders").get(0);
        JsonNode closed = ProjectSnapshot.of(record, new RunBlock(null, false, "single", false, false)).path("orders").get(0);

        assertAll(
            () -> assertEquals("WAITING", openWithoutRun.path("state").asText()),
            () -> assertEquals("", openWithoutRun.path("waits").asText(), "a chat is open: no such reason"),
            () -> assertEquals(ProjectSnapshot.NO_CHAT_IS_OPEN, closed.path("waits").asText(), "no chat is open"));
    }
}
