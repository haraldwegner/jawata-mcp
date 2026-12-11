package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28hb-229: on Windows a bump runs its script with the bash of Git for Windows, found upward from git's exec path, never with the bare
 * name {@code bash}, which reaches the WSL launcher. The folder trees here are built in a temp folder, so this runs on every OS.
 */
class ScriptBashTest {

    @TempDir
    Path work;

    /** A Git for Windows top folder holding git's exec path and the given empty files. */
    private Path gitForWindowsTree(String... files) throws Exception {
        Path top = work.resolve("Git");
        Files.createDirectories(top.resolve("mingw64/libexec/git-core"));
        for (String file : files) {
            Files.createDirectories(top.resolve(file).getParent());
            Files.writeString(top.resolve(file), "");
        }
        return top;
    }

    @Test
    @DisplayName("28hb-229: the bash in the top folder's bin is found from git's exec path three folders below it")
    void theBashOfTheInstallIsFoundFromGitsExecPath() throws Exception {
        Path top = gitForWindowsTree("bin/bash.exe", "usr/bin/bash.exe");

        assertEquals(Optional.of(top.resolve("bin/bash.exe")), ScriptBash.gitForWindowsBash(top.resolve("mingw64/libexec/git-core")));
    }

    @Test
    @DisplayName("28hb-229: a tree with only usr/bin/bash.exe answers that one")
    void usrBinIsTheSecondPlace() throws Exception {
        Path top = gitForWindowsTree("usr/bin/bash.exe");

        assertEquals(Optional.of(top.resolve("usr/bin/bash.exe")), ScriptBash.gitForWindowsBash(top.resolve("mingw64/libexec/git-core")));
    }

    @Test
    @DisplayName("28hb-229: a tree without a bash answers none, so the bump says so instead of reaching WSL")
    void noBashAnswersNone() throws Exception {
        Path top = gitForWindowsTree("cmd/git.exe");

        assertEquals(Optional.empty(), ScriptBash.gitForWindowsBash(top.resolve("mingw64/libexec/git-core")));
    }
}
