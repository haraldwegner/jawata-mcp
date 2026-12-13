package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Measurement (E2a, instruction 3): what {@link ClaudeCodeDialect} builds for a Claude Code seat that must not write and lists
 * {@code experience}, when it is given the hiring resident's endpoint. This is a green measurement on today's code; it decides which side of
 * the architect's disagreement 2 (C2d-architect-watch F1) is wrong. It starts no Claude program.
 */
class ClaudeSeatWriteMeasurementTest {

    private static final SelfEndpoint SELF = new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token");

    private static final List<String> EDITORS = List.of("Edit", "Write", "NotebookEdit");

    @Test
    @DisplayName("E2a (c): the built command line withholds the editors for a non-writing Claude seat that lists experience")
    void theBuiltCommandWithholdsTheEditorsFromANonWritingClaudeSeatThatListsExperience() {
        // The seat that must not write: no editor in its list, so the hire is read-only and no built-in reader is named.
        List<String> seatTools = List.of("inspect", "experience");
        ClaudeCodeDialect dialect = new ClaudeCodeDialect("claude", 12, null, true, SELF, List.of(), List.of());

        List<String> argv = dialect.command("Describe the package.", seatTools);

        int toolsAt = argv.indexOf("--tools");
        int modeAt = argv.indexOf("--permission-mode");
        assertTrue(toolsAt >= 0, "the command line must send --tools when an endpoint is given: " + argv);
        String offered = argv.get(toolsAt + 1);
        assertEquals("", offered,
            "the CLI's own built-in tools offered to a non-writing seat must be none (--tools \"\"): " + argv);
        for (String editor : EDITORS) {
            assertFalse(offered.contains(editor),
                "the CLI's own editor " + editor + " must not be offered to a non-writing seat: " + argv);
        }
        assertTrue(modeAt >= 0, "the command line must send --permission-mode: " + argv);
        assertEquals("manual", argv.get(modeAt + 1),
            "with the resident's endpoint the mode is manual, not plan (plan mode bounds nothing there and reads as forbidding run_tests): " + argv);
        assertFalse(argv.contains("plan"), "no argument may be plan mode for an endpoint seat: " + argv);
        assertTrue(argv.contains("mcp__jawata__experience") && argv.contains("mcp__jawata__inspect"),
            "the seat's jawata operations are named as the CLI sees them in the allowlist: " + argv);
    }
}
