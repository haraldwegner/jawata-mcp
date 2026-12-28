package org.jawata.mcp.execution;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;

/**
 * Hire a brain, drive it, bound it, reap it — and PROPOSE (Sprint 28g S9a M5a).
 *
 * <p>jawata has hired a child process before: {@code ForkedTestRunner} spawns a JVM and reads our
 * own event format back. This hires a coding-agent CLI, reads a shape somebody else chose through a
 * {@link BrainDialect}, and enforces the ceilings the process is ours to enforce. It never applies
 * anything: a hired run PROPOSES, because nobody is watching it.</p>
 *
 * <h2>The four defects this is written NOT to carry</h2>
 *
 * <p>A complete Rust implementation of this loop exists as reference
 * ({@code jawata-studio/src-tauri/src/runner.rs}) and has never had a production caller. Its own
 * module doc lists four defects, and each one is a design constraint here rather than a note:</p>
 *
 * <ol>
 *   <li><b>Its step ceiling is inert at every configured value.</b> The loop breaks on its first
 *       pass, so the iteration check can only fire when the ceiling is zero. Here the ceiling is
 *       tested as each line arrives, and {@link Outcome#stoppedBy()} names it when it fires — with
 *       a mutation that sets it to 1 and asserts the run stops.</li>
 *   <li><b>A reaped run books $0.00.</b> Cost arrives only on the terminal event, so a run killed
 *       on its wall clock never sees one — and reading that as zero means the cost ceiling cannot
 *       fire on exactly the expensive runs. {@link Outcome#costUsd()} is ABSENT in that case and
 *       {@link Outcome#sawTerminalCost()} says which it was. <b>A caller must not treat absent as
 *       zero</b>, and nothing here does it for them.</li>
 *   <li><b>A crashed adapter reads as "the model said nothing."</b> The reference sends stderr to
 *       the void and never inspects the exit status, so an adapter that died returns empty text and
 *       looks like silence. Here stderr is kept SEPARATE and reported, the exit code is reported,
 *       and {@link Outcome#saidNothing()} is deliberately false when the child failed — emptiness
 *       and failure are different answers.</li>
 *   <li><b>A malformed schedule is swallowed.</b> That one belongs to M5b, which is not this.</li>
 * </ol>
 *
 * <h2>Why stderr is SEPARATE here</h2>
 *
 * <p>Not from caution — {@code ForkedTestRunner} already learned it the expensive way, and its own
 * comment records that merging moved an {@code OutOfMemoryError}'s evidence out of the reporting
 * stream and turned it into an unexplained exit 2. A brain's stderr is where its crash goes, and a
 * dialect reads stdout; merging them would feed the dialect a stack trace and have it report
 * unreadable lines instead of a failure.</p>
 */
public final class HiredBrain {

    /** How much stderr is kept. Enough to name a crash, bounded so a chatty child cannot grow it. */
    private static final int STDERR_TAIL_LIMIT = 8_192;

    private HiredBrain() {
    }

    /**
     * What a hired run is allowed to consume.
     *
     * @param wallClock    how long the run may take before it is reaped
     * @param maxToolSteps the tool-call ceiling, or a non-positive value for none. NOT the CLI's own
     *     turn limit: one turn may hold several tool calls, which is exactly what a turn limit
     *     cannot see
     * @param maxCostUsd   the cost ceiling, or null for none. Only enforceable against a cost the
     *     brain actually reported — see defect 2 above
     */
    public record Ceilings(Duration wallClock, int maxToolSteps, Double maxCostUsd) {

        /** No ceiling at all: what every hire runs under (28h z132, his ruling: no limits on hires). */
        public static Ceilings none() {
            return new Ceilings(null, 0, null);
        }

        /**
         * A wall-clock ceiling only: no tool-step ceiling and no cost ceiling.
         *
         * @param wallClock how long the run may take before it is reaped
         */
        public static Ceilings of(Duration wallClock) {
            return new Ceilings(wallClock, 0, null);
        }
    }

    /**
     * What came back, with failure and silence kept apart.
     *
     * @param text            everything the brain said, joined
     * @param costUsd         what it reported spending. ABSENT means nothing reported a cost, which
     *     is NOT zero
     * @param toolSteps       tool calls counted as blocks across the whole run
     * @param unreadableLines lines the dialect could not read at all — non-zero means the child is
     *     probably not speaking the dialect we hired it under, which no other field would show
     * @param sawTerminalCost whether a terminal cost event arrived, so a caller can tell a genuine
     *     zero from a run that ended before reporting
     * @param timedOut        whether the wall clock reaped it
     * @param exitCode        the child's exit status, absent when it was reaped before exiting
     * @param stderrTail      the tail of its stderr, which is where a crash goes
     * @param stoppedBy       the ceiling that ended it, or absent when it ended on its own
     * @param toolNames       the names of the tools the brain called, in order. SHORTER than
     *     {@code toolSteps} when the dialect counts calls it cannot name (codex, copilot); the
     *     difference is calls nobody classified, and {@link #unnamedToolSteps()} says how many
     */
    public record Outcome(String text, OptionalDouble costUsd, int toolSteps, int unreadableLines,
                          boolean sawTerminalCost, boolean timedOut, OptionalInt exitCode,
                          String stderrTail, Optional<String> stoppedBy,
                          List<String> toolNames, java.util.Optional<java.util.List<String>> toolsOffered, java.util.Optional<TokenUsage> tokens, java.util.List<ToolCall> toolCalls, java.util.Optional<String> brainSessionId,
                          long toolMillis) {

        /**
         * The shape before the time spent in tools was measured: {@code toolMillis} is -1, which says "not measured" and is never a time
         * (28h Stage 19, the hire-time split).
         */
        public Outcome(String text, OptionalDouble costUsd, int toolSteps, int unreadableLines,
                       boolean sawTerminalCost, boolean timedOut, OptionalInt exitCode,
                       String stderrTail, Optional<String> stoppedBy,
                       List<String> toolNames, java.util.Optional<java.util.List<String>> toolsOffered, java.util.Optional<TokenUsage> tokens, java.util.List<ToolCall> toolCalls, java.util.Optional<String> brainSessionId) {
            this(text, costUsd, toolSteps, unreadableLines, sawTerminalCost, timedOut, exitCode, stderrTail, stoppedBy, toolNames, toolsOffered, tokens, toolCalls, brainSessionId, -1L);
        }

        /** The shape every caller used before names were recorded. */
        public Outcome(String text, OptionalDouble costUsd, int toolSteps, int unreadableLines,
                       boolean sawTerminalCost, boolean timedOut, OptionalInt exitCode,
                       String stderrTail, Optional<String> stoppedBy) {
            this(text, costUsd, toolSteps, unreadableLines, sawTerminalCost, timedOut, exitCode,
                stderrTail, stoppedBy, List.of());
        }

        /**
         * Calls that were counted and never named. A classification built on {@link #toolNames}
         * alone would read these as harmless; a reader must be told they are UNKNOWN.
         */
        public int unnamedToolSteps() {
            return Math.max(0, toolSteps - toolNames.size());
        }

        /** Did it exit cleanly, on its own, inside every ceiling? */
        public boolean clean() {
            return !timedOut && stoppedBy.isEmpty()
                && exitCode.isPresent() && exitCode.getAsInt() == 0;
        }

        /**
         * Did the brain genuinely produce nothing — as opposed to failing?
         *
         * <p>The distinction the reference loses. An adapter that crashed returns empty text too,
         * and calling that "the model said nothing" sends a reader looking for a prompt problem
         * when the problem is that the binary died. Empty text with a failure is NOT silence.</p>
         */
        public boolean saidNothing() {
            return text.isEmpty() && clean();
        }

        /**
         * The shape with the tool names and no tools offered: the offered tools are empty, and the rest is as the fuller shapes.
         *
         * @param text everything the brain said, joined
         * @param costUsd what it reported spending, absent when nothing reported a cost
         * @param toolSteps tool calls counted across the whole run
         * @param unreadableLines lines the dialect could not read
         * @param sawTerminalCost whether a terminal cost event arrived
         * @param timedOut whether the wall clock reaped it
         * @param exitCode the child's exit status, absent when reaped before exiting
         * @param stderrTail the tail of its stderr
         * @param stoppedBy the ceiling that ended it, or absent
         * @param toolNames the names of the tools the brain called, in order
         */
        public Outcome(String text, OptionalDouble costUsd, int toolSteps, int unreadableLines, boolean sawTerminalCost, boolean timedOut, OptionalInt exitCode, String stderrTail, Optional<String> stoppedBy, List<String> toolNames) {
            this(text, costUsd, toolSteps, unreadableLines, sawTerminalCost, timedOut, exitCode, stderrTail, stoppedBy, toolNames, java.util.Optional.empty());
        }

        /**
         * The shape with the tools offered and no token record: the token usage is empty, and the rest is as the fuller shapes.
         *
         * @param text everything the brain said, joined
         * @param costUsd what it reported spending, absent when nothing reported a cost
         * @param toolSteps tool calls counted across the whole run
         * @param unreadableLines lines the dialect could not read
         * @param sawTerminalCost whether a terminal cost event arrived
         * @param timedOut whether the wall clock reaped it
         * @param exitCode the child's exit status, absent when reaped before exiting
         * @param stderrTail the tail of its stderr
         * @param stoppedBy the ceiling that ended it, or absent
         * @param toolNames the names of the tools the brain called, in order
         * @param toolsOffered the tools the brain was offered, when the dialect reports them
         */
        public Outcome(String text, OptionalDouble costUsd, int toolSteps, int unreadableLines, boolean sawTerminalCost, boolean timedOut, OptionalInt exitCode, String stderrTail, Optional<String> stoppedBy, List<String> toolNames, java.util.Optional<java.util.List<String>> toolsOffered) {
            this(text, costUsd, toolSteps, unreadableLines, sawTerminalCost, timedOut, exitCode, stderrTail, stoppedBy, toolNames, toolsOffered, java.util.Optional.empty());
        }

        /**
         * The shape with the token usage and no tool calls recorded: the tool calls are an empty list, and the rest is as the fuller shapes.
         *
         * @param text everything the brain said, joined
         * @param costUsd what it reported spending, absent when nothing reported a cost
         * @param toolSteps tool calls counted across the whole run
         * @param unreadableLines lines the dialect could not read
         * @param sawTerminalCost whether a terminal cost event arrived
         * @param timedOut whether the wall clock reaped it
         * @param exitCode the child's exit status, absent when reaped before exiting
         * @param stderrTail the tail of its stderr
         * @param stoppedBy the ceiling that ended it, or absent
         * @param toolNames the names of the tools the brain called, in order
         * @param toolsOffered the tools the brain was offered, when the dialect reports them
         * @param tokens the token usage the brain reported, when it reports any
         */
        public Outcome(String text, OptionalDouble costUsd, int toolSteps, int unreadableLines, boolean sawTerminalCost, boolean timedOut, OptionalInt exitCode, String stderrTail, Optional<String> stoppedBy, List<String> toolNames, java.util.Optional<java.util.List<String>> toolsOffered, java.util.Optional<TokenUsage> tokens) {
            this(text, costUsd, toolSteps, unreadableLines, sawTerminalCost, timedOut, exitCode, stderrTail, stoppedBy, toolNames, toolsOffered, tokens, java.util.List.of());
        }

        /**
         * The shape with the tool calls and no brain session id: the session id is empty, and the rest is as the fuller shapes.
         *
         * @param text everything the brain said, joined
         * @param costUsd what it reported spending, absent when nothing reported a cost
         * @param toolSteps tool calls counted across the whole run
         * @param unreadableLines lines the dialect could not read
         * @param sawTerminalCost whether a terminal cost event arrived
         * @param timedOut whether the wall clock reaped it
         * @param exitCode the child's exit status, absent when reaped before exiting
         * @param stderrTail the tail of its stderr
         * @param stoppedBy the ceiling that ended it, or absent
         * @param toolNames the names of the tools the brain called, in order
         * @param toolsOffered the tools the brain was offered, when the dialect reports them
         * @param tokens the token usage the brain reported, when it reports any
         * @param toolCalls the tool calls the brain made, in order
         */
        public Outcome(String text, OptionalDouble costUsd, int toolSteps, int unreadableLines, boolean sawTerminalCost, boolean timedOut, OptionalInt exitCode, String stderrTail, Optional<String> stoppedBy, List<String> toolNames, java.util.Optional<java.util.List<String>> toolsOffered, java.util.Optional<TokenUsage> tokens, java.util.List<ToolCall> toolCalls) {
            this(text, costUsd, toolSteps, unreadableLines, sawTerminalCost, timedOut, exitCode, stderrTail, stoppedBy, toolNames, toolsOffered, tokens, toolCalls, java.util.Optional.empty());
        }
    }

    /**
     * What a brain started for the caller {@code callerId} is told of the folders it may use: what the engine tells the brains of the chat
     * session that id leads back to. A chat the engine declared is told its own workspace and no folder of the windows' lists; a child process
     * inherits the engine's own environment, which can name that folder, so the answer sets it empty then (the guard reads an empty folder as no
     * lists). Any other caller is told what every brain was told before.
     */
    static java.util.Map<String, String> accessTold(String callerId) {
        java.util.Map<String, String> told = org.jawata.mcp.access.BrainAccess.environment(HireRegistry.shared().rootOf(callerId));
        if (!told.isEmpty() && !told.containsKey(org.jawata.mcp.access.BrainAccess.EDITOR_FOLDERS_DIR)
                && !told.equals(org.jawata.mcp.access.BrainAccess.environment())) {
            told = new java.util.LinkedHashMap<>(told);
            told.put(org.jawata.mcp.access.BrainAccess.EDITOR_FOLDERS_DIR, "");
        }
        return told;
    }

    /**
     * As {@link #hire(HostProcesses, BrainDialect, HireSite, String, List, Ceilings)}, for the hire whose id is {@code callerId}: the brain is
     * told the workspace of the chat session that id leads back to.
     */
    public static Outcome hire(HostProcesses host, BrainDialect dialect, HireSite base,
            String prompt, List<String> tools, Ceilings ceilings, String callerId)
            throws IOException, InterruptedException {
        // The dialect owns argv (the prompt travels as one argument, unquoted); the caller owns
        // where and with what environment. Stderr is forced APART whatever the caller asked for:
        // a dialect reads stdout, and a merged stream would feed it a crash to misread.
        // A brain started by its dialect is told where its guard reads what the engine allows, as one started over ACP is (second audit
        // 2026-11-20, finding 8): without it that guard refuses the loaded projects' repositories the engine allows.
        java.util.Map<String, String> environment = new java.util.LinkedHashMap<>(base.environment());
        environment.putAll(accessTold(callerId));
        AcpBrainSession.Conversation.waitForToolAnswers(environment, base.cleanEnvironment());
        HostCommand command = new HostCommand(
            dialect.command(prompt, tools == null ? List.of() : tools), base.workingDirectory(),
            environment, ceilings.wallClock(), false, base.cleanEnvironment());

        Process child = host.start(command);
        // A stop from the Agent Control panel kills this process: the read below is blocked and a thread interrupt cannot end it.
        HireRegistry.shared().onStop(() -> HostProcesses.reap(child));
        StringBuilder stderrTail = new StringBuilder();
        Thread stderrDrain = drainStderr(child, stderrTail);

        // The wall clock is a WATCHDOG rather than a read timeout: when it reaps, the child's
        // stdout reaches end-of-stream and the read loop below ends on its own. A bounded
        // readLine does not exist, and a reader thread would need its own interrupt dance.
        boolean[] reapedByClock = {false};
        Thread watchdog = new Thread(() -> {
            try {
                if (!child.waitFor(ceilings.wallClock().toMillis(), TimeUnit.MILLISECONDS)) {
                    reapedByClock[0] = true;
                    HostProcesses.reap(child);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "jawata-hire-watchdog");
        watchdog.setDaemon(true);
        // A run with no wall clock (a hire, 28h z132) has no watchdog: it ends when the brain does, or when it is stopped.
        if (ceilings.wallClock() != null) {
            watchdog.start();
        }

        List<String> said = new ArrayList<>();
        OptionalDouble cost = OptionalDouble.empty();
        boolean sawTerminalCost = false;
        int toolSteps = 0;
        List<String> toolNames = new ArrayList<>();
        // WHAT EACH CALL PASSED, beside the names: the PM's score compares an instruction's tool and
        // arguments with the call the worker actually made.
        List<ToolCall> toolCalls = new ArrayList<>();
        // What the brain reported spending, from its own final event; absent for a brain that reports none.
        Optional<TokenUsage> tokens = Optional.empty();
        // What the brain's own CLI said it offers, when its dialect reads that (claude's init event).
        Optional<List<String>> toolsOffered = Optional.empty();
        int unreadable = 0;
        String stoppedBy = null;

        try (BufferedReader out = new BufferedReader(
                new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = out.readLine()) != null) {
                BrainLine read = dialect.read(line);
                if (!read.parsed()) {
                    unreadable++;
                    continue;
                }
                // 28h z102: a line the brain prints is a sign of life, and each call it names is counted, as over ACP.
                HireRegistry.shared().noteUsage(java.util.OptionalLong.empty(), read.costUsd());
                ToolCall.lines(read.toolNames(), read.toolCalls()).forEach(HireRegistry.shared()::noteToolCall);
                // S16-18: a brain's CLOSING line restates the answer its earlier lines already gave —
                // a one-turn reply is in both, and collecting both made "READY" read "READY\nREADY".
                // It is the answer only when nothing else was said, so a run that produced no turn
                // text still reports the one thing it did say, an error message included.
                if (!(read.terminal() && !said.isEmpty())) {
                    read.text().ifPresent(text -> {
                        said.add(text);
                        // 28h z85: the lines it writes for its lead are read from what it says, as over ACP.
                        HireRegistry.shared().noteText(text + "\n");
                    });
                }
                toolSteps += read.toolSteps();
                toolNames.addAll(read.toolNames());
                toolCalls.addAll(read.toolCalls());
                HireRegistry.shared().noteOwnWrites(read.toolCalls());
                if (read.tokens().isPresent()) {
                    tokens = tokens.isPresent() ? Optional.of(tokens.get().plus(read.tokens().get())) : read.tokens();
                }
                if (read.toolsOffered().isPresent()) {
                    toolsOffered = read.toolsOffered();
                }
                if (read.costUsd().isPresent()) {
                    cost = read.costUsd();
                    sawTerminalCost = true;
                }

                // THE CEILINGS, CHECKED AS THE RUN HAPPENS. The reference checks its step ceiling
                // once per loop pass and its loop always breaks on the first pass, so the ceiling
                // is inert at every value but zero. Checking here is what makes it a bound.
                if (ceilings.maxToolSteps() > 0 && toolSteps > ceilings.maxToolSteps()) {
                    stoppedBy = "tool steps: " + toolSteps + " over the ceiling of "
                        + ceilings.maxToolSteps();
                } else if (ceilings.maxCostUsd() != null && cost.isPresent()
                        && cost.getAsDouble() > ceilings.maxCostUsd()) {
                    stoppedBy = "cost: " + cost.getAsDouble() + " over the ceiling of "
                        + ceilings.maxCostUsd();
                }
                if (stoppedBy != null) {
                    HostProcesses.reap(child);
                    break;
                }
            }
        } catch (IOException e) {
            // The stream dies with the process — expected on a reap, and not a failure of the run.
        }

        watchdog.interrupt();
        boolean exited = child.waitFor(5, TimeUnit.SECONDS);
        // Belt: a ceiling breach reaped above, the clock reaped in the watchdog, and anything else
        // that left the child alive is reaped here rather than leaked.
        if (!exited) {
            HostProcesses.reap(child);
            child.waitFor(2, TimeUnit.SECONDS);
        }
        stderrDrain.join(2_000);

        OptionalInt exitCode = child.isAlive() ? OptionalInt.empty()
            : OptionalInt.of(child.exitValue());

        return new Outcome(String.join("\n", said), cost, toolSteps, unreadable, sawTerminalCost,
            reapedByClock[0], exitCode, stderrTail.toString(), Optional.ofNullable(stoppedBy),
            List.copyOf(toolNames), toolsOffered, tokens, List.copyOf(toolCalls));
    }

    /**
     * Drain stderr into a bounded tail on its own thread.
     *
     * <p>Two jobs, and only one of them is reporting. A pipe holds about 64KB: a child that writes
     * past it with nobody reading blocks in {@code write()} for ever, so this must run whether or
     * not anyone reads the result. {@code SystemHostProcesses#run} drains for exactly that reason
     * and throws the bytes away; this keeps the tail, because a hired brain's crash goes here and
     * the reference's habit of discarding it is what makes a dead adapter look silent.</p>
     */
    private static Thread drainStderr(Process child, StringBuilder tail) {
        Thread drain = new Thread(() -> {
            try (BufferedReader err = new BufferedReader(
                    new InputStreamReader(child.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = err.readLine()) != null) {
                    synchronized (tail) {
                        if (tail.length() < STDERR_TAIL_LIMIT) {
                            tail.append(line).append('\n');
                        }
                    }
                }
            } catch (IOException ignored) {
                // The stream dies with the process — expected on teardown.
            }
        }, "jawata-hire-drain-err");
        drain.setDaemon(true);
        drain.start();
        return drain;
    }
}
