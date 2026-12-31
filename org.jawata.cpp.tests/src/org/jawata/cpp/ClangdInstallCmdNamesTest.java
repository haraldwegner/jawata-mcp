package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * ClangdInstall on Windows also accepts clangd.cmd and clangd-NN.cmd; a real .exe is preferred over a .cmd.
 * The stubs are shell scripts in a folder under /tmp; the real PATH is never read or changed.
 */
class ClangdInstallCmdNamesTest {

    private static Path folder() throws IOException {
        return Files.createTempDirectory("jawata-clangd-cmd-").toRealPath();
    }

    private static Path stub(Path dir, String name, String line) throws IOException {
        Path p = FakeClangdLauncher.writeNamed(dir, name, "stub", line);
        assertTrue(p.toFile().canExecute(), "the stub is executable: " + p);
        return p;
    }

    @Test
    void aClangdCmdIsFoundOnWindows() throws IOException {
        Path dir = folder();
        stub(dir, "clangd.cmd", "clangd version 23.1.8 (stub)");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString(), "Windows 11");
        assertNotNull(outcome.install(), "a clangd.cmd is accepted on Windows: " + outcome.refusal());
        assertTrue(outcome.install().executable().toString().endsWith("clangd.cmd"),
            "the found install is the clangd.cmd: " + outcome.install().executable());
        assertEquals("23.1.8", outcome.install().version());
    }

    @Test
    void aClangdCmdIsRefusedOnLinux() throws IOException {
        Path dir = folder();
        stub(dir, "clangd.cmd", "clangd version 23.1.8 (stub)");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString(), "Linux");
        assertNull(outcome.install());
        assertTrue(outcome.refusal().contains("No clangd is installed"),
            "the refusal says no clangd is installed: " + outcome.refusal());
    }

    @Test
    void aClangdCmdIsRefusedOnMacOs() throws IOException {
        Path dir = folder();
        stub(dir, "clangd.cmd", "clangd version 23.1.8 (stub)");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString(), "Mac OS X");
        assertNull(outcome.install());
        assertTrue(outcome.refusal().contains("No clangd is installed"),
            "the refusal says no clangd is installed: " + outcome.refusal());
    }

    @Test
    void aClangdExeWinsOverAClangdCmdOnWindows() throws IOException {
        assumeFalse(System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win"), "a stub script cannot be started under an .exe name on a Windows host");
        Path dir = folder();
        stub(dir, "clangd.exe", "clangd version 23.1.8");
        stub(dir, "clangd.cmd", "clangd version 21.0.0");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString(), "Windows 11");
        assertNotNull(outcome.install(), "a clangd.exe is accepted: " + outcome.refusal());
        assertTrue(outcome.install().executable().toString().endsWith("clangd.exe"),
            "the .exe is preferred: " + outcome.install().executable());
        assertEquals("23.1.8", outcome.install().version());
    }

    @Test
    void theHighestNumberedClangdCmdWinsOnWindows() throws IOException {
        Path dir = folder();
        stub(dir, "clangd-20.cmd", "clangd version 20.1.0");
        stub(dir, "clangd-21.cmd", "clangd version 21.1.0");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString(), "Windows 11");
        assertNotNull(outcome.install(), "a clangd-NN.cmd is accepted: " + outcome.refusal());
        assertTrue(outcome.install().executable().toString().endsWith("clangd-21.cmd"),
            "the highest number wins: " + outcome.install().executable());
        assertEquals("21.1.0", outcome.install().version());
    }

    @Test
    void aNumberedExeWinsOverANumberedCmdOfTheSameNumberOnWindows() throws IOException {
        assumeFalse(System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win"), "a stub script cannot be started under an .exe name on a Windows host");
        Path dir = folder();
        stub(dir, "clangd-21.exe", "clangd version 21.1.0");
        stub(dir, "clangd-21.cmd", "clangd version 21.0.0");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString(), "Windows 11");
        assertNotNull(outcome.install(), "a clangd-NN.exe is accepted: " + outcome.refusal());
        assertTrue(outcome.install().executable().toString().endsWith("clangd-21.exe"),
            "the .exe is preferred for the same number: " + outcome.install().executable());
        assertEquals("21.1.0", outcome.install().version());
    }
}
