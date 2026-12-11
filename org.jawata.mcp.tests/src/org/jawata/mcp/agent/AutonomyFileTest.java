package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * D57 (m): the file the engine hands the principal's brain, holding the chat's one autocontinue state, so the jawata hook inside that brain
 * obeys the button and the typed commands alike.
 */
class AutonomyFileTest {

    @Test
    @DisplayName("D57 (m): the state file starts off, holds on and off as told, and is gone once closed")
    void theStateFileHoldsWhatItIsToldAndIsRemovedWhenClosed() throws Exception {
        AutonomyFile file = AutonomyFile.create();
        Path path = file.path();
        String start = Files.readString(path).strip();
        // 28i 1.5 (e) D2a-1: write takes the Mode and the engine's line; an empty line keeps the file as it was, one line
        file.write(org.jawata.mcp.execution.Mode.TEAM, "");
        String on = Files.readString(path).strip();
        file.write(org.jawata.mcp.execution.Mode.SINGLE, "");
        String off = Files.readString(path).strip();
        file.close();

        assertAll(
            () -> assertEquals("off", start, "a new file must not grant anything"),
            () -> assertEquals("on", on),
            () -> assertEquals("off", off),
            () -> assertFalse(Files.exists(path), "the file outlived its brain: " + path),
            () -> assertEquals("JAWATA_AUTONOMY_FILE", AutonomyFile.VARIABLE, "the hook reads this exact variable"));
    }

    private static String written(org.jawata.mcp.execution.Mode mode, String line) throws Exception {
        AutonomyFile file = AutonomyFile.create();
        try {
            file.write(mode, line);
            return Files.readString(file.path());
        } finally {
            file.close();
        }
    }

    @Test
    @DisplayName("28i 1.5 (e): told Team and a line, the file holds on, a newline and the line, and nothing after it")
    void aTeamFileHoldsOnAndTheLine() throws Exception {
        assertEquals("on\nTeam, no run", written(org.jawata.mcp.execution.Mode.TEAM, "Team, no run"));
    }

    @Test
    @DisplayName("28i 1.5 (e): told Single and a line, the file holds off, a newline and the line, and nothing after it")
    void aSingleFileHoldsOffAndTheLine() throws Exception {
        assertEquals("off\nSingle, no run", written(org.jawata.mcp.execution.Mode.SINGLE, "Single, no run"));
    }

    @Test
    @DisplayName("28i 1.5 (e): told no line, empty or null, the file stays one line, on or off with its newline, as before")
    void aFileWithoutALineIsOneLine() throws Exception {
        assertAll(
            () -> assertEquals("on\n", written(org.jawata.mcp.execution.Mode.TEAM, "")),
            () -> assertEquals("off\n", written(org.jawata.mcp.execution.Mode.SINGLE, "")),
            () -> assertEquals("on\n", written(org.jawata.mcp.execution.Mode.TEAM, null)),
            () -> assertEquals("off\n", written(org.jawata.mcp.execution.Mode.SINGLE, null)));
    }

    @Test
    @DisplayName("28i 1.5 (e): a second write replaces the content, it is not appended, and a shorter one leaves nothing of the longer")
    void aSecondWriteReplacesTheContent() throws Exception {
        AutonomyFile file = AutonomyFile.create();
        try {
            file.write(org.jawata.mcp.execution.Mode.TEAM, "Team, a long line that is replaced");
            file.write(org.jawata.mcp.execution.Mode.SINGLE, "Single");
            String second = Files.readString(file.path());
            file.write(org.jawata.mcp.execution.Mode.TEAM, "");
            String third = Files.readString(file.path());
            assertAll(
                () -> assertEquals("off\nSingle", second),
                () -> assertEquals("on\n", third));
        } finally {
            file.close();
        }
    }
}
