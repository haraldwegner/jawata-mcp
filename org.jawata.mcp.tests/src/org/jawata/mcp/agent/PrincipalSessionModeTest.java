package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.execution.Mode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The mode of the chat (sprint 28i, 1.5 (a1)): Team is today's autonomy ON, Single is today's autonomy OFF. Only the person's channel sets it,
 * it holds until the person sets it again, and it is independent of the autonomy flag in this part.
 */
class PrincipalSessionModeTest {

    @Test
    @DisplayName("a new session reads the mode that matches the autonomy flag's default (off, so Single)")
    void aNewSessionReadsTheDefaultMode() {
        PrincipalSession session = new PrincipalSession("mode-a", "/w", false);

        Mode matchingTheFlag = session.autonomy() ? Mode.TEAM : Mode.SINGLE;

        assertAll(
            () -> assertFalse(session.autonomy(), "the flag's default is no longer off"),
            () -> assertEquals(Mode.SINGLE, session.mode()),
            () -> assertEquals(matchingTheFlag, session.mode()));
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
    @DisplayName("the mode set once holds through the setters and reads a prompt path touches, three times over")
    void theModeHoldsAcrossTheUseOfTheSession() {
        PrincipalSession session = new PrincipalSession("mode-d", "/w", false);
        session.setMode(Channel.HOST, Mode.TEAM);

        for (int prompt = 0; prompt < 3; prompt++) {
            session.setAutonomy(Channel.HOST, prompt % 2 == 0);
            session.setAutonomy(Channel.BRAIN, true);
            session.setMode(Channel.BRAIN, Mode.SINGLE);
            session.id();
            session.cwd();
            session.side();
            session.identity();
            session.autonomy();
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

    @Test
    @DisplayName("setting the mode does not change the autonomy flag, and setting the flag does not change the mode")
    void theModeAndTheAutonomyFlagAreIndependent() {
        PrincipalSession session = new PrincipalSession("mode-e", "/w", false);

        session.setMode(Channel.HOST, Mode.TEAM);
        boolean flagAfterTeam = session.autonomy();
        session.setMode(Channel.HOST, Mode.SINGLE);
        boolean flagAfterSingle = session.autonomy();
        session.setAutonomy(Channel.HOST, true);
        Mode modeAfterFlagOn = session.mode();
        session.setMode(Channel.HOST, Mode.TEAM);
        session.setAutonomy(Channel.HOST, false);
        Mode modeAfterFlagOff = session.mode();

        assertAll(
            () -> assertFalse(flagAfterTeam, "Team switched the flag"),
            () -> assertFalse(flagAfterSingle, "Single switched the flag"),
            () -> assertEquals(Mode.SINGLE, modeAfterFlagOn, "the flag switched the mode"),
            () -> assertEquals(Mode.TEAM, modeAfterFlagOff, "ending the flag switched the mode"));
    }
}
