package org.jawata.mcp.execution;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The processes started for a hire (28h-bugfixes 1a, M4). The engine puts the hire's plan id into the environment of every process it starts
 * for that hire, its brain and its shell commands; a child inherits it, a detached one included, so stop-all finds and ends them all.
 *
 * <p>Read from {@code /proc} on Linux. On macOS and Windows nothing is found here yet; they are the Phase 3 rounds on those machines.</p>
 */
public final class HireProcesses {

    /** The environment variable that carries the plan id of the hire a process was started for. */
    public static final String VARIABLE = "JAWATA_HIRE_PLAN";

    private HireProcesses() {
    }

    /** Ends every process whose environment names one of these plans; answers the process ids it ended. Never this process itself. */
    public static List<Long> endMarked(Set<String> plans) {
        List<Long> ended = new ArrayList<>();
        if (plans.isEmpty()) {
            return ended;
        }
        Set<String> marks = plans.stream().map(plan -> VARIABLE + "=" + plan).collect(java.util.stream.Collectors.toSet());
        long self = ProcessHandle.current().pid();
        ProcessHandle.allProcesses().filter(process -> process.pid() != self).forEach(process -> {
            if (carries(process.pid(), marks)) {
                process.destroyForcibly();
                ended.add(process.pid());
            }
        });
        return ended;
    }

    private static boolean carries(long pid, Set<String> marks) {
        try {
            String environment = new String(Files.readAllBytes(Path.of("/proc", Long.toString(pid), "environ")), StandardCharsets.ISO_8859_1);
            for (String entry : environment.split("\0")) {
                if (marks.contains(entry)) {
                    return true;
                }
            }
            return false;
        } catch (IOException | SecurityException unreadable) {
            return false; // another user's process, or one that has just ended: not one this engine started
        }
    }
}
