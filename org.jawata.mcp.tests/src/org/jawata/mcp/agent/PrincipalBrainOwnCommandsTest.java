package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.SeatTree;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Row 28hb-286, step K1: the commands the chat lists for main come from main's current program, through that program's adapter. The programs
 * here are stand-ins that are registered under a brain's name and never started: nothing in this class starts an agent, because
 * {@code ownCommands} reads the adapter of the program and no more.
 */
class PrincipalBrainOwnCommandsTest {

    private static final String REGISTRY = "{\"claude-code\":{\"command\":[\"stand-in-never-started\"]},"
        + "\"codex\":{\"command\":[\"stand-in-never-started\"]}}";

    @TempDir
    Path dir;

    private PrincipalBrain over(Optional<AcpBrainSession.Program> program) {
        return new PrincipalBrain(HostProcesses.system(), program, HireSite.in(dir), null, List.of("inspect"),
            new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("main on the claude-code stand-in lists exactly one command of its program, compact, in the group utility")
    void mainOnClaudeListsCompactInTheUtilityGroup() {
        PrincipalBrain brain = over(AcpBrainSession.programFor(REGISTRY, "claude-code"));
        List<AdvertisedCommand> commands = brain.ownCommands();
        assertEquals(1, commands.size(), "main on claude-code lists " + commands);
        assertEquals("compact", commands.get(0).name());
        assertEquals("utility", commands.get(0).group());
        assertFalse(commands.get(0).description().isBlank(), "compact is listed with no description");
    }

    @Test
    @DisplayName("the same main, once its program was changed to the codex stand-in, lists no command of its program")
    void mainChangedToCodexListsNone() {
        PrincipalBrain brain = over(AcpBrainSession.programFor(REGISTRY, "claude-code"));
        assertEquals(1, brain.ownCommands().size(), "main on claude-code lists " + brain.ownCommands());
        assertTrue(brain.useBrain(REGISTRY, "codex"));
        assertTrue(brain.ownCommands().isEmpty(), "main on codex lists " + brain.ownCommands());
    }

    @Test
    @DisplayName("main with no program lists no command of its program")
    void mainWithNoProgramListsNone() {
        assertTrue(over(Optional.empty()).ownCommands().isEmpty());
    }
}
