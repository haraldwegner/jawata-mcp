package org.jawata.mcp.execution;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 23 (D1) — the execution spine: forks ONE runner JVM per test
 * session on the USER PROJECT's classpath and collects structured results
 * from the runner's event file. Replaces the JDT-LTK launch path (which
 * historically NPE'd on Maven projects and could not stream) for
 * {@code run_tests}; Stage 7 mounts the JaCoCo agent on this same
 * lifecycle.
 *
 * <p>Safe-execution contract (spec §13):</p>
 * <ul>
 *   <li><b>Timeout + cancellation</b> — hard deadline; on expiry the whole
 *       process TREE is reaped ({@code descendants().destroyForcibly()}
 *       then the root).</li>
 *   <li><b>Bounded output</b> — stdout/stderr are read as they are printed and
 *       only the END is kept: the last {@value #TAIL_LINES} lines, each cut at
 *       {@value #MAX_LINE_CHARS} characters, however much the run prints.</li>
 *   <li><b>Environment allowlist</b> — the child env is CLEARED and only
 *       {@link #ENV_ALLOWLIST} entries are copied from the server process;
 *       no secret inheritance. No PATH: the JVM binary is invoked by
 *       absolute path.</li>
 *   <li><b>Memory bound</b> — {@code -Xmx512m} default unless the caller
 *       supplies an explicit {@code -Xmx}.</li>
 *   <li><b>Concurrency bound</b> — at most {@value #MAX_CONCURRENT_SESSIONS}
 *       live runner JVMs; excess callers fail fast with an honest error.</li>
 *   <li><b>Declared filesystem policy</b> — the child's {@code java.io.tmpdir}
 *       is the session directory (deleted afterwards); the working directory
 *       is the project root.</li>
 *   <li><b>Honest evidence</b> — a run whose {@code run-finish} event never
 *       arrived (crash, kill, timeout) reports
 *       {@code evidenceFinalized=false} with whatever partial events exist;
 *       counts are never fabricated.</li>
 * </ul>
 */
public final class ForkedTestRunner {

    private static final Logger log = LoggerFactory.getLogger(ForkedTestRunner.class);

    /** How many lines of a run's output the answer carries: the last ones. */
    private static final int TAIL_LINES = 100;
    /** The longest line kept whole; a longer one is cut and marked, so a run that prints no line breaks cannot fill the memory. */
    private static final int MAX_LINE_CHARS = 8192;
    private static final int MAX_CONCURRENT_SESSIONS = 4;
    private static final Semaphore SESSIONS = new Semaphore(MAX_CONCURRENT_SESSIONS);

    /**
     * The session slots test runs share, and the line of the runs that wait for one, in the order they came (28h-bugfixes 2b_0, ledger
     * 28hb-109; the architect's C2b finding 4: the line belongs to the slots, not to a static map keyed by them).
     */
    static final class SessionSlots {

        final Semaphore permits;
        final java.util.List<Waiting> line = new java.util.concurrent.CopyOnWriteArrayList<>();

        SessionSlots(Semaphore permits) {
            this.permits = permits;
        }
    }

    /** The slots every run of this engine waits on. */
    private static final SessionSlots SLOTS = new SessionSlots(SESSIONS);
    private static final List<String> ENV_ALLOWLIST = List.of("LANG", "LC_ALL", "TZ");

    private static final ObjectMapper JSON = new ObjectMapper();

    /** What to run and under which bounds. */
    public static final class Spec {
        /** The jars and class folders of the project under test, joined in this order into the runner JVM's -cp. */
        public List<Path> classpath = new ArrayList<>();
        /** Test classes to run, each written to the runner's argument file as select-class. */
        public List<String> selectClasses = new ArrayList<>();
        /** Test methods to run, each written to the runner's argument file as select-method. */
        public List<String> selectMethods = new ArrayList<>();   // com.example.Foo#bar
        /** Packages to run, each written to the runner's argument file as select-package. */
        public List<String> selectPackages = new ArrayList<>();
        /** Extra JVM arguments placed before the runner's own; a caller's -Xmx replaces the default 512m. */
        public List<String> vmArgs = new ArrayList<>();
        /** How long the runner JVM may run before it is reaped; a value below one is raised to one second. */
        public int timeoutSeconds = 120;
        /** The directory the runner JVM is started in; when null, the command sets no start directory. */
        public Path workingDirectory;
        /** Progress callback for streaming (Stage 2); may be null. */
        public java.util.function.Consumer<JsonNode> eventConsumer;
        /** Per-test coverage segments land here when set (Stage 9). */
        public Path attributionDir;
        /** The project the run is for, so the host's runtime for it runs the JVM; null runs it on the engine's own runtime. */
        public String projectName;
    }

    public static final class CaseResult {
        /** The class of the failed or aborted test, read from its test-finish event. */
        public String testClass;
        /** The method of the failed or aborted test, read from its test-finish event. */
        public String testMethod;
        /** The outcome as the runner reported it, FAILED or ABORTED. */
        public String status;
        /** The failure message the runner sent, or null when the event carried none. */
        public String message;
        /** The stack trace the runner sent, or null when the event carried none. */
        public String stackTrace;
        /** How long the test ran, as the runner measured it, in milliseconds. */
        public long durationMs;
    }

    public static final class Result {
        /** Tests in the run: the run-finish total, or the sum of the four counts when no run-finish event arrived. */
        public int total;
        /** Tests that passed: counted from test-finish events, then replaced by the run-finish count. */
        public int passed;
        /** Tests that failed: counted from test-finish events, then replaced by the run-finish count. */
        public int failed;
        /** Tests that were aborted: counted from test-finish events, then replaced by the run-finish count. */
        public int aborted;
        /** Tests that were skipped: counted from test-finish events, then replaced by the run-finish count. */
        public int skipped;
        /** Wall-clock time from the fork to the end of the run, in milliseconds. */
        public long timeMs;
        /** True when the process outlived its timeout and was reaped. */
        public boolean timedOut;
        /** True when the caller cancelled the session mid-run (Stage 2). */
        public boolean cancelled;
        /** True iff the runner's run-finish event arrived AND the JVM exited 0. */
        public boolean evidenceFinalized;
        /** The JVM's exit value, or Integer.MIN_VALUE while the process is still alive. */
        public int exitCode = Integer.MIN_VALUE;
        /** The failed and aborted tests, one entry each, in the order their events arrived. */
        public List<CaseResult> failures = new ArrayList<>();
        /** The end of the runner JVM's standard output, as the stream's tail kept it. */
        public String stdoutTail = "";
        /** The end of the runner JVM's standard error, kept apart from stdout so a crash's own words stay visible. */
        public String stderrTail = "";
        /** Why the run was never started (28h-bugfixes H28): its wait for the machine passed its limit, or it was cancelled while it waited; null for a run that started. */
        public String notStarted;
        /** Package-private: run-finish event observed in the event stream. */
        boolean runFinishSeen;
    }

    /** Thrown when a run waited for the machine past its limit and was not started (28h-bugfixes H28; a run past the limit was refused at once before). */
    public static final class SessionLimitException extends Exception {
        SessionLimitException(String msg) { super(msg); }
    }

    /** Handle on a live forked run (Sprint 23 Stage 2 — the async seam). */
    public static final class RunningSession {
        private final java.util.concurrent.Future<Result> future;
        private final java.util.concurrent.atomic.AtomicReference<Process> processRef;
        private volatile boolean cancelRequested;
        /** The run's wait for the machine, set right after the fork was asked for; null for a session made without one. */
        volatile Waiting waiting;

        /** What the run is waiting for when the machine has not admitted it yet (28h-bugfixes H28); null once it runs or has ended. */
        public String waitingFor() {
            Waiting wait = waiting;
            return wait == null || future.isDone() ? null : wait.waitingFor();
        }

        RunningSession(java.util.concurrent.Future<Result> future,
                       java.util.concurrent.atomic.AtomicReference<Process> processRef) {
            this.future = future;
            this.processRef = processRef;
        }

        /** True once the underlying future has completed, however it completed. */
        public boolean isDone() { return future.isDone(); }

        /** True once cancel() has been called on this session. */
        public boolean isCancelRequested() { return cancelRequested; }

        /** Reap the live process tree; the run completes with honest partial evidence. */
        public void cancel() {
            cancelRequested = true;
            Process p = processRef.get();
            if (p != null) reap(p);
        }

        /** Block until the run completes and return its (possibly partial) result. */
        public Result await() throws InterruptedException {
            try {
                return future.get();
            } catch (java.util.concurrent.ExecutionException e) {
                Result crashed = new Result();
                crashed.stderrTail = "runner infrastructure failed: " + e.getCause();
                return crashed;
            }
        }

        /** The result if finished, else null. */
        public Result resultNow() {
            if (!future.isDone()) return null;
            try {
                return await();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    private static final java.util.concurrent.ExecutorService RUNNER_POOL =
        java.util.concurrent.Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "jawata-testrun-session");
            t.setDaemon(true);
            return t;
        });

    /** The least memory, in MB, the machine must have available for a test run to start (28h Stage 27, z29): each run is a JVM of its own. */
    private static final long MIN_FREE_MEMORY_MB = 512;

    /**
     * Why a test run may not start on a machine with this much memory available, or empty when it may (28h Stage 27, z29): a run is a process of
     * its own, and a machine out of memory swaps and dies, so one is refused below the floor with the figure named. A machine that cannot say how
     * much it has is admitted, not guessed at.
     */
    static java.util.Optional<String> refuseForMemory(java.util.OptionalLong availableMb, long floorMb) {
        if (availableMb.isPresent() && availableMb.getAsLong() < floorMb) {
            return java.util.Optional.of("this machine has " + availableMb.getAsLong() + " MB of memory available and a test run is admitted on at least "
                + floorMb + " MB; retry after a running session finishes or memory is freed.");
        }
        return java.util.Optional.empty();
    }

    /** How often a waiting run looks at the machine again, in milliseconds. */
    private static final long LOOK_AGAIN_MILLIS = 250;

    /** The reading of the machine's available memory a run is admitted on; replaced only by a test. */
    static volatile java.util.function.Supplier<java.util.OptionalLong> memoryReading = MachineMemory::availableMb;

    /**
     * One run's wait for the machine (28h-bugfixes H28, his sign-off of 2026-12-07: "a test run past the limit waits its turn instead of
     * being refused"). A run is admitted when the machine has the memory a runner JVM needs and a session slot is free. Until then it waits
     * and looks again; it gives up, with the reason said, when the wait passes its limit or the run is cancelled.
     */
    static final class Waiting {

        private final java.util.function.Supplier<java.util.OptionalLong> availableMb;
        private final long floorMb;
        private final SessionSlots slots;
        private final long limitMillis;
        private final long lookAgainMillis;
        /** What the run is waiting for at this moment; null before its first look, once it is admitted and once it gave up. */
        private volatile String waitingFor;

        Waiting(java.util.function.Supplier<java.util.OptionalLong> availableMb, long floorMb, SessionSlots slots, long limitMillis, long lookAgainMillis) {
            this.availableMb = availableMb;
            this.floorMb = floorMb;
            this.slots = slots;
            this.limitMillis = limitMillis;
            this.lookAgainMillis = lookAgainMillis;
        }

        /**
         * Empty once the run is admitted, a slot then being held for it; otherwise why it was not started, and no slot is held. The run stands
         * in its slots' line in the order it came: only the first may take a freed slot, so the place it is told is the place it is admitted in,
         * and it moves up as the runs before it are admitted or give up (28hb-109).
         */
        java.util.Optional<String> forTheMachine(java.util.function.BooleanSupplier cancelled) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limitMillis);
            java.util.List<Waiting> line = slots.line;
            line.add(this);
            try {
                while (true) {
                    if (cancelled.getAsBoolean()) {
                        return java.util.Optional.of("the run was cancelled while it waited for the machine, so it was not started");
                    }
                    java.util.Optional<String> memory = refuseForMemory(availableMb.get(), floorMb);
                    boolean first = line.indexOf(this) == 0;
                    if (memory.isEmpty() && first && slots.permits.tryAcquire(lookAgainMillis, TimeUnit.MILLISECONDS)) {
                        return java.util.Optional.empty();
                    }
                    waitingFor = memory.orElse(first ? "every one of the test sessions that may run at once is running"
                        : "the runs before it in the line") + "; place " + (line.indexOf(this) + 1) + " of " + line.size() + " waiting";
                    if (System.nanoTime() >= deadline) {
                        return java.util.Optional.of("the run waited " + (limitMillis / 1000) + " seconds for the machine and was not started: " + waitingFor);
                    }
                    if (memory.isPresent() || !first) {
                        Thread.sleep(lookAgainMillis);
                    }
                }
            } finally {
                line.remove(this);
                waitingFor = null;
            }
        }

        String waitingFor() {
            return waitingFor;
        }
    }

    /**
     * Runs the tests and waits for the result. A run the machine did not admit within its wait was not started, and that is said by the
     * exception, never by a result of zero tests.
     */
    public Result run(Spec spec) throws IOException, InterruptedException, SessionLimitException {
        Result result = start(spec).await();
        if (result.notStarted != null) {
            throw new SessionLimitException(result.notStarted);
        }
        return result;
    }

    /**
     * Forks the run asynchronously and returns at once. The run first waits its turn for the machine (28h-bugfixes H28), at most as long as it
     * may itself run ({@link Spec#timeoutSeconds}); a run that is not admitted in that time, or is cancelled while it waits, ends with
     * {@link Result#notStarted} saying why.
     */
    public RunningSession start(Spec spec) {
        Waiting waiting = new Waiting(memoryReading, MIN_FREE_MEMORY_MB, SLOTS, TimeUnit.SECONDS.toMillis(spec.timeoutSeconds), LOOK_AGAIN_MILLIS);
        var processRef = new java.util.concurrent.atomic.AtomicReference<Process>();
        var holder = new java.util.concurrent.atomic.AtomicReference<RunningSession>();
        java.util.concurrent.Future<Result> future = RUNNER_POOL.submit(() -> {
            java.util.Optional<String> notStarted = waiting.forTheMachine(() -> holder.get() != null && holder.get().cancelRequested);
            if (notStarted.isPresent()) {
                Result none = new Result();
                none.notStarted = notStarted.get();
                none.cancelled = holder.get() != null && holder.get().cancelRequested;
                return none;
            }
            try {
                Result r = launch(spec, processRef);
                if (holder.get() != null && holder.get().cancelRequested) {
                    r.cancelled = true;
                    r.evidenceFinalized = false;
                }
                return r;
            } finally {
                SESSIONS.release();
            }
        });
        RunningSession session = new RunningSession(future, processRef);
        session.waiting = waiting;
        holder.set(session);
        return session;
    }

    private Result launch(Spec spec, java.util.concurrent.atomic.AtomicReference<Process> processRef)
            throws IOException, InterruptedException {
        Path session = Files.createTempDirectory("jawata-testrun-");
        Path eventFile = session.resolve("events.jsonl");
        Path argFile = session.resolve("run.args");
        Path childTmp = Files.createDirectories(session.resolve("tmp"));

        StringBuilder args = new StringBuilder();
        args.append("event-file=").append(eventFile).append('\n');
        if (spec.attributionDir != null) {
            args.append("attribution-dir=").append(spec.attributionDir).append('\n');
        }
        spec.selectClasses.forEach(c -> args.append("select-class=").append(c).append('\n'));
        spec.selectMethods.forEach(m -> args.append("select-method=").append(m).append('\n'));
        spec.selectPackages.forEach(p -> args.append("select-package=").append(p).append('\n'));
        Files.writeString(argFile, args.toString(), StandardCharsets.UTF_8);

        List<String> cmd = command(spec, argFile, childTmp);

        java.util.Map<String, String> allowed = new java.util.LinkedHashMap<>();
        for (String key : ENV_ALLOWLIST) {
            String v = System.getenv(key);
            if (v != null) allowed.put(key, v);
        }
        // The SPAWN crosses the boundary; the streams stay here, because this
        // child is drained progressively for its whole life (per-test events),
        // not run-and-captured. The allowlisted environment is now the port's
        // vocabulary rather than a ProcessBuilder detail.
        // SEPARATE stderr, deliberately: the runner's stdout carries structured
        // events while stderr carries the JVM's own words (an OutOfMemoryError,
        // a crash). Merging them — the port's default, and what this site got
        // when it first crossed the boundary — moves the OOM evidence out of
        // the stream that reports it, and the run reads as an unexplained
        // abnormal exit. Caught by RunnerSpineTest's -Xmx bound assertion.
        HostCommand command = HostCommand.of(cmd)
            .withOnlyEnvironment(allowed)
            .withSeparateStderr();
        if (spec.workingDirectory != null) {
            command = command.in(spec.workingDirectory);
        }

        Result result = new Result();
        long startNanos = System.nanoTime();
        Process process = HostProcesses.system().start(command);
        processRef.set(process);
        StreamTail stdout = StreamTail.consume(process.getInputStream());
        StreamTail stderr = StreamTail.consume(process.getErrorStream());
        EventTailer tailer = spec.eventConsumer == null ? null
            : EventTailer.start(eventFile, spec.eventConsumer);
        try {
            boolean finished = process.waitFor(Math.max(1, spec.timeoutSeconds), TimeUnit.SECONDS);
            if (!finished) {
                result.timedOut = true;
                reap(process);
            }
            result.exitCode = process.isAlive() ? Integer.MIN_VALUE : process.exitValue();
        } finally {
            if (process.isAlive()) reap(process);
            if (tailer != null) tailer.stop();
            result.timeMs = (System.nanoTime() - startNanos) / 1_000_000L;
            result.stdoutTail = stdout.tail();
            result.stderrTail = stderr.tail();
            parseEvents(eventFile, result);
            result.evidenceFinalized = result.runFinishSeen && result.exitCode == 0 && !result.timedOut;
            deleteRecursively(session);
        }
        return result;
    }

    /**
     * The command line of the runner JVM: the java of the project's runtime (the host's for that project, else the engine's own), the
     * bounds, the project's classpath and the runner's argument file.
     *
     * @param spec    what to run; {@link Spec#projectName} names the project whose runtime runs it
     * @param argFile the runner's argument file
     * @param childTmp the {@code java.io.tmpdir} of the child
     * @return the command, program first
     */
    public static List<String> command(Spec spec, Path argFile, Path childTmp) {
        List<String> cmd = new ArrayList<>();
        cmd.add(org.jawata.mcp.runtime.ChildJvm.binary(spec.projectName, "java").toString());
        cmd.add("-ea");
        boolean callerXmx = spec.vmArgs.stream().anyMatch(a -> a.startsWith("-Xmx"));
        if (!callerXmx) cmd.add("-Xmx512m");
        cmd.addAll(spec.vmArgs);
        cmd.add("-Djava.io.tmpdir=" + childTmp);
        cmd.add("-cp");
        cmd.add(String.join(java.io.File.pathSeparator,
            spec.classpath.stream().map(Path::toString).toList()));
        cmd.add("org.jawata.testrunner.Main");
        cmd.add(argFile.toString());
        return cmd;
    }

    /** Kill the whole tree, children first, then the root — never orphan a JVM. */
    private static void reap(Process process) {
        try {
            process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(10, TimeUnit.SECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            log.warn("reaping forked test runner failed: {}", t.getMessage(), t);
        }
    }

    private static void parseEvents(Path eventFile, Result result) {
        if (!Files.isRegularFile(eventFile)) return;
        try (Stream<String> lines = Files.lines(eventFile, StandardCharsets.UTF_8)) {
            lines.forEach(line -> {
                if (line.isBlank()) return;
                JsonNode n;
                try {
                    n = JSON.readTree(line);
                } catch (IOException e) {
                    return; // torn last line after a kill — expected, partial evidence
                }
                switch (n.path("e").asText()) {
                    case "test-finish" -> {
                        String status = n.path("status").asText();
                        switch (status) {
                            case "PASSED" -> result.passed++;
                            case "FAILED" -> result.failed++;
                            case "ABORTED" -> result.aborted++;
                            case "SKIPPED" -> result.skipped++;
                            default -> { }
                        }
                        if ("FAILED".equals(status) || "ABORTED".equals(status)) {
                            CaseResult c = new CaseResult();
                            c.testClass = n.path("class").asText();
                            c.testMethod = n.path("test").asText();
                            c.status = status;
                            c.message = n.hasNonNull("message") ? n.get("message").asText() : null;
                            c.stackTrace = n.hasNonNull("trace") ? n.get("trace").asText() : null;
                            c.durationMs = n.path("durationMs").asLong();
                            result.failures.add(c);
                        }
                    }
                    case "run-finish" -> {
                        result.runFinishSeen = true;
                        result.total = n.path("total").asInt();
                        result.passed = n.path("passed").asInt();
                        result.failed = n.path("failed").asInt();
                        result.aborted = n.path("aborted").asInt();
                        result.skipped = n.path("skipped").asInt();
                    }
                    default -> { }
                }
            });
        } catch (IOException e) {
            log.warn("could not read runner event file {}: {}", eventFile, e.getMessage());
        }
        if (!result.runFinishSeen) {
            result.total = result.passed + result.failed + result.aborted + result.skipped;
        }
    }

    private static void deleteRecursively(Path dir) {
        // The silent-swallow copy is gone: this is the bounded-retry
        // implementation that was hardened for Windows, and it now reports what
        // it could not remove instead of discarding the failure.
        long residue = org.jawata.core.host.HostFs.deleteRecursively(dir);
        if (residue > 0) {
            log.warn("runner scratch {} still holds {} entr{} after bounded retries",
                dir, residue, residue == 1 ? "y" : "ies");
        }
    }

    /**
     * Bounded async reader that keeps the END of the stream (S19-30b): it reads the run's output as it is printed and holds the last
     * {@value #TAIL_LINES} lines that are not DEBUG or TRACE, the last {@value #TAIL_LINES} lines of any kind, and a count of the
     * DEBUG and TRACE lines it saw. Memory is bounded by the line count and by {@value #MAX_LINE_CHARS} characters per line, not by how
     * much the run prints, so the line that explains a failure is still there after any amount of output before it.
     */
    private static final class StreamTail {
        private final java.util.ArrayDeque<String> lastLines = new java.util.ArrayDeque<>();
        private final java.util.ArrayDeque<String> lastKept = new java.util.ArrayDeque<>();
        private long noiseLines;
        private final Thread thread;

        private StreamTail(InputStream in) {
            this.thread = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    StringBuilder line = new StringBuilder();
                    boolean clipped = false;
                    while (true) {
                        int c = r.read();
                        if (c >= 0 && c != '\n') {
                            if (line.length() < MAX_LINE_CHARS) {
                                line.append((char) c);
                            } else {
                                clipped = true;
                            }
                            continue;
                        }
                        if (c < 0 && line.length() == 0) {
                            break;
                        }
                        // A line is complete, or the stream ended inside one: file it without a Windows line ending.
                        int end = line.length() > 0 && line.charAt(line.length() - 1) == '\r' ? line.length() - 1 : line.length();
                        String text = line.substring(0, end) + (clipped ? "…" : "");
                        line.setLength(0);
                        clipped = false;
                        synchronized (this) {
                            lastLines.addLast(text);
                            if (lastLines.size() > TAIL_LINES) {
                                lastLines.removeFirst();
                            }
                            if (LogNoise.isNoise(text)) {
                                noiseLines++;
                            } else {
                                lastKept.addLast(text);
                                if (lastKept.size() > TAIL_LINES) {
                                    lastKept.removeFirst();
                                }
                            }
                        }
                        if (c < 0) {
                            break;
                        }
                    }
                } catch (IOException ignored) { }
            }, "jawata-testrun-gobbler");
            thread.setDaemon(true);
        }

        static StreamTail consume(InputStream in) {
            StreamTail t = new StreamTail(in);
            t.thread.start();
            return t;
        }

        String tail() {
            // The wait for the reader is NOT inside the lock: the reader takes this lock to file each line, so waiting while holding it
            // locked out every line still being read, and on a slow machine the tail came back empty (CI, November 2026).
            try {
                thread.join(2000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            synchronized (this) {
                // S19-20, S19-30, S19-30b: DEBUG and TRACE lines are set aside as they arrive, so the last 100 lines that are
                // left are the end of the run however many lines came before it. A run with nothing else to show, or with no
                // DEBUG or TRACE line, shows its last 100 lines as they came.
                boolean somethingElse = lastKept.stream().anyMatch(l -> !l.isBlank());
                boolean setAside = noiseLines > 0 && somethingElse;
                StringBuilder out = new StringBuilder();
                for (String l : setAside ? lastKept : lastLines) {
                    out.append(l).append('\n');
                }
                if (setAside) {
                    out.append('[').append(noiseLines).append(" DEBUG/TRACE lines left out]\n");
                }
                return out.toString();
            }
        }
    }

    /** Follows the event file while the run is live (Stage 2 streaming seam). */
    private static final class EventTailer {
        private final Thread thread;
        private volatile boolean stopped;

        private EventTailer(Path file, java.util.function.Consumer<JsonNode> consumer) {
            this.thread = new Thread(() -> {
                long offset = 0;
                while (!stopped) {
                    offset = drain(file, offset, consumer);
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException ie) {
                        break; // fall through to the FINAL drain — the tail
                               // events (class-finish, run-finish) arrive
                               // exactly when the parent stops the tailer
                    }
                }
                drain(file, offset, consumer);
            }, "jawata-testrun-events");
            thread.setDaemon(true);
        }

        static EventTailer start(Path file, java.util.function.Consumer<JsonNode> consumer) {
            EventTailer t = new EventTailer(file, consumer);
            t.thread.start();
            return t;
        }

        void stop() {
            stopped = true;
            thread.interrupt();
            try {
                thread.join(1000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }

        private static long drain(Path file, long fromByte,
                                  java.util.function.Consumer<JsonNode> consumer) {
            if (!Files.isRegularFile(file)) return fromByte;
            try {
                byte[] all = Files.readAllBytes(file);
                if (all.length <= fromByte) return fromByte;
                String fresh = new String(all, (int) fromByte, (int) (all.length - fromByte),
                    StandardCharsets.UTF_8);
                int lastNewline = fresh.lastIndexOf('\n');
                if (lastNewline < 0) return fromByte;   // no complete new line yet
                for (String line : fresh.substring(0, lastNewline).split("\n")) {
                    if (line.isBlank()) continue;
                    try {
                        consumer.accept(JSON.readTree(line));
                    } catch (IOException ignored) { }
                }
                return fromByte + fresh.substring(0, lastNewline + 1)
                    .getBytes(StandardCharsets.UTF_8).length;
            } catch (IOException e) {
                return fromByte;
            }
        }
    }
}
