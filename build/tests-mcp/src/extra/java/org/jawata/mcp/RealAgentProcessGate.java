package org.jawata.mcp;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Permission;
import java.util.List;

/**
 * Test-side guard that refuses to start a real agent program during a test run.
 *
 * <p>The rule: a program whose file name is one of cursor-agent, agent, claude, claude-agent-acp,
 * agy, copilot, codex or gemini is refused when its real path (symbolic links followed) is NOT under
 * the real path of java.io.tmpdir. Such a program is refused with an {@link AssertionError} whose
 * message names it by its absolute path, so a test cannot quietly run a real agent. Any other
 * program, a program under the temporary folder (the stand-in agents), and a name that resolves to
 * no existing file are allowed.
 *
 * <p>The guard lives on the test side only: no production code path changes, and the product's
 * HostProcesses behaves exactly as before. It works because ProcessBuilder.start calls
 * SecurityManager.checkExec before it starts a program, so every start through HostProcesses.system()
 * is checked here. The JDK also calls checkExec from permission probes such as Files.isExecutable,
 * which are not starts: the guard refuses only when a ProcessBuilder#start frame is on the stack.
 *
 * <p>Limit: the security manager is only available on the JDK before 24 and only when the JVM was
 * started with -Djava.security.manager=allow (build/test-path.sh gives that flag). On JDK 24 and
 * later, or without the flag, {@link #install()} prints one loud line and the run goes on unguarded.
 */
public final class RealAgentProcessGate extends SecurityManager {

    private static final List<String> REAL_AGENTS = List.of(
            "cursor-agent", "agent", "claude", "claude-agent-acp", "agy", "copilot", "codex", "gemini");

    private static final String MESSAGE_START =
            "tests use stand-in agents only: refused to start the real program ";

    private RealAgentProcessGate() {
    }

    /**
     * Decides whether starting the program is refused.
     *
     * <p>Pure function: it looks at the name, the resolved path and the temporary folder only, so the
     * unit test can call it without a security manager.
     *
     * @param programName the file name of the program, its last path element
     * @param resolvedPath the path the program resolves to; may be a symbolic link
     * @param tempDir the temporary folder under which stand-in agents are allowed
     * @return the refusal message, or null when the start is allowed
     */
    public static String refusalFor(String programName, Path resolvedPath, Path tempDir) {
        if (!REAL_AGENTS.contains(programName) || resolvedPath == null || !Files.isRegularFile(resolvedPath)) {
            return null;
        }
        try {
            Path real = resolvedPath.toRealPath();
            Path temp = tempDir.toRealPath();
            if (real.startsWith(temp)) {
                return null;
            }
            return MESSAGE_START + programName + " (" + resolvedPath.toAbsolutePath() + ")";
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Installs this guard as the security manager of the test JVM. When the JVM refuses, prints one
     * loud line to System.err and returns, so the run goes on without the guard.
     */
    public static void install() {
        if (System.getSecurityManager() instanceof RealAgentProcessGate) {
            return;
        }
        try {
            System.setSecurityManager(new RealAgentProcessGate());
        } catch (UnsupportedOperationException | SecurityException e) {
            System.err.println("AGENT GUARD NOT INSTALLED: " + e);
        }
    }

    /**
     * Refuses a real agent program only when a real start is on the stack (see {@link #isAStart}).
     * A permission probe such as Files.isExecutable reaches here too, and passes without refusal.
     */
    @Override
    public void checkExec(String cmd) {
        if (!isAStart(Thread.currentThread().getStackTrace())) {
            return;
        }
        Path resolved = resolveOnPath(cmd);
        Path fileName = Path.of(cmd).getFileName();
        String name = fileName == null ? cmd : fileName.toString();
        String message = refusalFor(name, resolved, Path.of(System.getProperty("java.io.tmpdir")));
        if (message != null) {
            throw new AssertionError(message);
        }
    }

    /**
     * Tells whether a real program start is on the stack: true when some frame is the method
     * start of java.lang.ProcessBuilder. A permission probe such as Files.isExecutable calls
     * checkExec without that frame, so it is not a start.
     *
     * <p>Pure function: it reads the frames it is given, so the unit test can call it with a
     * made-up stack.
     *
     * @param stack the frames of the current thread, innermost first
     * @return true when a ProcessBuilder#start frame is in the stack
     */
    public static boolean isAStart(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            if ("java.lang.ProcessBuilder".equals(frame.getClassName())
                    && "start".equals(frame.getMethodName())) {
                return true;
            }
        }
        return false;
    }

    /** No-op: the guard refuses only program starts, nothing else. */
    @Override
    public void checkPermission(Permission perm) {
    }

    /** No-op: the guard refuses only program starts, nothing else. */
    @Override
    public void checkPermission(Permission perm, Object context) {
    }

    /** A path with a slash is taken as it is; a bare name is looked up on this JVM's own PATH. */
    private static Path resolveOnPath(String cmd) {
        if (cmd.contains(File.separator)) {
            return Path.of(cmd);
        }
        String path = System.getenv("PATH");
        if (path == null) {
            return null;
        }
        for (String dir : path.split(File.pathSeparator)) {
            if (dir.isEmpty()) {
                continue;
            }
            Path candidate = Path.of(dir, cmd);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }
}
