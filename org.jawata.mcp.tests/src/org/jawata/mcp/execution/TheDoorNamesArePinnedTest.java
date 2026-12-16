package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The door's two sides, the engine and the studio's forwarder program, agree on nine names. They are written in the plan file
 * {@code jawata-plans/sprint-28/mcp/28i-evidence/b1-cut/b1-build-cut.md}, section "Names pinned for the two sides" (the two engine start
 * variables and the six variables of the agent's one tool server, and its name). The literals below are copied from that section, so a
 * rename in the engine is a red test and not a door the studio cannot read.
 */
class TheDoorNamesArePinnedTest {

    @Test
    @DisplayName("E6b: every name of SelfEndpoint.Door, and the server's name, is the literal written in b1-build-cut.md")
    void everyNameIsTheLiteralOfThePlan() {
        assertAll(
            () -> assertEquals("JAWATA_DOOR_PROGRAM", SelfEndpoint.Door.ENV_PROGRAM),
            () -> assertEquals("JAWATA_DOOR_ROUTES", SelfEndpoint.Door.ENV_ROUTES),
            () -> assertEquals("JAWATA_DOOR_SESSION", SelfEndpoint.Door.ENV_SESSION),
            () -> assertEquals("JAWATA_DOOR_HOST", SelfEndpoint.Door.ENV_HOST),
            () -> assertEquals("JAWATA_DOOR_CHAT_SESSION", SelfEndpoint.Door.ENV_CHAT_SESSION),
            () -> assertEquals("JAWATA_DOOR_WINDOW", SelfEndpoint.Door.ENV_WINDOW),
            () -> assertEquals("JAWATA_DOOR_CWD", SelfEndpoint.Door.ENV_CWD),
            () -> assertEquals("JAWATA_DOOR_JAVA_WORKSPACE", SelfEndpoint.Door.ENV_JAVA_WORKSPACE),
            () -> assertEquals("jawata", SelfEndpoint.SERVER_NAME));
    }
}
