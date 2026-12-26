package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;

/**
 * A host for tests that refuses to start a real agent program.
 *
 * <p>Tests use stand-in agents only: a real cursor-agent, claude, agy, copilot, codex, agent or gemini
 * must never be started by a test. A start or run whose program is one of those names, and which does not
 * resolve under the temporary folder (a stand-in script written there is allowed), fails with an
 * {@link AssertionError} that names the program. Every other program is passed to the delegate unchanged.
 *
 * <p>A command whose working folder is set but is not an existing folder is also passed to the delegate
 * unchanged, whatever its program: the real host refuses a missing folder before any program is started,
 * so nothing runs, and a test of that refusal must reach it.
 */
public final class StandInOnlyHost implements HostProcesses {

    private static final Set<String> REAL_AGENT_NAMES =
            Set.of("cursor-agent", "agent", "claude", "agy", "copilot", "codex", "gemini");

    private final HostProcesses delegate;

    /**
     * Wraps {@code delegate}, the host that really starts the programs a test allows.
     *
     * <p>Tests use stand-in agents only, so this wrapper refuses any real agent program named in a command
     * while letting stand-in scripts under the temporary folder and every other program through.
     *
     * @param delegate the host that starts the allowed programs
     */
    public StandInOnlyHost(HostProcesses delegate) {
        this.delegate = delegate;
    }

    @Override
    public Process start(HostCommand command) throws IOException {
        refuseARealAgent(command);
        return delegate.start(command);
    }

    @Override
    public HostProcessOutcome run(HostCommand command) throws InterruptedException {
        refuseARealAgent(command);
        return delegate.run(command);
    }

    @Override
    public List<String> executableCandidates(String base) {
        return delegate.executableCandidates(base);
    }

    @Override
    public List<String> wrapperNames(String base) {
        return delegate.wrapperNames(base);
    }

    private static void refuseARealAgent(HostCommand command) {
        List<String> argv = command.argv();
        if (argv.isEmpty()) {
            return;
        }
        if (command.workingDirectory() != null && !Files.isDirectory(command.workingDirectory())) {
            return;
        }
        String program = argv.get(0);
        Path file = Path.of(program).getFileName();
        if (file == null || !REAL_AGENT_NAMES.contains(file.toString())) {
            return;
        }
        if (underTheTemporaryFolder(resolve(program))) {
            return;
        }
        throw new AssertionError("tests use stand-in agents only: refused to start the real program "
                + file + " (" + program + ")");
    }

    private static Path resolve(String program) {
        Path given = Path.of(program);
        if (given.getParent() == null) {
            for (String dir : System.getenv().getOrDefault("PATH", "").split(java.io.File.pathSeparator)) {
                if (dir.isEmpty()) {
                    continue;
                }
                Path candidate = Path.of(dir, program);
                if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                    return realOrAbsolute(candidate);
                }
            }
        }
        return realOrAbsolute(given);
    }

    private static boolean underTheTemporaryFolder(Path resolved) {
        return resolved.startsWith(realOrAbsolute(Path.of(System.getProperty("java.io.tmpdir"))));
    }

    private static Path realOrAbsolute(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        try {
            return absolute.toRealPath();
        } catch (IOException e) {
            return absolute;
        }
    }
}
