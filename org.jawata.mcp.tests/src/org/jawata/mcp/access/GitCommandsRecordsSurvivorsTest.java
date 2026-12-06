package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pins the lines of {@link GitCommands#records} that the mutation run left alive (2b-F, G1 to G5), each read from the code: the expected
 * result of every case is what {@code records} does on that line for that word list.
 */
class GitCommandsRecordsSurvivorsTest {

    private static boolean refused(String command) {
        return GitCommands.refusal(command).isPresent();
    }

    @Test
    @DisplayName("G1 (line 32, at >= words.size()): a wrapper with only its duration is not refused and does not throw")
    void timeoutWithOnlyItsDurationIsNotRefusedAndDoesNotThrow() {
        // programAt skips 'timeout' (a wrapper) and '5' (a duration), so at == size and records returns false at line 32.
        Optional<String> result = assertDoesNotThrow(() -> GitCommands.refusal("timeout 5"));
        assertFalse(result.isPresent(), "timeout 5 runs no program of its own");
    }

    @Test
    @DisplayName("G2 (line 39, the git option loop): a git flag with no subcommand is not refused and does not throw")
    void gitWithOnlyAFlagIsNotRefusedAndDoesNotThrow() {
        // rest is ["-x"]; the loop at line 39 steps past the flag to i == 1 == size, so line 42 answers false.
        Optional<String> result = assertDoesNotThrow(() -> GitCommands.refusal("git -x"));
        assertFalse(result.isPresent(), "git -x names no subcommand");
    }

    @Test
    @DisplayName("G3 (line 42, the git subcommand check): a git value option with its value and no subcommand is not refused and does not throw")
    void gitWithAValueOptionAndNoSubcommandIsNotRefusedAndDoesNotThrow() {
        // rest is ["-C", "/repo"]; -C is a value option, so i == 2 == size and line 42 answers false.
        Optional<String> result = assertDoesNotThrow(() -> GitCommands.refusal("git -C /repo"));
        assertFalse(result.isPresent(), "git -C /repo names no subcommand");
    }

    @Test
    @DisplayName("G4 (line 60, line >= 0): a shell's -c at the first word of its arguments still judges the line it is handed")
    void aShellRunningACommitIsRefused() {
        // rest is ["-c", "git commit -m x"]; indexOf("-c") is 0, the line is handed to refusal, which refuses it.
        assertTrue(refused("bash -c \"git commit -m x\""), "a shell running git commit is refused");
    }

    @Test
    @DisplayName("G5 (line 60, line + 1): a shell's -c with no line after it is not refused and does not throw; with the line it is refused")
    void bashDashCWithNoLineIsNotRefusedAndWithALineIsRefused() {
        // rest is ["-c"]: line + 1 == size, so the && short-circuits and records answers false without reading past the end.
        Optional<String> alone = assertDoesNotThrow(() -> GitCommands.refusal("bash -c"));
        assertFalse(alone.isPresent(), "bash -c with no line runs nothing");
        assertTrue(refused("bash -c \"git commit -m x\""), "bash -c with a commit line is refused");
    }

    @Test
    @DisplayName("git commit, git push and git with a value option before commit are refused; git status and git log are not")
    void gitCommitAndPushAreRefusedAndReadsAreNot() {
        assertTrue(refused("git commit -m x"));
        assertTrue(refused("git push"));
        assertTrue(refused("git -C /repo commit"));
        assertFalse(refused("git status"));
        assertFalse(refused("git log"));
    }

    @Test
    @DisplayName("gh release create, gh release delete and gh release upload behind -R are refused; gh release list and view and gh pr list are not")
    void ghReleaseWritesAreRefusedAndReadsAreNot() {
        assertTrue(refused("gh release create v1"));
        assertTrue(refused("gh -R x release upload v1 f"));
        assertTrue(refused("gh release delete v1"));
        assertFalse(refused("gh release list"));
        assertFalse(refused("gh release view v1"));
        assertFalse(refused("gh pr list"));
    }

    @Test
    @DisplayName("a line that only mentions a commit is not refused; a chained push is")
    void aLineThatOnlyMentionsACommitIsNotRefusedButAChainedPushIs() {
        // echo is not a git program, and its words carry no -c, so records answers false.
        assertFalse(refused("echo git commit"));
        // Shell.commands splits on &&, so the push is judged as its own command.
        assertTrue(refused("ls && git push"));
    }

    @Test
    @DisplayName("G-gh (lines 46 and 49): gh, gh with a flag, gh with a repo flag, and gh release with no subcommand are not refused and do not throw")
    void ghReleaseReadsAreNotRefusedAndDoNotThrow() {
        // gh: rest empty; gh -x: rest ["-x"], loop ends at size; gh -R x: rest ["-R","x"], i == 2 == size;
        // gh release: rest ["release"], i == 1 == size after the subcommand step. Each answers false at line 49 or line 56.
        assertFalse(assertDoesNotThrow(() -> GitCommands.refusal("gh")).isPresent(), "gh alone");
        assertFalse(assertDoesNotThrow(() -> GitCommands.refusal("gh -x")).isPresent(), "gh -x");
        assertFalse(assertDoesNotThrow(() -> GitCommands.refusal("gh -R x")).isPresent(), "gh -R x");
        assertFalse(assertDoesNotThrow(() -> GitCommands.refusal("gh release")).isPresent(), "gh release with no subcommand");
    }
}
