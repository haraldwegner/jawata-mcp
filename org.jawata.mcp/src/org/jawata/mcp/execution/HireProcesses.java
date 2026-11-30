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

    /** How often stop-all looks at a process that showed no whole environment, and how long it waits before the next look. */
    private static final int LOOKS = 25;
    private static final long BETWEEN_LOOKS_MILLIS = 20;

    private HireProcesses() {
    }

    /** What one look at a process's environment found. */
    private enum Look {
        MARKED, NOT_MARKED, NOTHING_SHOWN
    }

    /**
     * Ends every process whose environment names one of these plans; answers the process ids it ended. Never this process itself.
     *
     * <p>A process that is replacing its program, as one just started does, shows an empty environment for that moment, or only the start of
     * it when the replacement falls between two reads. So a process that showed no whole environment is looked at again; one that never
     * does, such as one already finished, costs those looks and no more.</p>
     */
    public static List<Long> endMarked(Set<String> plans) {
        List<Long> ended = new ArrayList<>();
        if (plans.isEmpty()) {
            return ended;
        }
        Set<String> marks = plans.stream().map(plan -> VARIABLE + "=" + plan).collect(java.util.stream.Collectors.toSet());
        long self = ProcessHandle.current().pid();
        List<ProcessHandle> open = ProcessHandle.allProcesses().filter(process -> process.pid() != self).toList();
        for (int look = 0; look < LOOKS && !open.isEmpty() && (look == 0 || waited()); look++) {
            List<ProcessHandle> shownNothing = new ArrayList<>();
            for (ProcessHandle process : open) {
                switch (look(process.pid(), marks)) {
                    case MARKED -> {
                        process.destroyForcibly();
                        ended.add(process.pid());
                    }
                    case NOTHING_SHOWN -> shownNothing.add(process);
                    case NOT_MARKED -> { }
                }
            }
            open = shownNothing;
        }
        return ended;
    }

    private static boolean waited() {
        try {
            Thread.sleep(BETWEEN_LOOKS_MILLIS);
            return true;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static Look look(long pid, Set<String> marks) {
        try {
            String environment = new String(Files.readAllBytes(Path.of("/proc", Long.toString(pid), "environ")), StandardCharsets.ISO_8859_1);
            for (String entry : environment.split("\0")) {
                if (marks.contains(entry)) {
                    return Look.MARKED;
                }
            }
            // a whole environment ends with a zero byte; an empty answer, or one cut short by the replacement, does not
            return environment.endsWith("\0") ? Look.NOT_MARKED : Look.NOTHING_SHOWN;
        } catch (IOException | SecurityException unreadable) {
            return Look.NOT_MARKED; // another user's process, or one that has just ended: not one this engine started
        }
    }
}
