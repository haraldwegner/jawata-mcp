package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.jawata.core.host.HostOS;

/**
 * A stand-in for gh that a test hands to {@link GitTool} (28hb-229). It is a bash script; Windows cannot start a .sh file ("Cannot run
 * program ...gh-stand-in.sh", jawata-mcp CI #198), so there the program handed over is a .cmd beside the script that runs it with the
 * bash of Git for Windows, the same bash a bump uses.
 */
final class GhStandIn {

    private GhStandIn() {
    }

    /** A path as the stand-in's bash body writes it: forward slashes, which Git for Windows' bash reads as well as Linux's does. */
    static String inScript(Path path) {
        return path.toString().replace('\\', '/');
    }

    /** Writes {@code name}.sh with the body under {@code folder} and answers the program to hand to GitTool as gh. */
    static Path write(Path folder, String name, String body) throws IOException, InterruptedException {
        Path script = folder.resolve(name + ".sh");
        Files.writeString(script, "#!/bin/bash\n" + body);
        assertTrue(script.toFile().setExecutable(true), "the stand-in gh could not be made executable");
        if (!HostOS.current().isWindows()) {
            return script;
        }
        Optional<Path> bash = ScriptBash.gitForWindowsBash(Path.of(GitTool.git(folder, "--exec-path")));
        assertTrue(bash.isPresent(), "no bash of Git for Windows was found to run the stand-in gh with");
        Path launcher = folder.resolve(name + ".cmd");
        // MSYS=noglob: started from cmd, Git for Windows' bash expands the arguments itself like file patterns, so an unquoted
        // repos/{owner}/{repo}/releases/latest arrived as repos/owner/repo/releases/latest (jawata-mcp CI #199); real gh is not a
        // bash program and receives them as written. CYGWIN carries the same switch for a Cygwin-built bash.
        Files.writeString(launcher, "@set MSYS=noglob\r\n@set CYGWIN=noglob\r\n@\"" + bash.get() + "\" \"" + inScript(script) + "\" %*\r\n");
        return launcher;
    }
}
