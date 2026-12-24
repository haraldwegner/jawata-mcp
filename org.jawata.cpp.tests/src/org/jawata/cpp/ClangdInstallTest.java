package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M8 slice A: ClangdInstall finds clangd on a PATH value and reads its version; minimum 20.
 * The stubs are shell scripts in a folder under /tmp; the real PATH is never read or changed.
 */
class ClangdInstallTest {

    private static Path folder() throws IOException {
        return Files.createTempDirectory(Path.of("/tmp"), "jawata-clangd-stub-");
    }

    private static Path stub(Path dir, String name, String line) throws IOException {
        Path p = dir.resolve(name);
        Files.writeString(p, "#!/bin/sh\necho '" + line + "'\n");
        assertTrue(p.toFile().setExecutable(true), "the stub is executable: " + p);
        return p;
    }

    @Test
    void anEmptyFolderRefusesWithNoClangdInstalled() throws IOException {
        ClangdInstall.Outcome outcome = ClangdInstall.find(folder().toString());
        assertEquals("No clangd is installed; jawata needs clangd 20 or newer for C++.", outcome.refusal());
        assertNull(outcome.install());
    }

    @Test
    void aClangdOfVersion19RefusesNamingItsVersionAndPath() throws IOException {
        Path dir = folder();
        Path clangd = stub(dir, "clangd", "clangd version 19.1.0");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString());
        assertEquals("The installed clangd is version 19.1.0 at " + clangd.toAbsolutePath()
            + "; jawata needs 20 or newer.", outcome.refusal());
        assertNull(outcome.install());
    }

    @Test
    void aVendorPrefixedClangdOf23IsAcceptedWithItsVersionAndMajor() throws IOException {
        Path dir = folder();
        stub(dir, "clangd", "Ubuntu clangd version 23.1.8 (++20261221081147+8bd1f7f0e771-1~exp1~20261221081245.112)");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString());
        assertNotNull(outcome.install(), "a clangd of 23 is accepted");
        assertEquals("23.1.8", outcome.install().version());
        assertEquals(23, outcome.install().major());
        assertNull(outcome.refusal());
    }

    @Test
    void aClangdOf20IsAccepted() throws IOException {
        Path dir = folder();
        stub(dir, "clangd", "clangd version 20.0.0");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString());
        assertNotNull(outcome.install(), "a clangd of 20 is accepted");
        assertEquals(20, outcome.install().major());
        assertNull(outcome.refusal());
    }

    @Test
    void thePlainClangdWinsOverANumberedOne() throws IOException {
        Path dir = folder();
        stub(dir, "clangd", "clangd version 21.1.0");
        stub(dir, "clangd-22", "clangd version 22.1.0");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString());
        assertNotNull(outcome.install());
        assertEquals("21.1.0", outcome.install().version());
    }

    @Test
    void theHighestNumberedClangdWinsByNumberNotByText() throws IOException {
        Path dir = folder();
        stub(dir, "clangd-9", "clangd version 9.0.0");
        stub(dir, "clangd-21", "clangd version 21.1.0");
        stub(dir, "clangd-20", "clangd version 20.1.0");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString());
        assertNotNull(outcome.install());
        assertEquals("21.1.0", outcome.install().version());
    }

    @Test
    void anAppleClangdRefusesWithTheInstallAdvice() throws IOException {
        Path dir = folder();
        stub(dir, "clangd", "Apple clangd version 15.0.0 (clang-1500.3.9.4)");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString());
        assertNotNull(outcome.refusal());
        assertTrue(outcome.refusal().contains("Apple"), "the refusal names Apple: " + outcome.refusal());
        assertTrue(outcome.refusal().contains("install LLVM's clangd 20 or newer"),
            "the refusal gives the install advice: " + outcome.refusal());
    }

    @Test
    void aProgramPrintingNoVersionRefusesSayingSo() throws IOException {
        Path dir = folder();
        stub(dir, "clangd", "hello");
        ClangdInstall.Outcome outcome = ClangdInstall.find(dir.toString());
        assertNotNull(outcome.refusal());
        assertTrue(outcome.refusal().contains("printed no clangd version"),
            "the refusal says no version was printed: " + outcome.refusal());
    }

    @Test
    void theFirstFolderOnThePathDecides() throws IOException {
        Path first = folder();
        Path second = folder();
        Path firstClangd = stub(first, "clangd", "clangd version 19.1.0");
        stub(second, "clangd", "clangd version 23.1.0");
        String pathValue = first + File.pathSeparator + second;
        ClangdInstall.Outcome outcome = ClangdInstall.find(pathValue);
        assertNotNull(outcome.refusal());
        assertTrue(outcome.refusal().contains(firstClangd.toAbsolutePath().toString()),
            "the refusal names the first folder's clangd: " + outcome.refusal());
    }
}
