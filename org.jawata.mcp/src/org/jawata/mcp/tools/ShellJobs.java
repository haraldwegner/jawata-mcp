package org.jawata.mcp.tools;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;

/**
 * Shell commands that run in the background (a change the person ordered, 2026-12-02: a command started with {@code background=true} answers at
 * once with a job, and {@code shell_wait} asks for its end the way {@code hire_wait} asks for a hire's). The process is started through
 * {@link HostProcesses#start}, so the engine's own end ends it with everything it started; its output goes to a file that the caller can read
 * and that {@code shell_wait} shows the end of. A job belongs to the caller that started it: nobody else can wait for it or stop it.
 */
public final class ShellJobs {

    private static final ShellJobs SHARED = new ShellJobs();

    /** The most output one job keeps in its file; past it the job goes on and the file stops growing. */
    static final long MOST_OUTPUT_BYTES = 100L * 1024 * 1024;
    /** Finished jobs that are kept, so that their end can still be asked for; older ones are forgotten with their files. */
    private static final int KEPT_FINISHED = 30;
    /** How much of the end of the output {@code shell_wait} shows. */
    private static final int TAIL_BYTES = 4_000;

    /** The one registry of this engine. */
    public static ShellJobs shared() {
        return SHARED;
    }

    /** What a caller is told of a job at one moment. */
    public record Status(String jobId, String state, Integer exitCode, long seconds, long idleSeconds, Path outputFile, boolean truncated,
            String tail, String command) {
    }

    /** A job the engine holds. */
    private static final class Job {
        final String id;
        final String owner;
        final String command;
        /** Whether the command runs more than a single test, judged once when the job is started (28i I5a). */
        final boolean suite;
        final Process process;
        final Path file;
        final long startedNanos = System.nanoTime();
        volatile long lastOutputNanos = startedNanos;
        volatile long endedNanos;
        volatile boolean stopped;
        volatile boolean truncated;
        volatile long written;
        volatile Thread drain;
        /** Whether its owner has been shown its end (shell_wait, or a turn the engine gave it), so it is not given that end again (H30). */
        volatile boolean endSeen;

        Job(String id, String owner, String command, Process process, Path file) {
            this.id = id;
            this.owner = owner;
            this.command = command;
            this.suite = org.jawata.mcp.access.TestCommands.runsMoreThanOneTest(command);
            this.process = process;
            this.file = file;
        }
    }

    private final Map<String, Job> jobs = new ConcurrentHashMap<>();

    /** Who is told when a job ends, with its owner and how it ended (28h-bugfixes H30). */
    private final java.util.List<java.util.function.BiConsumer<String, Status>> endListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * Tells {@code listener} the owner and the end of every job that ends from now on (28h-bugfixes H30, his requirement of 2026-12-05: a command
     * started in the background runs in the background and its end wakes the caller, so nobody waits in {@code shell_wait}). Running the answer
     * ends the subscription.
     */
    public Runnable whenAJobEnds(java.util.function.BiConsumer<String, Status> listener) {
        endListeners.add(listener);
        return () -> endListeners.remove(listener);
    }

    private void tellTheEnd(Job job) {
        Status ended = statusOf(job);
        for (java.util.function.BiConsumer<String, Status> listener : endListeners) {
            try {
                listener.accept(job.owner, ended);
            } catch (RuntimeException failed) {
                java.util.logging.Logger.getLogger(ShellJobs.class.getName()).log(java.util.logging.Level.WARNING,
                    "a listener of the end of job " + job.id + " failed", failed);
            }
        }
    }

    /**
     * Starts the command and answers at once.
     *
     * @param owner the caller that started it; only that caller may ask about it
     * @param limit how long the job may run; past it the job and what it started are ended
     */
    public Status start(HostCommand command, String commandText, String owner, Duration limit) throws IOException {
        Process process = HostProcesses.system().start(command);
        try {
            // a command that reads its input gets the end of it, as from a launch with no terminal
            process.getOutputStream().close();
        } catch (IOException ignored) {
            // nothing was written to it
        }
        Path file = Files.createTempFile("jawata-job-", ".log");
        file.toFile().deleteOnExit();
        Job job = new Job("job-" + UUID.randomUUID().toString().substring(0, 8), owner, commandText, process, file);
        Thread drain = new Thread(() -> drain(job), "jawata-shell-job-drain");
        drain.setDaemon(true);
        job.drain = drain;
        drain.start();
        jobs.put(job.id, job);
        process.onExit().thenRun(() -> {
            job.endedNanos = System.nanoTime();
            tellTheEnd(job);
        });
        CompletableFuture.delayedExecutor(Math.max(1, limit.toSeconds()), TimeUnit.SECONDS).execute(() -> {
            if (process.isAlive()) {
                job.stopped = true;
                HostProcesses.reap(process);
            }
        });
        forgetTheOldestFinished();
        return statusOf(job);
    }

    /** The job as it is now, or empty when the caller has no such job. */
    public Optional<Status> status(String jobId, String caller) {
        return ownJob(jobId, caller).map(this::shownToItsOwner);
    }

    /** Waits up to {@code seconds} for the job to end, and answers how it stands; empty when the caller has no such job. */
    public Optional<Status> await(String jobId, String caller, long seconds) throws InterruptedException {
        Optional<Job> job = ownJob(jobId, caller);
        if (job.isPresent() && job.get().process.isAlive() && seconds > 0) {
            job.get().process.waitFor(seconds, TimeUnit.SECONDS);
        }
        return job.map(this::shownToItsOwner);
    }

    /** The job as its owner is shown it; an end shown is marked seen, so the engine does not give it again. */
    private Status shownToItsOwner(Job job) {
        Status shown = statusOf(job);
        if (!"running".equals(shown.state())) {
            job.endSeen = true;
        }
        return shown;
    }

    /** The ids of the owner's jobs still running (28h-bugfixes H30), for a hire's card. */
    public List<String> runningFor(String owner) {
        List<String> running = new ArrayList<>();
        for (Job job : jobs.values()) {
            if (job.owner.equals(owner) && job.process.isAlive()) {
                running.add(job.id);
            }
        }
        return running;
    }

    /**
     * The end of one of the owner's jobs that the owner has not been shown yet, marked seen as it is answered (28h-bugfixes H30): at once when
     * one has ended, else the first to end within {@code millis} while one runs. Empty when none ended in that time, or the owner runs none.
     */
    public Optional<Status> nextUnseenEnd(String owner, long millis) throws InterruptedException {
        List<Job> running = new ArrayList<>();
        for (Job job : jobs.values()) {
            if (!job.owner.equals(owner) || job.endSeen) {
                continue;
            }
            if (!job.process.isAlive()) {
                return Optional.of(shownToItsOwner(job));
            }
            running.add(job);
        }
        if (running.isEmpty() || millis <= 0) {
            return Optional.empty();
        }
        try {
            CompletableFuture.anyOf(running.stream().map(job -> job.process.onExit()).toArray(CompletableFuture[]::new))
                .get(millis, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException notYet) {
            return Optional.empty();
        }
        for (Job job : running) {
            if (!job.process.isAlive()) {
                return Optional.of(shownToItsOwner(job));
            }
        }
        return Optional.empty();
    }

    /** Ends the job and what it started; empty when the caller has no such job. */
    public Optional<Status> stop(String jobId, String caller) throws InterruptedException {
        Optional<Job> job = ownJob(jobId, caller);
        if (job.isPresent() && job.get().process.isAlive()) {
            job.get().stopped = true;
            HostProcesses.reap(job.get().process);
            job.get().process.waitFor(5, TimeUnit.SECONDS);
        }
        return job.map(this::statusOf);
    }

    /** Whether the caller's job is still running; false for a job that has ended or is not the caller's. */
    public boolean isRunning(String jobId, String caller) {
        return ownJob(jobId, caller).map(job -> job.process.isAlive()).orElse(false);
    }

    private Optional<Job> ownJob(String jobId, String caller) {
        Job job = jobId == null ? null : jobs.get(jobId.strip());
        return job != null && job.owner.equals(caller == null ? "" : caller) ? Optional.of(job) : Optional.empty();
    }

    private Status statusOf(Job job) {
        boolean running = job.process.isAlive();
        if (!running) {
            joinTheDrain(job);
        }
        long now = running ? System.nanoTime() : Math.max(job.endedNanos, job.startedNanos);
        long seconds = Duration.ofNanos(now - job.startedNanos).toSeconds();
        long idle = running ? Duration.ofNanos(System.nanoTime() - job.lastOutputNanos).toSeconds() : 0;
        String state = running ? "running" : job.stopped ? "stopped" : "finished";
        Integer exit = running ? null : job.process.exitValue();
        return new Status(job.id, state, exit, seconds, idle, job.file, job.truncated, tail(job.file), job.command);
    }

    /** The drain of an ended job finishes within moments of the end; the end of the output is read only after it. */
    private static void joinTheDrain(Job job) {
        Thread drain = job.drain;
        if (drain != null && drain != Thread.currentThread()) {
            try {
                drain.join(2_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void drain(Job job) {
        try (InputStream in = job.process.getInputStream(); OutputStream out = Files.newOutputStream(job.file)) {
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) != -1) {
                job.lastOutputNanos = System.nanoTime();
                long room = MOST_OUTPUT_BYTES - job.written;
                if (room <= 0) {
                    job.truncated = true;
                    continue;
                }
                int kept = (int) Math.min(read, room);
                out.write(chunk, 0, kept);
                out.flush();
                job.written += kept;
                if (kept < read) {
                    job.truncated = true;
                }
            }
        } catch (IOException e) {
            // the stream ends with the process, which is how a stopped job ends too
        }
    }

    /** The end of the output file, where a build or a test run says how it went; empty when there is none yet. */
    private static String tail(Path file) {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long length = in.length();
            int size = (int) Math.min(length, TAIL_BYTES);
            byte[] bytes = new byte[size];
            in.seek(length - size);
            in.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private void forgetTheOldestFinished() {
        List<Job> finished = new ArrayList<>();
        for (Job job : jobs.values()) {
            if (!job.process.isAlive()) {
                finished.add(job);
            }
        }
        if (finished.size() <= KEPT_FINISHED) {
            return;
        }
        finished.sort(Comparator.comparingLong((Job job) -> job.endedNanos));
        for (Job old : finished.subList(0, finished.size() - KEPT_FINISHED)) {
            jobs.remove(old.id);
            try {
                Files.deleteIfExists(old.file);
            } catch (IOException ignored) {
                // deleteOnExit takes it at the latest
            }
        }
    }

    /** What the brain is told when its background command has ended: which, how, how long, and where its output is with its last lines. */
    public static String jobEndText(Status ended) {
        return "[jawata] A command you started in the background has ended. This is not a message from the person.\n"
            + "Job: " + ended.jobId() + "\n"
            + "Command: " + ended.command() + "\n"
            + "State: " + ended.state() + (ended.exitCode() == null ? "" : ", exit code " + ended.exitCode()) + ", after " + ended.seconds() + " s\n"
            + "Output file: " + ended.outputFile() + (ended.truncated() ? " (cut at its size limit)" : "") + "\n"
            + "Last lines of its output:\n" + ended.tail();
    }

    /**
     * Whether a job of this registry that runs more than a single test (a suite, judged when it was started) is still running; a job that
     * has ended, by its exit or by being stopped, no longer counts. The engine holds one registry, {@link #shared()}.
     */
    public boolean suiteJobRunning() {
        return jobs.values().stream().anyMatch(job -> job.suite && job.process.isAlive());
    }
}
