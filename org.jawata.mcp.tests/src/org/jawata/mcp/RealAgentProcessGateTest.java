package org.jawata.mcp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.Test;

/**
 * Pins the test-side rule that a test JVM may start only stand-in agent programs: a real agent
 * program found outside the temporary folder is refused with an AssertionError naming its absolute
 * path. The guard is a SecurityManager, so the end-to-end case needs the JVM flag
 * -Djava.security.manager=allow, which the launcher build/test-path.sh gives.
 */
class RealAgentProcessGateTest {

    private static final List<String> REAL_AGENTS = List.of(
            "cursor-agent", "agent", "claude", "claude-agent-acp", "agy", "copilot", "codex", "gemini");

    @Test
    void aRealAgentOutsideTheTempFolderIsRefusedWithItsAbsolutePathInTheMessage() throws IOException {
        Path outside = Files.createTempDirectory("r9d-outside");
        Path temp = Files.createTempDirectory("r9d-temp");
        Path fake = executable(outside.resolve("home/.local/bin"), "cursor-agent");

        String message = RealAgentProcessGate.refusalFor("cursor-agent", fake, temp);

        assertNotNull(message);
        assertTrue(message.contains(fake.toAbsolutePath().toString()), message);
        assertTrue(message.contains("tests use stand-in agents only"), message);
    }

    @Test
    void eachRealAgentOutsideTheTempFolderIsRefused() throws IOException {
        Path outside = Files.createTempDirectory("r9d-outside");
        Path temp = Files.createTempDirectory("r9d-temp");
        for (String name : REAL_AGENTS) {
            Path fake = executable(outside.resolve("bin-" + name), name);
            assertNotNull(RealAgentProcessGate.refusalFor(name, fake, temp), name);
        }
    }

    @Test
    void aRealAgentNameUnderTheTempFolderIsAllowed() throws IOException {
        Path temp = Files.createTempDirectory("r9d-temp");
        for (String name : REAL_AGENTS) {
            Path stand = executable(temp.resolve("stand-" + name), name);
            assertNull(RealAgentProcessGate.refusalFor(name, stand, temp), name);
        }
    }

    @Test
    void gitOutsideTheTempFolderIsAllowed() throws IOException {
        Path outside = Files.createTempDirectory("r9d-outside");
        Path temp = Files.createTempDirectory("r9d-temp");
        Path git = executable(outside.resolve("bin"), "git");

        assertNull(RealAgentProcessGate.refusalFor("git", git, temp));
    }

    @Test
    void aSymlinkUnderTheTempFolderToAFileOutsideItIsRefusedBecauseTheRealPathCounts() throws IOException {
        Path outside = Files.createTempDirectory("r9d-outside");
        Path temp = Files.createTempDirectory("r9d-temp");
        Path realFile = executable(outside.resolve("bin"), "cursor-agent");
        Path link = temp.resolve("cursor-agent");
        Files.createSymbolicLink(link, realFile);

        String message = RealAgentProcessGate.refusalFor("cursor-agent", link, temp);

        assertNotNull(message, "a symlink to a real agent outside the temp folder must be refused");
        assertTrue(message.contains(link.toAbsolutePath().toString()), message);
    }

    @Test
    void aNameThatResolvesToNoFileIsAllowed() throws IOException {
        Path temp = Files.createTempDirectory("r9d-temp");
        Path missing = Path.of("/jawata-no-such-folder/.local/bin/cursor-agent");

        assertNull(RealAgentProcessGate.refusalFor("cursor-agent", missing, temp));
    }

    @Test
    void startingAFakeRealAgentOutsideTheTempFolderThrowsAnAssertionErrorNamingItsPath() throws IOException {
        RealAgentProcessGate.install();
        assertInstanceOf(RealAgentProcessGate.class, System.getSecurityManager(),
                "this test needs -Djava.security.manager=allow, which build/test-path.sh gives the test JVM");
        Path base = workingFolderOutsideTheTempDir();
        Path folder = Files.createTempDirectory(base, "r9d-gate");
        try {
            Path fake = executable(folder, "cursor-agent");

            AssertionError error = assertThrows(AssertionError.class,
                    () -> HostProcesses.system().run(HostCommand.of(fake.toAbsolutePath().toString())));

            assertTrue(error.getMessage().contains(fake.toAbsolutePath().toString()), error.getMessage());
        } finally {
            deleteTree(folder);
        }
    }

    @Test
    void isAStartIsTrueForAStackThatHoldsAProcessBuilderStartFrame() {
        StackTraceElement[] stack = {
                new StackTraceElement("org.jawata.mcp.engine.HostCall", "run", "HostCall.java", 10),
                new StackTraceElement("java.lang.ProcessBuilder", "start", "ProcessBuilder.java", 1100),
                new StackTraceElement("org.jawata.mcp.tests.Caller", "main", "Caller.java", 5)};

        assertTrue(RealAgentProcessGate.isAStart(stack));
    }

    @Test
    void isAStartIsFalseForAFileProbeWithNoProcessBuilderFrame() {
        StackTraceElement[] stack = {
                new StackTraceElement("sun.nio.fs.UnixFileSystemProvider", "isExecutable", "UnixFileSystemProvider.java", 1),
                new StackTraceElement("java.nio.file.Files", "isExecutable", "Files.java", 2),
                new StackTraceElement("org.jawata.mcp.engine.BrainRoster", "locate", "BrainRoster.java", 467)};

        assertFalse(RealAgentProcessGate.isAStart(stack));
    }

    @Test
    void aPermissionProbeOfAFakeRealAgentOutsideTheTempFolderIsNotRefused() throws IOException {
        RealAgentProcessGate.install();
        Path base = workingFolderOutsideTheTempDir();
        Path folder = Files.createTempDirectory(base, "r13-probe");
        try {
            Path fake = executable(folder, "cursor-agent");

            assertDoesNotThrow(() -> Files.isExecutable(fake));
        } finally {
            deleteTree(folder);
        }
    }

    @Test
    void installDoesNotThrowWhenTheJvmHasNoSecurityManagerFlag() {
        assertDoesNotThrow(RealAgentProcessGate::install);
    }

    /** The folder the end-to-end case starts its fake in: the working folder, or /dev/shm when that is under java.io.tmpdir. */
    private static Path workingFolderOutsideTheTempDir() throws IOException {
        Path userDir = Path.of(System.getProperty("user.dir")).toRealPath();
        Path tmp = Path.of(System.getProperty("java.io.tmpdir")).toRealPath();
        return userDir.startsWith(tmp) ? Path.of("/dev/shm") : userDir;
    }

    private static Path executable(Path folder, String name) throws IOException {
        Files.createDirectories(folder);
        Path file = folder.resolve(name);
        Files.writeString(file, "#!/bin/sh\nexit 0\n");
        file.toFile().setExecutable(true);
        return file;
    }

    private static void deleteTree(Path folder) throws IOException {
        try (var walk = Files.walk(folder)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }
}
