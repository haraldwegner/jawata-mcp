package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.execution.Mode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The mode of the chat (sprint 28i, 1.5 (a1)): Team or Single, and a new session is Single. Only the person's channel sets it, and it holds
 * until the person sets it again.
 */
class PrincipalSessionModeTest {

    @Test
    @DisplayName("a new session nobody has set reads Single")
    void aNewSessionReadsTheDefaultMode() {
        PrincipalSession session = new PrincipalSession("mode-a", "/w", false);

        assertEquals(Mode.SINGLE, session.mode());
    }

    @Test
    @DisplayName("the person's channel sets Single and Team and reads each back")
    void theHostSetsEachModeAndReadsItBack() {
        PrincipalSession session = new PrincipalSession("mode-b", "/w", false);

        boolean team = session.setMode(Channel.HOST, Mode.TEAM);
        Mode afterTeam = session.mode();
        boolean single = session.setMode(Channel.HOST, Mode.SINGLE);
        Mode afterSingle = session.mode();

        assertAll(
            () -> assertTrue(team, "setting Team was refused"),
            () -> assertEquals(Mode.TEAM, afterTeam),
            () -> assertTrue(single, "setting Single was refused"),
            () -> assertEquals(Mode.SINGLE, afterSingle));
    }

    @Test
    @DisplayName("a call from any channel but the person's is refused and the mode stays as it was")
    void aCallFromAnotherChannelIsRefusedAndChangesNothing() {
        for (Channel from : Channel.values()) {
            if (from == Channel.HOST) {
                continue;
            }
            PrincipalSession session = new PrincipalSession("mode-c-" + from, "/w", false);
            session.setMode(Channel.HOST, Mode.TEAM);

            boolean toSingle = session.setMode(from, Mode.SINGLE);
            Mode afterTeam = session.mode();
            session.setMode(Channel.HOST, Mode.SINGLE);
            boolean toTeam = session.setMode(from, Mode.TEAM);
            Mode afterSingle = session.mode();

            assertAll(from.name(),
                () -> assertFalse(toSingle, "accepted from " + from + " while Team"),
                () -> assertEquals(Mode.TEAM, afterTeam, "changed by " + from),
                () -> assertFalse(toTeam, "accepted from " + from + " while Single"),
                () -> assertEquals(Mode.SINGLE, afterSingle, "changed by " + from));
        }
    }

    @Test
    @DisplayName("the mode set once holds through the refused setter and the reads a prompt path touches, three times over")
    void theModeHoldsAcrossTheUseOfTheSession() {
        PrincipalSession session = new PrincipalSession("mode-d", "/w", false);
        session.setMode(Channel.HOST, Mode.TEAM);

        for (int prompt = 0; prompt < 3; prompt++) {
            session.setMode(Channel.BRAIN, Mode.SINGLE);
            session.id();
            session.cwd();
            session.side();
            session.identity();
            session.mode();
        }

        assertEquals(Mode.TEAM, session.mode());
    }

    @Test
    @DisplayName("the mode type of the execution package has Team and then Single, in that order")
    void theModeEnumHasTeamThenSingle() {
        org.jawata.mcp.execution.Mode[] values = org.jawata.mcp.execution.Mode.values();

        assertEquals(2, values.length, "the number of modes");
        assertEquals("TEAM", values[0].name(), "the first mode");
        assertEquals("SINGLE", values[1].name(), "the second mode");
    }
}
