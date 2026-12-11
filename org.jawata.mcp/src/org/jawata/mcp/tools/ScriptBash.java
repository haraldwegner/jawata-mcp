package org.jawata.mcp.tools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Which bash runs a repository's own script on Windows (28hb-229). There the bare name {@code bash} reaches the launcher of the Windows
 * Subsystem for Linux, which on a machine without a Linux distribution answers "Windows Subsystem for Linux has no installed
 * distributions" instead of running the script (jawata-mcp CI #198, every git bump test on windows-latest). The bash of Git for
 * Windows runs it; it lies in the same install as the git the engine already calls, so it is looked for upward from git's exec path.
 */
final class ScriptBash {

    /** git's exec path sits three folders below the install's top folder (mingw64/libexec/git-core); one more level is allowed. */
    private static final int LEVELS = 4;

    /** Where an install of Git for Windows holds its bash, from its top folder, in the order they are tried. */
    private static final List<String> PLACES = List.of("bin/bash.exe", "usr/bin/bash.exe");

    private ScriptBash() {
    }

    /**
     * The bash.exe of the Git for Windows install that holds {@code gitExecPath} (what {@code git --exec-path} prints): the first of
     * bin/bash.exe and usr/bin/bash.exe found in that folder or one of the {@value #LEVELS} folders above it; empty when there is none.
     */
    static Optional<Path> gitForWindowsBash(Path gitExecPath) {
        Path folder = gitExecPath.toAbsolutePath().normalize();
        for (int level = 0; level <= LEVELS && folder != null; level++) {
            for (String place : PLACES) {
                Path bash = folder.resolve(place);
                if (Files.isRegularFile(bash)) {
                    return Optional.of(bash);
                }
            }
            folder = folder.getParent();
        }
        return Optional.empty();
    }
}
