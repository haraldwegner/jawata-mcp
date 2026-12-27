package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.Test;

/** Proves that StandInOnlyHost refuses a real agent program and lets a stand-in or any other program through. */
class StandInOnlyHostTest {

    private static final List<String> REAL_AGENT_NAMES =
            List.of("cursor-agent", "agent", "claude", "agy", "copilot", "codex", "gemini");

    /** A delegate that counts the starts it is asked for and starts nothing. */
    private static final class CountingDelegate implements HostProcesses {
        int starts;

        @Override
        public Process start(HostCommand command) {
            starts++;
            return null;
        }

        @Override
        public HostProcessOutcome run(HostCommand command) {
            return null;
        }

        @Override
        public List<String> executableCandidates(String base) {
            return List.of();
        }

        @Override
        public List<String> wrapperNames(String base) {
            return List.of();
        }
    }

    @Test
    void aRealAgentOutsideTheTemporaryFolderIsRefusedAndNeverReachesTheDelegate() {
        for (String name : REAL_AGENT_NAMES) {
            CountingDelegate delegate = new CountingDelegate();
            StandInOnlyHost host = new StandInOnlyHost(delegate);
            HostCommand command = HostCommand.of(List.of("/usr/bin/" + name));
            assertThrows(AssertionError.class, () -> host.start(command), "start of /usr/bin/" + name);
            assertEquals(0, delegate.starts, "delegate starts for /usr/bin/" + name);
        }
    }

    @Test
    void aStandInScriptNamedAsAnAgentUnderTheTemporaryFolderReachesTheDelegateOnce() throws IOException {
        Path folder = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "stand-in-agent-");
        try {
            Path script = folder.resolve("cursor-agent");
            Files.writeString(script, "#!/bin/sh\nexit 0\n");
            script.toFile().setExecutable(true);
            CountingDelegate delegate = new CountingDelegate();
            StandInOnlyHost host = new StandInOnlyHost(delegate);
            HostCommand command = HostCommand.of(List.of(script.toString()));
            assertDoesNotThrow(() -> host.start(command));
            assertEquals(1, delegate.starts, "delegate starts for the stand-in script");
        } finally {
            Files.deleteIfExists(folder.resolve("cursor-agent"));
            Files.deleteIfExists(folder);
        }
    }

    @Test
    void aRealAgentInAMissingWorkingFolderReachesTheDelegateOnceAndIsNotRefusedHere() {
        CountingDelegate delegate = new CountingDelegate();
        StandInOnlyHost host = new StandInOnlyHost(delegate);
        Path missing = Path.of(System.getProperty("java.io.tmpdir"), "stand-in-missing-" + System.nanoTime());
        HostCommand command = HostCommand.of(List.of("/usr/bin/claude")).in(missing);
        assertDoesNotThrow(() -> host.start(command));
        assertEquals(1, delegate.starts, "delegate starts for /usr/bin/claude in a missing folder");
    }

    @Test
    void aJavaProgramOfTheJdkReachesTheDelegateOnce() {
        CountingDelegate delegate = new CountingDelegate();
        StandInOnlyHost host = new StandInOnlyHost(delegate);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        HostCommand command = HostCommand.of(List.of(java));
        assertDoesNotThrow(() -> host.start(command));
        assertEquals(1, delegate.starts, "delegate starts for " + java);
    }
}
