package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 2b_0, the architect's C2b finding 2: the reports that wait for the principal's turn are given as one turn (9a5b8521), and one report whose
 * text could not be read made the whole batch fail, with every report in it already marked delivered, so none reached the brain. Each text is
 * now read on its own: one that fails is named in its place and the others still come.
 */
class AcpServerTurnTextTest {

    @Test
    @DisplayName("a batch in which one report's text cannot be read still carries the others, and names the one that failed")
    void oneUnreadableReportDoesNotTakeTheOthersWithIt() {
        List<AcpServer.WaitingTurn> batch = List.of(
            new AcpServer.WaitingTurn("[report of Ada · developer]", () -> "work of Ada", () -> { }),
            new AcpServer.WaitingTurn("[report of Ben · developer]", () -> {
                throw new IllegalStateException("its record file is gone");
            }, () -> { }),
            new AcpServer.WaitingTurn("[report of Cyd · developer]", () -> "work of Cyd", () -> { }));

        String text = AcpServer.textOf(batch);

        assertTrue(text.contains("work of Ada") && text.contains("work of Cyd"), "a report beside the unreadable one was lost: " + text);
        assertTrue(text.contains("[report of Ben · developer]") && text.contains("could not read") && text.contains("its record file is gone"),
            "the unreadable report is not named with why: " + text);
    }
}
