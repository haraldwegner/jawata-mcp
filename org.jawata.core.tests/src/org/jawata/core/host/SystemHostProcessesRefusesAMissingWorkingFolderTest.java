package org.jawata.core.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sprint 28i, R1.1 stage 5 repair, step M6 (plan row 5.8): a hire whose working folder does not exist is refused before its program is
 * started, and the refusal names the folder by its full path. The program named here is a stand-in that never exists, so no real
 * program is run by any of these tests.
 */
class SystemHostProcessesRefusesAMissingWorkingFolderTest {

    /** A program that does not exist: it is never run, and only the refusal of the folder is asked about. */
    private static final String NEVER_RUN = "/tmp/jawata-m6-never-run-program";

    /** The check's own words; the JDK's refusal of a missing directory does not carry them. */
    private static final String THE_CHECKS_WORDS = "does not exist or is not a folder";

    @TempDir
    Path scratch;

    @Test
    @DisplayName("a working folder that does not exist is refused before a program starts, and the refusal names its full path and says it does not exist")
    void aMissingFolderIsRefusedNamingItsFullPath() {
        Path missing = scratch.resolve("no-such-folder");

        IOException refused = assertThrows(IOException.class,
            () -> HostProcesses.system().start(HostCommand.of(NEVER_RUN).in(missing)));

        assertTrue(refused.getMessage().contains(missing.toAbsolutePath().normalize().toString()),
            "the refusal must name the folder by its full path: " + refused.getMessage());
        assertTrue(refused.getMessage().contains(THE_CHECKS_WORDS),
            "the refusal must say the folder does not exist or is not a folder: " + refused.getMessage());
    }

    @Test
    @DisplayName("a working folder that is a regular file is refused before a program starts, and the refusal names its full path and says it is not a folder")
    void aFileAsTheFolderIsRefusedNamingItsFullPath() throws IOException {
        Path file = Files.writeString(scratch.resolve("plain-file"), "not a folder");

        IOException refused = assertThrows(IOException.class,
            () -> HostProcesses.system().start(HostCommand.of(NEVER_RUN).in(file)));

        assertTrue(refused.getMessage().contains(file.toAbsolutePath().normalize().toString()),
            "the refusal must name the file by its full path: " + refused.getMessage());
        assertTrue(refused.getMessage().contains(THE_CHECKS_WORDS),
            "the refusal must say the folder does not exist or is not a folder: " + refused.getMessage());
    }

    @Test
    @DisplayName("a command with no working folder is not refused for the folder: any refusal is about the program")
    void noWorkingFolderIsNotRefusedForTheFolder() {
        IOException refused = assertThrows(IOException.class,
            () -> HostProcesses.system().start(HostCommand.of(NEVER_RUN)));

        assertFalse(refused.getMessage().contains(THE_CHECKS_WORDS),
            "no working folder was named, so the refusal must not be about one: " + refused.getMessage());
    }

    @Test
    @DisplayName("a command in an existing folder is not refused for the folder: any refusal is about the program")
    void anExistingFolderIsNotRefusedForTheFolder() {
        IOException refused = assertThrows(IOException.class,
            () -> HostProcesses.system().start(HostCommand.of(NEVER_RUN).in(scratch)));

        assertFalse(refused.getMessage().contains(THE_CHECKS_WORDS),
            "the folder exists, so the refusal must not be about it: " + refused.getMessage());
    }
}
