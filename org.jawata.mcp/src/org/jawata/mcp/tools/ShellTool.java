package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.access.TestCommands;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.MachineMemory;
import org.jawata.mcp.execution.SeatTree;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * jawata's shell (28h z31, ruled 2026-11-27: a worker does not run a shell itself; it hands over the command and jawata runs it). So jawata
 * sees who runs what: the leads have no shell, a hired worker's command passes the hired workers' rules (a command that runs more than a single
 * test is the test staff's, z27), and main with mode Single has the shell with none of those rules (28h-bugfixes 2a step 0b); with
 * mode Team it has no shell.
 *
 * <p>The path check (28h-bugfixes 1a, M1p) refuses a command that names a place outside the allowed ones, and the shell takes out the
 * environment variables the access policy's forbid list names, after the login profile has set them; every other variable stays. A
 * program the command starts can still reach what the person can: a script written in the workspace is not read.</p>
 */
public final class ShellTool implements Tool {

    private static final int DEFAULT_SECONDS = 120;
    private static final int MOST_SECONDS = 600;
    /** A job started with background=true lives this long unless it is given another limit, and never longer than the most. */
    static final int DEFAULT_BACKGROUND_SECONDS = 7_200;
    private static final int MOST_BACKGROUND_SECONDS = 14_400;
    private static final int LARGEST_ANSWER = 30_000;
    /** As for a hire (z29): under this much free memory no run of many tests is started. */
    private static final long LEAST_FREE_MB = 1024;
    /** The system property naming the folder of the hires' logs (28h z31); unset, the temporary folder's jawata-hire-shell is used. */
    static final String HIRE_LOG_PROPERTY = "jawata.hire.shell.log";
    /** The number a command's start and end carry in its hire's log, so that the two lines of one command can be told apart. */
    private static final java.util.concurrent.atomic.AtomicLong LOG_JOBS = new java.util.concurrent.atomic.AtomicLong();

    /** The engine's own log, where a hire's log line that could not be written is told. */
    private static final java.util.logging.Logger ENGINE_LOG = java.util.logging.Logger.getLogger(ShellTool.class.getName());

    private final Supplier<OptionalLong> freeMemoryMb;
    /** Variables added to the command's environment on top of the engine's own; empty but in a test that sets the engine's environment. */
    private final Map<String, String> environment;

    public ShellTool() {
        this(MachineMemory::availableMb);
    }

    ShellTool(Supplier<OptionalLong> freeMemoryMb) {
        this(freeMemoryMb, Map.of());
    }

    ShellTool(Supplier<OptionalLong> freeMemoryMb, Map<String, String> environment) {
        this.freeMemoryMb = freeMemoryMb;
        this.environment = Map.copyOf(environment);
    }

    @Override
    public String getName() {
        return "shell";
    }

    @Override
    public String getDescription() {
        return """
            Runs a command line in a folder (bash; cmd on Windows) and answers {exitCode, output, truncated, seconds}.
            A command that runs more than a single test is the test staff's; run one test, or ask the test-manager.
            background=true starts it and answers at once with {jobId, state: running, outputFile}; shell_wait(jobId, waitSeconds)
            then waits for its end, shows the end of its output, and with action=stop ends it. timeoutSeconds is then the job's
            lifetime: default 7200, at most 14400.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("command", Map.of("type", "string", "description", "The command line."));
        properties.put("folder", Map.of("type", "string", "description", "Absolute folder it runs in."));
        properties.put("timeoutSeconds", Map.of("type", "integer", "description", "Time limit, default 120, at most 600; with background, the job's lifetime, default 7200, at most 14400."));
        properties.put("background", Map.of("type", "boolean", "description", "Start the command and answer at once with a jobId; ask for its end with shell_wait."));
        return Map.of("type", "object", "properties", properties, "required", List.of("command", "folder"));
    }

    @Override
    public boolean changesCode() {
        return true;
    }

    @Override
    public ToolResponse execute(JsonNode arguments) {
        String command = arguments.path("command").asText("");
        if (command.isBlank()) {
            return ToolResponse.invalidParameter("command", "a command line is needed");
        }
        String folder = arguments.path("folder").asText("");
        if (folder.isBlank() || !Path.of(folder).isAbsolute() || !Files.isDirectory(Path.of(folder))) {
            return ToolResponse.invalidParameter("folder", "an existing folder, as an absolute path, is needed: '" + folder + "'");
        }
        Optional<String> seat = CallerIdentity.serving().flatMap(caller -> HireRegistry.shared().seatOfCaller(caller.id()));
        // 28h-bugfixes 2a step 0b: who is calling is asked once, here; only a hired worker's command passes the hired workers' rules
        return switch (callerOf(seat)) {
            case MAIN_AUTOCONTINUE_OFF, NO_ROLE -> run(command, Path.of(folder), arguments, environment);
            case HIRED -> underHiredRules(arguments, command, folder, seat);
            case MAIN_AUTOCONTINUE_ON -> ToolResponse.error("SHELL_NOT_ALLOWED",
                org.jawata.mcp.execution.PrincipalGrant.refuseShell(CallerIdentity.serving().orElseThrow().id()).orElse("the mode is Team"),
                "switch the mode to Single to work with the shell yourself");
            case LEAD -> ToolResponse.error("SHELL_NOT_ALLOWED", seat.orElseThrow() + " has no shell: it instructs and does not run",
                "hire a worker for what has to be run");
        };
    }

    /** Who a command comes from, as far as the shell cares. */
    private enum Caller {
        MAIN_AUTOCONTINUE_OFF, MAIN_AUTOCONTINUE_ON, LEAD, HIRED, NO_ROLE
    }

    /** Main is decided by its autocontinue switch; with no switch known it counts as the lead it is. */
    private static Caller callerOf(Optional<String> seat) {
        if (seat.isEmpty()) {
            return Caller.NO_ROLE;
        }
        Optional<org.jawata.mcp.execution.Mode> mainsMode = seat.filter(SeatTree.TOP::equals)
            .flatMap(main -> CallerIdentity.serving().flatMap(caller -> org.jawata.mcp.execution.PrincipalGrant.modeOf(caller.id())));
        if (mainsMode.isPresent()) {
            return callerOf(mainsMode.get());
        }
        return SeatTree.standard().isLead(seat.get()) ? Caller.LEAD : Caller.HIRED;
    }

    /** Main by its mode: Team is the caller with autocontinue on, Single the caller with it off. */
    private static Caller callerOf(org.jawata.mcp.execution.Mode mode) {
        return mode == org.jawata.mcp.execution.Mode.TEAM ? Caller.MAIN_AUTOCONTINUE_ON : Caller.MAIN_AUTOCONTINUE_OFF;
    }

    private static int secondsOf(JsonNode arguments) {
        return Math.max(1, Math.min(MOST_SECONDS, arguments.path("timeoutSeconds").asInt(DEFAULT_SECONDS)));
    }

    private ToolResponse underHiredRules(JsonNode arguments, String command, String folder, Optional<String> seat) {
        // a hired worker reads Java through jawata's tools, in this shell as in its own (the same rule the engine puts to its brain's shell)
        String plan = CallerIdentity.serving().orElseThrow().id();
        Optional<String> search = org.jawata.mcp.access.LookupDriver.refusal(arguments);
        if (search.isPresent()) {
            return logRefusal(plan, command, folder, ToolResponse.error("JAVA_BY_JAWATA", search.get(), "search_symbols, find_references, analyze, inspect"));
        }
        Optional<String> write = org.jawata.mcp.access.JavaWrites.refusal(command);
        if (write.isPresent()) {
            return logRefusal(plan, command, folder, ToolResponse.error("JAVA_BY_JAWATA", write.get(), "rename_symbol, extract, move, refactoring"));
        }
        Optional<String> record = org.jawata.mcp.access.GitCommands.refusal(command);
        if (record.isPresent()) {
            return logRefusal(plan, command, folder, ToolResponse.error("GIT_BY_JAWATA", record.get(),
                "report what you changed, or which file of yours is to be thrown away; the lead commits and discards with the git tool"));
        }
        if (TestCommands.runsMoreThanOneTest(command)) {
            // in a shell a full run is the tester's alone: the test writer runs the tests it wrote one at a time or through run_tests (z31)
            Optional<String> refused = seat.filter("test-writer"::equals)
                .map(writer -> writer + " does not start a full test run in a shell: the tester does")
                .or(() -> new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()).refusePackageRun(seat));
            if (refused.isPresent()) {
                return logRefusal(plan, command, folder, ToolResponse.error("PACKAGE_RUN_NOT_ALLOWED", refused.get(), "run the one test your change reaches, or ask the test-manager"));
            }
        }
        // 28h-bugfixes 1a M4: a hire's command carries its plan, so stop-all ends what it leaves running
        Map<String, String> marked = new LinkedHashMap<>(environment);
        marked.put(org.jawata.mcp.execution.HireProcesses.VARIABLE, plan);
        boolean background = arguments.path("background").asBoolean(false);
        long job = LOG_JOBS.incrementAndGet();
        logLine(plan, "job=" + job + " started command=" + command + " folder=" + folder + (background ? " background" : ""));
        ToolResponse answer = run(command, Path.of(folder), arguments, marked);
        if (!answer.isSuccess() && "TOO_LITTLE_MEMORY".equals(answer.getError().getCode())) {
            // the refusal and the figures it rests on, in the hire's log (the end line below names only the code)
            logLine(plan, "job=" + job + " refused reason=" + answer.getError().getCode() + ": " + answer.getError().getMessage()
                + " command=" + command + " folder=" + folder);
        }
        if (background && answer.isSuccess() && answer.getData() instanceof Map<?, ?> started) {
            watchTheEnd(plan, job, String.valueOf(started.get("jobId")));
        } else {
            logEnd(plan, job, answer);
        }
        return answer;
    }

    /** The folder of the hires' logs: the system property, else the temporary folder's jawata-hire-shell (28h z31). */
    static Path hireLogFolder() {
        String named = System.getProperty(HIRE_LOG_PROPERTY);
        return named != null && !named.isBlank() ? Path.of(named) : Path.of(System.getProperty("java.io.tmpdir"), "jawata-hire-shell");
    }

    /** Appends one line, with the time, to the log of the hire {@code plan}; a log that cannot be written does not stop the command. */
    static void logLine(String plan, String line) {
        logLineIn(hireLogFolder(), plan, line);
    }

    /** As {@link #logLine}, into the folder given: a background job's end is written where its start was, whatever the folder is when it ends. */
    static void logLineIn(Path folder, String plan, String line) {
        try {
            Files.createDirectories(folder);
            Files.writeString(folder.resolve(plan + ".log"), Instant.now() + " " + line + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            // the command still runs and is answered; the log that failed cannot carry its own failure, so the engine's log does (as HireRegistry#tellOne)
            ENGINE_LOG.log(java.util.logging.Level.WARNING, "the log line of " + plan + " could not be written to " + folder + ": " + e
                + " (the line was: " + line + ")", e);
        }
    }

    /** A command a hired worker's shell refuses is written to its hire's log with its reason, before it is answered (28h z31). */
    private static ToolResponse logRefusal(String plan, String command, String folder, ToolResponse refusal) {
        logLine(plan, "job=" + LOG_JOBS.incrementAndGet() + " refused reason=" + refusal.getError().getCode() + ": "
            + refusal.getError().getMessage() + " command=" + command + " folder=" + folder);
        return refusal;
    }

    /** The end of a command in the foreground is written under the number its start carried (28h z31). */
    private static void logEnd(String plan, long job, ToolResponse answer) {
        if (answer.isSuccess() && answer.getData() instanceof Map<?, ?> data) {
            logLine(plan, "job=" + job + " ended exit=" + data.get("exitCode") + " seconds=" + data.get("seconds"));
        } else {
            logLine(plan, "job=" + job + " ended exit=none error=" + answer.getError().getCode());
        }
    }

    /** The end of a background job is written when the job ends, under the number its start carried (28h z31). */
    private static void watchTheEnd(String plan, long job, String jobId) {
        AtomicBoolean written = new AtomicBoolean();
        Path logs = hireLogFolder();
        Runnable[] stopListening = new Runnable[1];
        stopListening[0] = ShellJobs.shared().whenAJobEnds((owner, ended) -> {
            if (ended.jobId().equals(jobId) && written.compareAndSet(false, true)) {
                logLineIn(logs, plan, "job=" + job + " ended exit=" + ended.exitCode() + " seconds=" + ended.seconds() + " state=" + ended.state());
                if (stopListening[0] != null) {
                    stopListening[0].run();
                }
            }
        });
        if (!ShellJobs.shared().isRunning(jobId, plan) && written.compareAndSet(false, true)) {
            // it ended before it was watched: its exit is not read here, since reading it would mark the end seen for its owner (H30)
            logLineIn(logs, plan, "job=" + job + " ended exit=unknown state=ended before it was watched");
            stopListening[0].run();
        }
    }

    /** The shell itself, the same for every caller: no run of many tests on a machine short of memory, and no forbidden variable. */
    private ToolResponse run(String command, Path folder, JsonNode arguments, Map<String, String> environment) {
        if (TestCommands.runsMoreThanOneTest(command)) {
            OptionalLong free = freeMemoryMb.get();
            if (free.isPresent() && free.getAsLong() < LEAST_FREE_MB) {
                return ToolResponse.error("TOO_LITTLE_MEMORY", "this machine has " + free.getAsLong() + " MB of memory available and a run of "
                    + "many tests is not started under " + LEAST_FREE_MB + " MB", "wait for what runs to end");
            }
        }
        // a login shell, so the build tools the person's shell finds are found (z21); the forbidden variables go after the profile ran (M1p)
        List<String> forbidden = new java.util.ArrayList<>(org.jawata.mcp.access.AccessCheck.environmentToRemove());
        // 28h-bugfixes H31: what the studio's AppImage launcher pointed into its mount does not reach the command
        Map<String, String> given = cleanedEnvironment(environment, forbidden);
        List<String> argv = argvOf(command, forbidden);
        if (arguments.path("background").asBoolean(false)) {
            return startJob(command, folder, arguments, argv, given);
        }
        int seconds = secondsOf(arguments);
        long started = System.nanoTime();
        try {
            HostProcessOutcome ran = HostProcesses.system().run(HostCommand.of(argv).in(folder).withEnvironment(given)
                .waitingAtMost(Duration.ofSeconds(seconds)));
            if (ran instanceof HostProcessOutcome.TimedOut) {
                return ToolResponse.error("TIMEOUT", "the command was ended after " + seconds + " s: " + end(ran.output(), 2_000),
                    "give timeoutSeconds, at most " + MOST_SECONDS);
            }
            if (!(ran instanceof HostProcessOutcome.Completed completed)) {
                return ToolResponse.error("CANNOT_LAUNCH", ran.describe(), null);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("exitCode", completed.exitCode());
            data.put("output", end(completed.output(), LARGEST_ANSWER));
            data.put("truncated", completed.output().length() > LARGEST_ANSWER);
            data.put("seconds", Duration.ofNanos(System.nanoTime() - started).toSeconds());
            data.put("errorCount", completed.exitCode() == 0 ? 0 : 1);
            return ToolResponse.success(data);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResponse.error("INTERRUPTED", "the command was interrupted", null);
        }
    }

    /**
     * The argv of a command the shell runs: a login shell, so the build tools the person's shell finds are found, with the forbidden
     * variables unset after the profile ran; call it after {@link #cleanedEnvironment}, which adds the launcher's own to the list.
     */
    static List<String> argvOf(String command, List<String> forbidden) {
        boolean windows = org.jawata.core.host.HostOS.current().isWindows();
        List<String> argv = windows ? List.of("cmd.exe", "/c", windowsUnset(forbidden) + command)
            : List.of("bash", "-lc", bashUnset(forbidden) + "\n" + command);
        return argv;
    }

    /**
     * The environment a shell command runs with: the given variables without the ones the studio's AppImage launcher pointed into its
     * mount, the launcher's rewritten ones in. The names removed are added to {@code forbidden}, which the argv then unsets.
     */
    static Map<String, String> cleanedEnvironment(Map<String, String> environment, List<String> forbidden) {
        Map<String, String> seen = new java.util.HashMap<>(System.getenv());
        seen.putAll(environment);
        AppImageVariables.Cleaned launcher = AppImageVariables.of(seen);
        forbidden.addAll(launcher.removed());
        Map<String, String> given = new LinkedHashMap<>(environment);
        launcher.removed().forEach(given::remove);
        given.putAll(launcher.rewritten());
        return given;
    }

    /** background=true: the command is started and the call answers at once with the job that shell_wait asks about. */
    private ToolResponse startJob(String command, Path folder, JsonNode arguments, List<String> argv, Map<String, String> environment) {
        int limit = Math.max(1, Math.min(MOST_BACKGROUND_SECONDS, arguments.path("timeoutSeconds").asInt(DEFAULT_BACKGROUND_SECONDS)));
        return startedJob(ShellJobs.shared(), command, folder, argv, environment, limit);
    }

    static ToolResponse startedJob(ShellJobs jobs, String command, Path folder, List<String> argv,
            Map<String, String> environment, int limit) {
        String owner = CallerIdentity.serving().map(CallerIdentity::id).orElse("");
        try {
            ShellJobs.Status job = jobs.start(HostCommand.of(argv).in(folder).withEnvironment(environment), command, owner,
                Duration.ofSeconds(limit));
            // K3: the Stop of the hire that started this job ends it through ShellJobs, so it reads stopped and not finished with the kill's exit 137
            HireRegistry.shared().onStop(() -> {
                try {
                    jobs.stop(job.jobId(), owner);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("jobId", job.jobId());
            data.put("state", job.state());
            data.put("outputFile", job.outputFile().toString());
            data.put("limitSeconds", limit);
            data.put("next", "shell_wait(jobId, waitSeconds) asks for its end and shows the end of its output; call it again while it runs");
            return ToolResponse.success(data);
        } catch (IOException e) {
            return ToolResponse.error("CANNOT_LAUNCH", "the command could not be started: " + e.getMessage(), null);
        }
    }

    /** Bash that takes out every variable, exported or not, whose name a forbid-list entry matches; {@code *} is the shell's own glob. */
    static String bashUnset(List<String> forbidden) {
        List<String> safe = forbidden.stream().filter(name -> name.matches("\\*?[A-Za-z0-9_]+\\*?")).toList();
        if (safe.isEmpty()) {
            return "";
        }
        return "for __jawata_v in $(compgen -v); do case \"$__jawata_v\" in " + String.join("|", safe)
            + ") unset \"$__jawata_v\" 2>/dev/null;; esac; done; unset __jawata_v";
    }

    /** cmd has no login profile: each variable of the engine's environment a forbid-list entry matches is emptied before the command. */
    private static String windowsUnset(List<String> forbidden) {
        StringBuilder sets = new StringBuilder();
        for (String name : System.getenv().keySet()) {
            boolean matches = forbidden.stream().anyMatch(entry -> name.toUpperCase(java.util.Locale.ROOT)
                .matches(entry.toUpperCase(java.util.Locale.ROOT).replace("*", "[A-Z0-9_]*")));
            if (matches && name.matches("[A-Za-z0-9_]+")) {
                sets.append("set \"").append(name).append("=\" & ");
            }
        }
        return sets.toString();
    }

    /** The end of an output, where a build or a test run says how it went. */
    private static String end(String output, int most) {
        return output.length() > most ? output.substring(output.length() - most) : output;
    }
}
