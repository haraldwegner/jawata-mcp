package org.jawata.mcp.execution;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;

/**
 * The command a hire's program is started with (28h-bugfixes 2e W7, row 28hb-260): the program's own command, and after it each switch
 * its adapter names for a hire ({@link AcpAdapter#hireSwitches}) that the program's own help lists.
 *
 * <p>The help is asked because a switch is a fact of one version of a program: started with one it does not know, a program ends with
 * "unknown option" and every hire on it fails. So the program is run once with its own command and {@code --help}, what it printed is
 * kept for the engine's run, and a switch that text does not list is left out. A program that prints no help in time is started as it
 * always was.</p>
 */
final class HireSwitches {

    /** How long a program is given to print its help. */
    private static final Duration HELP_WAIT = Duration.ofSeconds(10);

    /** What each program's command printed when asked for its help, kept for the engine's run; empty where it printed none in time. */
    private static final Map<List<String>, String> HELP = new ConcurrentHashMap<>();

    private HireSwitches() {
    }

    /**
     * The command for a hire on this program. A program whose adapter names no switch is not asked for its help and gets its own command.
     *
     * @param site        where the hire runs; the help is asked in the same folder
     * @param environment the environment the hire's program is started with; the help is asked with the same
     */
    static List<String> commandFor(HostProcesses host, AcpBrainSession.Program program, HireSite site, Map<String, String> environment) {
        List<String> wanted = program.adapter().hireSwitches();
        if (wanted.isEmpty()) {
            return program.command();
        }
        String help = HELP.computeIfAbsent(program.command(), command -> helpOf(host, command, site, environment));
        if (help == null) {
            return program.command();
        }
        List<String> command = new ArrayList<>(program.command());
        wanted.stream().filter(named -> lists(help, named)).forEach(command::add);
        return command;
    }

    /** Whether a help text lists a switch as a whole word: a help that names only {@code --no-x-file} does not list {@code --no-x}. */
    static boolean lists(String help, String named) {
        return Pattern.compile("(?<![\\w-])" + Pattern.quote(named) + "(?![\\w-])").matcher(help).find();
    }

    /** What the program prints when run with its own command and {@code --help}; empty when it prints none in time, null when interrupted. */
    private static String helpOf(HostProcesses host, List<String> command, HireSite site, Map<String, String> environment) {
        List<String> asked = new ArrayList<>(command);
        asked.add("--help");
        try {
            HostProcessOutcome outcome = host.run(new HostCommand(asked, site.workingDirectory(), environment, HELP_WAIT, true, site.cleanEnvironment()));
            return outcome.succeeded() ? outcome.output() : "";
        } catch (InterruptedException stopped) {
            // the hire is being stopped while its program is asked: nothing is kept, so the next hire asks again
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
