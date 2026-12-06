package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;

import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.tools.ShellTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * z111: a gate whose tool is the shell reads the shell's answer by its exit code: exit 0 is an answered gate with no errors, a
 * non-zero exit is an answered gate with one error, and a command that cannot run or runs out of time is not an answered gate.
 */
class ShellAsAGateTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path dir;

    private ObjectNode command(String line, Path folder) {
        return JSON.createObjectNode().put("command", line).put("folder", folder.toString());
    }

    /** The outcome of a gate step that names the shell with these arguments, given the shell's answer. */
    private static GateOutcome gate(ObjectNode arguments, ToolResponse response) {
        return ToolGateRunner.outcomeOf(new GatedStep(0, "shell", arguments), response, java.util.Set.of());
    }

    private static Object field(ToolResponse response, String name) {
        return response.getData() instanceof Map<?, ?> data ? data.get(name) : null;
    }

    @Test
    @DisplayName("z111: a shell command that exits 0 is an answered gate with no errors")
    void aShellCommandThatExitsZeroIsAnAnsweredGateWithNoErrors() {
        ObjectNode arguments = command("exit 0", dir);
        GateOutcome outcome = gate(arguments, new ShellTool().execute(arguments));
        assertAll(
            () -> assertTrue(outcome.succeeded(), "a shell gate that exited 0 was not answered: " + outcome.notAnsweredBecause()),
            () -> assertEquals(0, outcome.errorCount(), "a command that exited 0 counted errors"));
    }

    @Test
    @DisplayName("z111: a shell command that exits 3 is an answered gate with one error")
    void aShellCommandThatExitsThreeIsAnAnsweredGateWithOneError() {
        ObjectNode arguments = command("exit 3", dir);
        GateOutcome outcome = gate(arguments, new ShellTool().execute(arguments));
        assertAll(
            () -> assertTrue(outcome.succeeded(), "a shell gate that exited 3 was not answered: " + outcome.notAnsweredBecause()),
            () -> assertEquals(1, outcome.errorCount(), "a command that exited 3 did not count one error"));
    }

    @Test
    @DisplayName("z111: a shell command that cannot run in its folder, or runs past its time limit, is not an answered gate")
    void aShellCommandThatCannotRunOrTimesOutIsNotAnAnsweredGate() {
        ObjectNode noFolder = command("ls", dir.resolve("none"));
        ObjectNode slow = command("sleep 20", dir).put("timeoutSeconds", 1);
        assertAll(
            () -> assertFalse(gate(noFolder, new ShellTool().execute(noFolder)).succeeded(), "a missing folder was an answered gate"),
            () -> assertFalse(gate(slow, new ShellTool().execute(slow)).succeeded(), "a command past its time limit was an answered gate"));
    }

    @Test
    @DisplayName("z111: the shell's foreground answer publishes errorCount 0 for exit 0 and 1 for exit 3")
    void theAnswerPublishesTheErrorCountOfItsExitCode() {
        ToolResponse green = new ShellTool().execute(command("exit 0", dir));
        ToolResponse red = new ShellTool().execute(command("exit 3", dir));
        assertAll(
            () -> assertEquals(Integer.valueOf(0), field(green, "errorCount"), "the exit 0 answer does not publish errorCount 0"),
            () -> assertEquals(Integer.valueOf(1), field(red, "errorCount"), "the exit 3 answer does not publish errorCount 1"));
    }
}
