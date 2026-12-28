package org.jawata.mcp.execution;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The hires that are running right now, so one of them can be stopped from the Agent Control panel (Sprint 28h, S9).
 *
 * <p>The agent knows a hire by the tool call that started it, and the hire tool knows it by its seat and brief; neither knows the other's
 * handle, so a running hire is found by the pair, seat and brief, which two hires only share when they are the same job.</p>
 *
 * <p>A stop does two things. It runs what the hire registered to be run on a stop, which is how the code that started the brain's process
 * kills it: a hire reading that process's output is blocked in a read that a thread interrupt cannot end, so killing the process is what ends
 * the read. Then it interrupts the thread, for a hire that is waiting rather than reading. The hire is marked as stopped by the person, so
 * its answer says so instead of reporting a failed or interrupted run.</p>
 */
public final class HireRegistry {

    /**
     * What a running hire's brain has reported so far, read off its stream as it arrives (S9, E3): the tool calls it has made, the size of
     * its context at its last usage report, and the cost it last reported. A figure the brain has not sent is absent, never zero.
     */
    public record Progress(int toolSteps, OptionalLong contextTokens, OptionalDouble costUsd, List<String> calls) {

        public Progress(int toolSteps, OptionalLong contextTokens, OptionalDouble costUsd) {
            this(toolSteps, contextTokens, costUsd, List.of());
        }
    }

    /**
     * What a running hire's brain said of one tool call beyond its line (28h-C26-25): the status its own updates gave ({@code completed},
     * {@code failed} or {@code in_progress}), the file change its diff content block carried, and the output text it carried. A part the
     * updates never carried is absent.
     */
    public record CallDetail(Optional<String> status, Optional<Diff> diff, Optional<String> output) {

        /** One file change a call made: the path, the text before ({@code null} for a new file) and the text after. */
        public record Diff(String path, String oldText, String newText) {
        }

        /**
         * This call's details as a finished hire's answer carries them (28h-C26-25 B) and the transcript turn names them: {@code status}, {@code diff}
         * ({@code path}, {@code oldText}, {@code newText}; a new file's old text is {@code null}) and {@code output}, each only when kept.
         */
        public java.util.Map<String, Object> asAnswer() {
            java.util.Map<String, Object> answer = new java.util.LinkedHashMap<>();
            status.ifPresent(kept -> answer.put("status", kept));
            diff.ifPresent(change -> {
                java.util.Map<String, Object> shown = new java.util.LinkedHashMap<>();
                shown.put("path", change.path());
                shown.put("oldText", change.oldText());
                shown.put("newText", change.newText());
                answer.put("diff", shown);
            });
            output.ifPresent(text -> answer.put("output", text));
            return answer;
        }
    }

    private static final class Running {
        final String seat;
        final String brief;
        /** The first name this hire carries, given when it was registered (Stage 24, D55). */
        final String name;
        /** What this hire works on, in the few words of the agent that hired it (28h-bugfixes D4); empty for a hire registered without one. */
        volatile String task = "";
        /** The program this hire runs on, by the name a person reads, and the model asked of it; empty until the hire tool says. */
        volatile String brain = "";
        volatile String model = "";
        /** The id of the caller that issued this hire: when that caller is a hired lead, the plan id of the lead's own hire (Stage 24, D55). */
        volatile String leadId;
        /** This hire's own plan id, known once its plan is open; empty before. */
        volatile String planId = "";
        /** Whether this hire runs on an engine thread started for it, so its result comes back as a new turn and not as the call's answer. */
        volatile boolean background;
        /**
         * Whether this background hire's work and registration have ended and only its report is still to be kept (Phase 1b H1): such a hire
         * stays among the running ones until {@link HireRegistry#record} has routed its report, so its lead's wait, its card and the stop all
         * still see it while its answer is built. It reads no inbox and holds no report any more.
         */
        volatile boolean closed;
        /** Whether this hire's report has been kept by {@link HireRegistry#record}; a hire whose report came first is dropped by its close at once. */
        volatile boolean reported;
        /** What the engine itself saw this hire do (Phase 1b H3, held apart at C1b R1). */
        final HireFacts facts = new HireFacts(System.currentTimeMillis(), "", "", new java.util.concurrent.ConcurrentLinkedDeque<>());
        /** Whether this hire continues its seat's earlier session (28h-bugfixes H24); its facts say continued or new. */
        volatile boolean continued;
        /** The kind of this hire's start as an arrival of its seat's agent (2e W19): first, a new task, or a correction; its record of what it read says it. */
        volatile String arrival = ReadRecord.FIRST;
        /** Whether this hire started clean from the report of an earlier hire of its seat that reached its size (28h-bugfixes H15). */
        volatile boolean fromHandover;
        /** The packages this hire has claimed to work in (Stage 24, M13); empty when it claimed none, and emptied when the hire ends. */
        volatile java.util.Set<String> claims = java.util.Set.of();
        /** When the claims were made, in milliseconds. */
        volatile long claimedAtMs;
        /** When this hire last showed a sign of life (28h Stage 27, z28): a tool call, a usage report, a compaction, or its plan opening; the time it registered until then. */
        volatile long lastActivityMs = System.currentTimeMillis();
        /** How many seconds this hire had been quiet when the engine stopped it for that (28h Stage 27, z28, the second ceiling); negative while it was not. */
        volatile long stalledForSeconds = -1;
        /** The context size at which this hire is told to finish and report (28h D58 (c)); zero is no limit. */
        volatile long replaceAtTokens;
        /** The context size at which this hire reached that limit; negative while it has not. */
        volatile long limitReachedAt = -1;
        /** The context size at which the engine stopped it for running on past its limit; negative while it was not. */
        volatile long cutAt = -1;
        /** The caller id of the hirer that stopped this hire (28h z136); {@code null} when no hirer did. */
        volatile String stoppedByHirer;
        /** The sign-of-life time at which the subscribers were told this hire had gone quiet, so one stretch of quiet is told once; 0 until told. */
        volatile long quietToldAtMs;
        final Thread thread;
        /** When this hire was registered, in milliseconds. */
        final long startedAtMs = System.currentTimeMillis();
        final List<Runnable> onStop = new CopyOnWriteArrayList<>();
        volatile Progress progress = new Progress(0, OptionalLong.empty(), OptionalDouble.empty());
        /** Where each call named by an id stands among the progress calls, and its title, so its line is written again once its input arrives; the hire's thread only. */
        final java.util.Map<String, java.util.Map.Entry<Integer, String>> lines = new java.util.HashMap<>();
        /** The positions among the progress calls of the calls seen to end (28hb-231): the brain closed them, the engine answered them, or the turn they were in ended. */
        final java.util.Set<Integer> endedCalls = java.util.concurrent.ConcurrentHashMap.newKeySet();
        /** What the brain's updates said of each call beyond its line (28h-C26-25), by the call's position among the progress calls. */
        final java.util.Map<Integer, CallDetail> details = new ConcurrentHashMap<>();
        /** Whether the brain is compacting its own context right now, as its stream last said. */
        volatile boolean compacting;
        /**
         * The reports of this lead's hires that its run never put in front of its brain, held until this lead ends and then told again for its
         * chat (28h-C27-18). Read and written only under the registry's lock, which closing this hire holds too, so none is added after the drain.
         */
        final List<Event> handedUp = new java.util.ArrayList<>();
        /** The progress lines this hire's brain has written so far (28h z85). */
        final StepLines steps = new StepLines();

        /** The event that tells subscribers this hire has finished a progress line; none before its plan is open. */
        Optional<Event> steppedEvent() {
            return planId.isEmpty() ? Optional.empty()
                : Optional.of(new Event("step", planId, name, seat, brief, leadId, null, background));
        }

        Running(String seat, String brief, String name, String leadId, Thread thread) {
            this.seat = seat;
            this.brief = brief;
            this.name = name;
            this.leadId = leadId;
            this.thread = thread;
        }

        /** The context size, in tokens, this hire last reported through {@link HireRegistry#noteUsage}; 0 when it has reported none. */
        public long contextTokens() {
            return progress.contextTokens().orElse(0L);
        }
    }

    /** A hire registered as running on the current thread; closing it removes the hire. */
    public final class Registration implements AutoCloseable {
        private final Running hire;

        private Registration(Running hire) {
            this.hire = hire;
        }

        /** The first name this hire was given when it was registered. */
        public String name() {
            return hire.name;
        }

        /**
         * Claims these files or folders for this hire (Stage 24, M13; by file since 28h Stage 28 item 10). The answer is a refusal naming the holder
         * when another running hire that is not an ancestor of this one holds an overlapping one, and empty when the claim is made; a claim lasts
         * until this hire ends.
         */
        public Optional<String> claim(java.util.Collection<String> packages) {
            return HireRegistry.this.claim(hire, packages);
        }

        /** The files and folders this hire holds now (28h-bugfixes H27 (b)): its compile check counts only the errors inside them. */
        public java.util.Set<String> claims() {
            return hire.claims;
        }

        /** Says whether this hire continues its seat's earlier session, which its facts show as continued or new (28h-bugfixes H24). */
        public void continuing(boolean earlierSession) {
            hire.continued = earlierSession;
        }

        /**
         * Says what kind of arrival this hire's start is (28h-bugfixes 2e W19, D13 item 9): {@link ReadRecord#FIRST} for a hire that corrects
         * nothing, {@link ReadRecord#CORRECTION} for a hire that corrects a result. The record of what the hire read carries it, in its answer and in its row of Ask the team.
         */
        public void arrivingAs(String kind) {
            hire.arrival = kind;
        }

        /** The kind of arrival this hire's start is, as {@link #arrivingAs} said; first when nothing was said. */
        public String arrival() {
            return hire.arrival;
        }

        /** Says that this hire started clean from an earlier hire's report, which its facts show (28h-bugfixes H15). */
        public void fromHandover(boolean handedOver) {
            hire.fromHandover = handedOver;
        }

        /** The progress lines this hire has written for its lead (28h z85). */
        public List<String> progressLines() {
            return hire.steps.all();
        }

        /** Records the program and model this hire runs on, which its card shows from the start (28h-bugfixes). */
        public void runsOn(String brain, String model) {
            hire.brain = brain == null ? "" : brain;
            hire.model = model == null ? "" : model;
        }

        /** The context size, in tokens, this hire last reported; 0 when it has reported none (the figure {@code EndedWork} keeps for the 80 % rule). */
        public long contextTokens() {
            return hire.contextTokens();
        }

        /** Whether the person stopped this hire; true once, then the mark is gone. */
        public boolean wasStopped() {
            return stopped.remove(hire.thread);
        }

        @Override
        public void close() {
            List<Event> handed;
            synchronized (HireRegistry.this) {
                hire.claims = java.util.Set.of();
                if (hire.background && !hire.planId.isEmpty() && !hire.reported) {
                    // Phase 1b H1: the report of a background hire is built after its registration closes (the observer, the journal, the
                    // census of other folders), so the hire stays among the running until record() has put its report in its lead's hands.
                    hire.closed = true;
                } else {
                    running.remove(hire);
                }
                stopped.remove(hire.thread);
                if (!hire.planId.isEmpty()) {
                    endedOn.put(hire.thread, new Ended(hire.planId, hire.name, hire.progress.costUsd()));
                }
                handed = List.copyOf(hire.handedUp);
                hire.handedUp.clear();
                // 28h z102: its lead was waiting for it, so the lead's quiet counts from now, when there is a report to read.
                for (Running lead : running) {
                    if (!lead.planId.isEmpty() && lead.planId.equals(hire.leadId)) {
                        lead.lastActivityMs = System.currentTimeMillis();
                    }
                }
            }
            // Told outside the lock, now that this hire no longer runs: the reports its brain never read go to its chat.
            handed.forEach(HireRegistry.this::retell);
            // 28hb-85: what this hire held is free again
            claimWatchers.forEach(Runnable::run);
        }

        /** Sets the context size at which this hire is told to finish and report; zero is no limit (28h D58 (c)). */
        public void replaceAt(long tokens) {
            hire.replaceAtTokens = tokens;
        }

        /** The context size at which this hire reached its limit; none while it has not. */
        public OptionalLong limitReachedAt() {
            return hire.limitReachedAt < 0 ? OptionalLong.empty() : OptionalLong.of(hire.limitReachedAt);
        }

        /** The context size at which the engine stopped this hire for running on past its limit; none when it did not. */
        public OptionalLong cutAt() {
            return hire.cutAt < 0 ? OptionalLong.empty() : OptionalLong.of(hire.cutAt);
        }

        /** How many seconds this hire had been quiet when the engine stopped it for that (28h Stage 27, z28); none when it was not stopped as a stall. */
        public OptionalLong stalledFor() {
            return hire.stalledForSeconds < 0 ? OptionalLong.empty() : OptionalLong.of(hire.stalledForSeconds);
        }

        /** The caller id of the hirer that stopped this hire (28h z136); none when no hirer did. */
        public Optional<String> stoppedByHirer() {
            return Optional.ofNullable(hire.stoppedByHirer);
        }

        /**
         * What this hire's calls kept of their updates (28h-C26-25 B), read from the hire's own record, so it is still here after {@link #close} took the
         * hire out of the registry and before its answer is built. The registry keeps a call only when its title was not blank while the answer lists every
         * call, so the two lists' positions agree only when they have the same length; for any other {@code calls} no position can be told to agree and
         * none is answered.
         *
         * @param calls how many calls the answer lists
         * @return the details by the call's position, or none when the registry kept a different number of calls
         */
        public java.util.Map<Integer, CallDetail> callDetails(int calls) {
            return hire.progress.calls().size() == calls ? java.util.Map.copyOf(hire.details) : java.util.Map.of();
        }

        /**
         * The {@link #callDetails} of this hire as its answer carries them (28h-C26-25 B): each call's {@link CallDetail#asAnswer} under the call's
         * position as text, in position order; empty when no call kept anything or the positions cannot be told to agree.
         *
         * @param calls how many calls the answer lists
         */
        public java.util.Map<String, java.util.Map<String, Object>> callDetailsAnswer(int calls) {
            java.util.Map<String, java.util.Map<String, Object>> answer = new java.util.LinkedHashMap<>();
            new java.util.TreeMap<>(callDetails(calls)).forEach((position, detail) -> answer.put(String.valueOf(position), detail.asAnswer()));
            return answer;
        }
    }

    /**
     * Which hire ended last on a thread: its plan id and first name, and the last cost its brain reported while it ran (28hb-157), read at the close
     * while the hire's progress is still held; none when it reported none. A hire that was stopped has no final cost event, so this is the figure its
     * kept answer carries.
     */
    public record Ended(String planId, String name, OptionalDouble lastReportedCost) {

        /**
         * The key of a failed hire's answer that says its {@code costUsd} is the last figure the brain reported while the hire ran, not a final
         * cost: a hire that was stopped ended without its brain's final cost event (ledger row 28hb-157).
         */
        public static final String COST_IS_LAST_REPORTED = "costUsdIsLastReported";

        /** A hire that ended with no last reported cost. */
        public Ended(String planId, String name) {
            this(planId, name, OptionalDouble.empty());
        }
    }

    /**
     * The hire that last ended on each thread, until the caller that ran it reads it. A hire that ends in an error, a stop included, has no answer
     * to carry its plan id and name, so without this the end of it is announced under neither (28h S19-2: a stopped hire's card went on running).
     */
    private final java.util.Map<Thread, Ended> endedOn = new ConcurrentHashMap<>();

    /** The plan id and name of the hire that last ended on the current thread, once; none when it ended before its plan opened or none ended. */
    public Optional<Ended> takeEnded() {
        return Optional.ofNullable(endedOn.remove(Thread.currentThread()));
    }

    /**
     * How long a running hire may show no sign of life before it is called stalled (28h Stage 27, z28): the first ceiling, at which a client that
     * asks {@code hire_wait} is told and the card of the hire says so. The second, past which the engine stops the hire, is a host setting.
     */
    public static final long STALLED_AFTER_SECONDS = 300;

    private volatile long quietCeilingSeconds = STALLED_AFTER_SECONDS;

    /** How many seconds a running hire may show no sign of life before it is told as stalled (the first ceiling): the host's setting when it set one, else {@value #STALLED_AFTER_SECONDS}. */
    public long quietCeiling() {
        return quietCeilingSeconds;
    }

    /** Sets the first ceiling, which the hire tool reads from the host's settings on every hire; a value of zero or less puts back the default. */
    public void quietCeiling(long seconds) {
        quietCeilingSeconds = seconds > 0 ? seconds : STALLED_AFTER_SECONDS;
    }

    private static final HireRegistry SHARED = new HireRegistry();

    /** The seat whose hires carry no first name (28hb-227): the observer, a check on another hire. */
    private static final String NO_NAME_SEAT = "observer";

    private final List<Running> running = new CopyOnWriteArrayList<>();
    private final Set<Thread> stopped = ConcurrentHashMap.newKeySet();

    /** The one registry of running hires in this process, which the hire tool fills and the agent face reads. */
    public static HireRegistry shared() {
        return SHARED;
    }

    /**
     * Registers a hire of this seat for this brief as running on the current thread, and gives it the next first name of this conversation,
     * the id of the caller that issued it, so two hires of one seat in one conversation can be told apart. A stop mark left on this thread by an
     * earlier hire is dropped: it would otherwise end this hire the moment its brain's process started. Registering, stopping and closing take
     * turns, so a stop cannot mark a thread whose hire has just closed.
     *
     * <p>The hire carries the {@code task} its card shows (28h-bugfixes D4), and, for a hire that continues the same seat's earlier session,
     * that hire's {@code name}, so the card is the same agent with a new task. A name another running hire carries is not taken again: two
     * running agents of one name could not be told apart.</p>
     */
    public synchronized Registration begin(String seat, String brief, String task, String conversationKey, Optional<String> continuing) {
        // The names are drawn for the whole chat the hire traces back to, not for the lead that issued it: two chief engineers under two project
        // managers of one chat were given the same name by a run with Cursor, and a row must tell them apart.
        // 28hb-227: an observer is a check on the hire it observes, not a person of the team: it takes no first name and draws none from the chat
        String name = NO_NAME_SEAT.equals(seat) ? ""
            : continuing.filter(kept -> running.stream().noneMatch(other -> other.name.equals(kept)))
                .orElseGet(() -> nextFreeName(rootOf(conversationKey)));
        Running hire = new Running(seat, normal(brief), name, leadOf(conversationKey), Thread.currentThread());
        hire.task = task == null ? "" : task.strip();
        stopped.remove(hire.thread);
        endedOn.remove(hire.thread); // an end nobody read belongs to an earlier hire of this thread
        hire.background = backgroundNext.remove(hire.thread);
        running.add(hire);
        if (!hire.leadId.isEmpty()) {
            startedUnder.merge(hire.leadId, 1, Integer::sum);
            int atOnce = (int) running.stream().filter(other -> other.leadId.equals(hire.leadId)).count();
            peakUnder.merge(hire.leadId, atOnce, Math::max);
        }
        begun.incrementAndGet();
        return new Registration(hire);
    }

    /**
     * The id a new hire is issued under (28h-bugfixes, finding 28hb-21): the plan id of the running lead whose brain presents this caller key, when
     * {@link #speaksFor} mapped the key to that plan, so the lead link is right the moment the hire begins and does not wait for {@link #startedBy}
     * to correct it. A key that is already a running plan's id, a key that speaks for a chat, and a key nobody registered stay as they were seen.
     */
    private String leadOf(String callerKey) {
        if (callerKey == null || callerKey.isEmpty() || isRunningPlan(callerKey)) {
            return callerKey == null ? "" : callerKey;
        }
        String speaksFor = issuedBy.get(callerKey);
        return speaksFor != null && isRunningPlan(speaksFor) ? speaksFor : callerKey;
    }

    /** How many hires this engine has begun, which with the running list answers whether any hire worked since a moment. */
    private final java.util.concurrent.atomic.AtomicLong begun = new java.util.concurrent.atomic.AtomicLong();

    /** A moment to ask {@link #workedSince} about later (28h z114). */
    public record WorkMark(long begun, boolean anyRunning) {
    }

    /** This moment, for {@link #workedSince}. */
    public WorkMark workMark() {
        return new WorkMark(begun.get(), !running.isEmpty());
    }

    /** Whether any hire was working at the mark, began after it, or is working now. */
    public boolean workedSince(WorkMark mark) {
        return mark.anyRunning() || begun.get() != mark.begun() || !running.isEmpty();
    }

    /**
     * Registers what a stop does to the hire running on the current thread, such as killing the brain's process it has just started. When no
     * hire is registered on this thread, as in a run made outside the hire tool, there is nothing to stop and nothing is registered. A stop
     * that came before the process was started has already gone by, so the action is run at once: otherwise the process would start after
     * the stop and nothing would ever end it.
     */
    public void onStop(Runnable action) {
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread()) {
                hire.onStop.add(action);
                if (stopped.contains(hire.thread)) {
                    action.run();
                }
            }
        }
    }

    /**
     * Counts one more tool call for the hire running on the current thread and keeps its title, so Agent Control can show the calls of a hire
     * that still runs (28h D57 (i)); a thread running no hire is ignored.
     *
     * @param title the call's title as the brain streamed it; a blank one is counted and not kept
     */
    public void noteToolCall(String title) {
        List<Event> told = new java.util.ArrayList<>();
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread()) {
                Progress seen = hire.progress;
                List<String> calls = title == null || title.isBlank() ? seen.calls()
                    : java.util.stream.Stream.concat(seen.calls().stream(), java.util.stream.Stream.of(title)).toList();
                hire.progress = new Progress(seen.toolSteps() + 1, seen.contextTokens(), seen.costUsd(), calls);
                hire.lastActivityMs = System.currentTimeMillis();
                if (title != null && !title.isBlank()) {
                    hire.facts.lastCallAtMs = hire.lastActivityMs;
                }
                // 28h z166: the call ends the line being written, whether or not the brain sent a newline first
                if (hire.steps.endLine()) {
                    hire.steppedEvent().ifPresent(told::add);
                }
            }
        }
        told.forEach(this::tell);
    }

    /**
     * Keeps the files these calls of its own editor wrote as written by the plan of the hire running on the current thread (28h z120); a
     * thread running no hire, or a hire whose plan is not open yet, is ignored.
     */
    public void noteOwnWrites(List<ToolCall> made) {
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread()) {
                WrittenFiles.shared().record(hire.planId, OwnWrites.pathsWritten(made));
            }
        }
    }

    /**
     * Records what the brain of the hire running on the current thread last reported about its usage. A figure the report did not carry keeps
     * the value the hire had before it: a report that names only a context size has not said the cost fell to nothing.
     */
    public void noteUsage(OptionalLong contextTokens, OptionalDouble costUsd) {
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread()) {
                Progress seen = hire.progress;
                hire.progress = new Progress(seen.toolSteps(), contextTokens.isPresent() ? contextTokens : seen.contextTokens(),
                    costUsd.isPresent() ? costUsd : seen.costUsd(), seen.calls());
                hire.lastActivityMs = System.currentTimeMillis();
                contextTokens.ifPresent(context -> heldToItsLimit(hire, context));
            }
        }
    }

    /**
     * What a hire's context size does at its limit (28h D58 (c)): reaching it is noted, which its next tool answer tells it, and a quarter past
     * it the hire is stopped as a person's stop ends it, unless hires of its own still run, whose reports it waits for. A hire that reaches its
     * limit and then goes quiet is stopped the same way before that (28hb-343, {@link #watchQuietAtItsLimit}).
     */
    private void heldToItsLimit(Running hire, long context) {
        if (hire.replaceAtTokens <= 0 || context < hire.replaceAtTokens) {
            return;
        }
        if (hire.limitReachedAt < 0) {
            hire.limitReachedAt = context;
            watchQuietAtItsLimit(hire);
        }
        if (hire.cutAt < 0 && context >= hire.replaceAtTokens + hire.replaceAtTokens / 4
            && (hire.planId.isEmpty() || runningNamesFor(hire.planId).isEmpty())) {
            cut(hire, context);
        }
    }

    /** How long a hire at its limit must have made no call and reported no usage before the engine ends it, in milliseconds (28hb-343). */
    private static final long QUIET_AT_LIMIT_MS = 6000;

    /** How often a hire that reached its limit is looked at for that quiet, in milliseconds (28hb-343). */
    private static final long QUIET_LOOK_EVERY_MS = 1000;

    /** The one daemon thread that looks at the hires that reached their limit (28hb-343); it holds no hire once the hire ended or was cut. */
    private final java.util.concurrent.ScheduledExecutorService quietAtLimit = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(task -> {
        Thread watcher = new Thread(task, "jawata-hire-quiet-at-limit");
        watcher.setDaemon(true);
        return watcher;
    });

    /**
     * Ends the hire as the stop of a person does: marks its context at the cut, lets the thread know it was stopped, runs its stop hooks, and
     * interrupts it. Both ways a hire at its limit is cut, running on a quarter past it and going quiet at it, end it here.
     */
    private void cut(Running hire, long context) {
        synchronized (this) {
            hire.cutAt = context;
            stopped.add(hire.thread);
            hire.onStop.forEach(Runnable::run);
            hire.thread.interrupt();
        }
    }

    /**
     * Starts the look at a hire that has just reached its limit (28hb-343): every {@value #QUIET_LOOK_EVERY_MS} ms until the hire has ended or been
     * cut, a hire that made no call and reported no usage for {@value #QUIET_AT_LIMIT_MS} ms, and has no hire of its own running, is cut.
     */
    private void watchQuietAtItsLimit(Running hire) {
        quietAtLimit.schedule(new Runnable() {
            @Override
            public void run() {
                try {
                    if (hire.cutAt >= 0 || hire.closed || !running.contains(hire)) {
                        return;
                    }
                    boolean quiet = effectiveIdleSeconds(hire, System.currentTimeMillis()) * 1000 >= QUIET_AT_LIMIT_MS;
                    if (quiet && (hire.planId.isEmpty() || runningNamesFor(hire.planId).isEmpty())) {
                        synchronized (HireRegistry.this) {
                            if (hire.cutAt < 0 && !hire.closed && running.contains(hire)) {
                                cut(hire, hire.progress.contextTokens().orElse(hire.limitReachedAt));
                            }
                        }
                        return;
                    }
                } catch (RuntimeException unlooked) {
                    // a look that failed is made again at the next second: the hire must not stay uncut for it
                }
                quietAtLimit.schedule(this, QUIET_LOOK_EVERY_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        }, QUIET_LOOK_EVERY_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    /** What the hire with this plan id is told with each tool answer once its context reached its limit; none before that (28h D58 (c)). */
    public Optional<String> replacementNotice(String callerId) {
        if (callerId == null || callerId.isEmpty()) {
            return Optional.empty();
        }
        for (Running hire : running) {
            if (callerId.equals(hire.planId) && hire.limitReachedAt >= 0) {
                String waits = runningNamesFor(hire.planId).isEmpty() ? "" : "Wait for the reports of your own hires first. ";
                return Optional.of("Your context reached " + hire.limitReachedAt + " tokens; your role is replaced at " + hire.replaceAtTokens
                    + ". " + waits + "Finish the step you are on, start nothing new, and end with your report: what is done, what is left, what you "
                    + "changed and what failed. Your lead hires a successor for what is left.");
            }
        }
        return Optional.empty();
    }

    /** Records that the brain of the hire running on the current thread began or ended compacting its context; a thread running no hire is ignored. */
    public void noteCompaction(boolean compacting) {
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread()) {
                hire.compacting = compacting;
                hire.lastActivityMs = System.currentTimeMillis();
            }
        }
    }

    /** Whether the running hire of this seat for this brief is compacting its context at this moment; false when no such hire is running. */
    public boolean compacting(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief))) {
                return hire.compacting;
            }
        }
        return false;
    }

    /** What the running hire of this seat for this brief has reported so far; none when no such hire is running. */
    public Optional<Progress> progress(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief))) {
                return Optional.of(hire.progress);
            }
        }
        return Optional.empty();
    }

    /** What a running hire has reported so far and for how many seconds it has run (28h z136). */
    public record SoFar(Progress progress, long seconds, List<String> progressLines) {
    }

    /** What the running hire of this plan has used so far; none when no such hire is running. */
    public Optional<SoFar> soFarOfPlan(String planId) {
        for (Running hire : running) {
            if (hire.planId.equals(planId)) {
                return Optional.of(new SoFar(hire.progress, (System.currentTimeMillis() - hire.startedAtMs) / 1000, hire.steps.all()));
            }
        }
        return Optional.empty();
    }

    /** The last progress line the running hire of this plan has finished (28h z85); none when it has finished none or no such hire runs. */
    public Optional<String> latestStepOfPlan(String planId) {
        for (Running hire : running) {
            if (hire.planId.equals(planId)) {
                return hire.steps.latest();
            }
        }
        return Optional.empty();
    }

    /**
     * What the registry tells a subscriber about a hire (Stage 24, M8): {@code started} when its plan opens, {@code finished} when its answer is
     * kept. The lead id is the id of the caller that issued the hire; the answer is set only on a finished event.
     */
    public record Event(String kind, String planId, String name, String seat, String brief, String leadId, com.fasterxml.jackson.databind.JsonNode answer, boolean background) {

        public Event(String kind, String planId, String name, String seat, String brief, String leadId, com.fasterxml.jackson.databind.JsonNode answer) {
            this(kind, planId, name, seat, brief, leadId, answer, false);
        }

        /** How the hire this event is about reads in a line: first name, a dot and seat; the seat alone for a hire that has no name (28hb-227). */
        public String label() {
            return name.isEmpty() ? seat : name + " · " + seat;
        }
    }

    private final List<java.util.function.Consumer<Event>> subscribers = new CopyOnWriteArrayList<>();

    /** The caller that issued each hire by plan id, kept after the hire ends so a late event can still be tied to the conversation it belongs to. */
    private final java.util.Map<String, String> issuedBy = new ConcurrentHashMap<>();

    /** Subscribes to the events of every hire in this process and answers what ends the subscription. */
    public Runnable subscribe(java.util.function.Consumer<Event> subscriber) {
        subscribers.add(subscriber);
        return () -> subscribers.remove(subscriber);
    }

    /**
     * What a hired lead's run waits on between its turns (Stage 24, M12): the reports of the hires its brain started in the background. It counts
     * those hires from the moment they start and not from the moment they end, so a lead is never told it has nothing out in the instant between a
     * hire's registration closing and its report being kept.
     *
     * <p>The inbox also owns what happens to a report its lead's brain never read (28h-C27-18). A report is taken in by {@link #offer} and counts
     * as read only when the lead says its brain answered the turn that showed it ({@link #delivered}). Closing the inbox, whatever way the lead's
     * run ended (its brain died, a ceiling stopped it, a report came after its last turn), hands every report not read up to the registry, which
     * holds it on the lead's own record and tells it again for the lead's chat when the lead ends. A closed inbox refuses new reports, so one
     * that arrives while it closes goes the same way.</p>
     */
    public final class Inbox implements AutoCloseable {
        private final java.util.concurrent.LinkedBlockingQueue<Event> reports = new java.util.concurrent.LinkedBlockingQueue<>();
        /** The plan ids of this lead's hires that are out. A set, so a report of a hire never counted takes nothing off. */
        private final java.util.Set<String> out = ConcurrentHashMap.newKeySet();
        /** The plan ids whose report has come, so a "started" event told after the report does not count the hire as out again; guarded by this inbox. */
        private final java.util.Set<String> reported = new java.util.HashSet<>();
        private final Runnable unsubscribe;
        /** The reports the lead's run has taken and not yet said were put in front of its brain; guarded by this inbox. */
        private final List<Event> taken = new java.util.ArrayList<>();
        /** Whether this inbox is closed, after which it takes no report and the registry hands each one up; guarded by this inbox. */
        private boolean closed;

        private final String leadId;

        private Inbox(String leadId) {
            this.leadId = leadId;
            inboxes.put(leadId, this);
            this.unsubscribe = subscribe(event -> {
                if (leadId.equals(event.leadId()) && event.background() && "started".equals(event.kind())) {
                    expect(event.planId());
                }
            });
        }

        /** Counts this hire as out, unless its report has already come. */
        private synchronized void expect(String planId) {
            if (!reported.contains(planId)) {
                out.add(planId);
            }
        }

        /**
         * Takes the report of one of this lead's hires, the one way a report enters an inbox; false once the inbox is closed, when the caller
         * hands the report up instead, so a report arriving while the inbox closes is neither queued for nobody nor told to nobody.
         */
        synchronized boolean offer(Event finished) {
            if (closed) {
                return false;
            }
            reported.add(finished.planId());
            out.remove(finished.planId());
            reports.add(finished);
            return true;
        }

        /** Says these reports were put in front of the lead's brain, which answered them: closing the inbox no longer hands them up. */
        public synchronized void delivered(List<Event> shown) {
            taken.removeAll(shown);
            // C1b A1: the lead has read them, so their hires leave the list
            shown.forEach(report -> HireRegistry.this.unread.remove(report.planId()));
        }

        /** Whether this inbox holds the report of this hire unread: taken in and not yet said to be in front of the lead's brain. */
        synchronized boolean holds(String planId) {
            return !closed && (reports.stream().anyMatch(report -> report.planId().equals(planId)) || taken.stream().anyMatch(report -> report.planId().equals(planId)));
        }

        /** Whether a report has come that the lead's brain has not been shown and answered, taken or still waiting. */
        public synchronized boolean hasUndelivered() {
            return !taken.isEmpty() || !reports.isEmpty();
        }

        /** How many of this lead's background hires have started and not yet reported. */
        public int outstanding() {
            return out.size();
        }

        /** The reports that have come, waiting up to this long for the first when none has; empty when none came in that time. */
        public List<Event> await(long millis) throws InterruptedException {
            Event first = reports.poll(millis, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (first == null) {
                return List.of();
            }
            List<Event> all = new java.util.ArrayList<>();
            all.add(first);
            reports.drainTo(all);
            synchronized (this) {
                taken.addAll(all);
            }
            return all;
        }

        /**
         * The reports that have come, waiting in slices of this length for as long as a hire of this lead is out and {@code running} says one still
         * runs. A lead's own ceiling is no bound on a hire below it, which has its own, so a single wait of the lead's length ended the lead while
         * a hire was still working. Empty only when nothing is out, or when the count says one is out and nothing runs, so a count that cannot
         * fall does not hold the lead.
         */
        public List<Event> awaitWhileOut(long sliceMillis, java.util.function.BooleanSupplier running) throws InterruptedException {
            while (outstanding() > 0 || !isEmpty()) {
                List<Event> got = await(sliceMillis);
                if (!got.isEmpty()) {
                    return got;
                }
                if (!running.getAsBoolean()) {
                    return got;
                }
            }
            return List.of();
        }

        /** Whether no report is waiting to be read. */
        public boolean isEmpty() {
            return reports.isEmpty();
        }

        /** The questions put to this lead while its team was asked (Phase 1b H4), in the order asked, until its run gives each a turn. */
        private final java.util.concurrent.ConcurrentLinkedQueue<Question> questions = new java.util.concurrent.ConcurrentLinkedQueue<>();

        /** Whether the lead's run is between its turns waiting for its hires right now, when a question is answered at once; guarded by this inbox. */
        private boolean pausing;

        /** The lead's run says it is pausing between turns to wait for its hires, or that the pause is over (Phase 1b H4). */
        public synchronized void pausing(boolean now) {
            pausing = now;
        }

        /**
         * Puts a question to this lead and says what becomes of it, decided under this inbox's lock so the answer and the lead's state cannot
         * disagree (Phase 1b H4): answered now when the lead is pausing, at its next pause when it is inside a turn, refused once it has ended.
         */
        synchronized Delivery ask(Question question) {
            if (closed) {
                return Delivery.REFUSED;
            }
            questions.add(question);
            return pausing ? Delivery.NOW : Delivery.AT_NEXT_PAUSE;
        }

        /** The oldest question put to this lead and not yet given a turn; none when there is none. */
        public Optional<Question> takeQuestion() {
            return Optional.ofNullable(questions.poll());
        }

        /** Whether a question waits for this lead's turn. */
        public boolean hasQuestion() {
            return !questions.isEmpty();
        }

        /**
         * Closes this inbox and hands up every report the lead's brain was not shown and did not answer, whatever way the lead's run ended (its
         * brain died, a ceiling stopped it, a report came after its last turn): they are held until the lead ends and then go to its chat
         * (28h-C27-18). A report that arrives after this takes the same way, since a closed inbox refuses it.
         */
        @Override
        public void close() {
            List<Event> unread;
            synchronized (this) {
                closed = true;
                unread = new java.util.ArrayList<>(taken);
                taken.clear();
                reports.drainTo(unread);
            }
            inboxes.remove(leadId, this);
            // C1b A1: a report this inbox held goes up with the lead's end, so its hire is no longer listed as unread here
            HireRegistry.this.unread.values().removeIf(hire -> hire.leadId.equals(leadId));
            // a question its run never gave a turn has no answer coming: whoever waits for it is told so at once
            for (Question unasked = questions.poll(); unasked != null; unasked = questions.poll()) {
                unasked.ended = true;
                unasked.answer.complete(null);
            }
            unsubscribe.run();
            if (!heldForItsLead(leadId, unread)) {
                unread.forEach(HireRegistry.this::retell);
            }
        }
    }

    /** The hires that have ended whose report waits unread in their lead's inbox, by plan id (C1b A1): listed on the card until the lead read it. */
    private final java.util.Map<String, Running> unread = new ConcurrentHashMap<>();

    /** The inbox each lead's run reads its hires' reports from right now, by the lead's plan id. */
    private final java.util.Map<String, Inbox> inboxes = new ConcurrentHashMap<>();

    /** Opens the inbox of this lead, which must be opened before the lead's brain can start a hire, so that no report is missed. */
    public Inbox inboxFor(String leadId) {
        return new Inbox(leadId);
    }

    private void tell(Event event) {
        for (java.util.function.Consumer<Event> subscriber : subscribers) {
            tellOne(subscriber, event);
        }
    }

    /**
     * Tells one listener (28h-bugfixes 2b_0 S3, candidate (ii) of open list #18): a listener that throws is logged and the next one is still
     * told, so the chat that takes the reports hears every hire whatever another listener did, and the hire whose event it was does not fail.
     */
    private static void tellOne(java.util.function.Consumer<Event> subscriber, Event event) {
        try {
            subscriber.accept(event);
        } catch (RuntimeException failed) {
            java.util.logging.Logger.getLogger(HireRegistry.class.getName()).log(java.util.logging.Level.WARNING,
                "a listener of the hires failed on the " + event.kind() + " of " + event.planId() + "; the others are still told", failed);
        }
    }

    /**
     * Keeps what the person or the lead decided about the result of this plan's hire, and tells the listeners with an event of kind
     * {@code judged}. Called by the chat when the person answers the proposal of a result, and by the hire tool when a lead issues a hire
     * that fixes one. The latest act wins: a second judgement of the same plan replaces the first.
     *
     * @param planId    the engine plan id of the hire that was judged
     * @param judgement what was decided
     */
    public void judge(String planId, Judgement judgement) {
        judgements.put(planId, judgement);
        tell(new Event("judged", planId, "", "", "", issuedBy.getOrDefault(planId, ""), null));
    }

    /** What was last decided about each plan's hire result, by engine plan id. */
    private final java.util.Map<String, Judgement> judgements = new ConcurrentHashMap<>();

    /**
     * What was last decided about the result of this plan's hire; none when nobody judged it. Read by the card of the hire, by the hire
     * tool when it builds an answer, and by the hire tool again to see whether a fix was already noted.
     *
     * @param planId the engine plan id of the hire
     */
    public Optional<Judgement> judgementOf(String planId) {
        return planId == null ? Optional.empty() : Optional.ofNullable(judgements.get(planId));
    }

    /**
     * Whether {@code caller} answers for the plan a hire entered, now that the hire has ended (28hb-122): the caller is a chat, the plan's owner
     * is a hire's plan id that no running hire has, and that hire's chain of hirers ends at this chat. The plan a stopped pm entered was listed
     * to its chat as that chat's next step, and no call could move it. A plan whose owner still runs is never answered for by anyone else.
     *
     * @param caller the session id of the call
     * @param owner  the recorded owner of the plan
     */
    public boolean answersForEndedHire(String caller, String owner) {
        if (caller == null || caller.isEmpty() || owner == null || !owner.startsWith("plan-") || isRunningPlan(owner) || !isRoot(caller)) {
            return false;
        }
        return rootOf(owner).equals(rootOf(caller));
    }

    /**
     * The id at the top of the chain of hires that led to this caller: when the caller is itself a hire's plan id the chain goes on to whoever
     * issued that hire, and it ends at an id no hire has, which for a hire that traces back to the person's chat is that chat's session id.
     */
    public String rootOf(String callerId) {
        String current = callerId == null ? "" : callerId;
        for (int steps = 0; steps < 16; steps++) {
            String above = issuedBy.get(current);
            if (above == null || above.isEmpty()) {
                break;
            }
            current = above;
        }
        return current;
    }

    /** The keys principal brains present to the engine as the caller of their tool calls, each of which speaks for one chat session. */
    private final Set<String> speakingKeys = ConcurrentHashMap.newKeySet();

    /**
     * Records that the key a principal brain presents on its tool calls speaks for this chat session, so a hire that brain starts traces back to
     * the chat whose person it works for. The brain's key is not the chat's own id, and the first live run with Cursor showed that a registry
     * which knew only the chat's id found no chat for any hire.
     *
     * @param callerKey the key the brain presents to the engine on every tool call
     * @param sessionId the chat session it speaks for
     */
    public void speaksFor(String callerKey, String sessionId) {
        if (callerKey != null && !callerKey.isEmpty() && sessionId != null && !sessionId.isEmpty()) {
            issuedBy.put(callerKey, sessionId);
            speakingKeys.add(callerKey);
            keyOfSession.put(sessionId, callerKey);
        }
    }

    /** The latest key spoken for each id passed to {@link #speaksFor} as the session: for a chat, the key its brain presents now. */
    private final ConcurrentHashMap<String, String> keyOfSession = new ConcurrentHashMap<>();

    /**
     * The key the brain of the chat at the root of this caller's chain presents, which is the key the chat's mode is held under: the key
     * remembered for {@link #rootOf} of the caller, or the caller's own id when none is remembered (a caller that traces to no chat's brain).
     *
     * @param callerId the id the call came under
     */
    public String principalKeyOf(String callerId) {
        return keyOfSession.getOrDefault(rootOf(callerId), callerId);
    }

    /**
     * Records that the hire with this plan id was started by the brain of this chat session, because the chat saw its own brain's hire call
     * come back with that plan id (D57 (l)). {@link #speaksFor} learns a chat's brain from the key the brain presents on its tool calls; a brain
     * whose calls reached the engine under another caller id left its hires traced to a caller no chat had registered, so neither their
     * reports nor the end of their cards reached the chat (seen live 2026-11-16, three hires in a row). Learning it from the call itself does
     * not depend on any header.
     *
     * @param planId    the plan id the brain's hire call answered with
     * @param sessionId the chat session whose brain made the call
     * @return the hire's finished event, addressed to this chat, when the hire had already ended and its report was held for the caller the
     *         engine saw: the chat takes it now, since nothing else will
     */
    public Optional<Event> startedFrom(String planId, String sessionId) {
        if (planId == null || planId.isEmpty() || sessionId == null || sessionId.isEmpty()) {
            return Optional.empty();
        }
        // Under the routing lock, so a report is either already kept when this looks, or is routed to this chat afterwards.
        synchronized (routing) {
            String before = issuedBy.put(planId, sessionId);
            if (before == null || before.equals(sessionId)) {
                return Optional.empty();
            }
            List<Event> held = waiting.get(rootOf(before));
            if (held == null) {
                return Optional.empty();
            }
            for (Event kept : held) {
                if (kept.planId().equals(planId) && held.remove(kept)) {
                    return Optional.of(new Event(kept.kind(), kept.planId(), kept.name(), kept.seat(), kept.brief(), sessionId, kept.answer(),
                        kept.background()));
                }
            }
            return Optional.empty();
        }
    }

    /**
     * Records that the hire with this plan id was started by the brain of the hired lead whose plan this is, because the lead saw its own brain's
     * hire call come back with that plan id (28h Stage 27, finding 28h-C27-1). A hired lead's brain does not reliably present the lead's plan id
     * as its caller, so the engine saw its hire calls under another id and the lead's inbox, which counts the hires issued under the lead's own
     * id, never knew a hire was out: the lead ended with it running. The hire is then told to the registry's subscribers as started under the
     * lead, or, when it had already ended, its held report is told as ended under the lead.
     *
     * @param planId the plan id the lead's brain's hire call answered with
     * @param leadId the plan id of the hired lead whose brain made the call
     */
    public void startedBy(String planId, String leadId) {
        if (planId == null || planId.isEmpty() || leadId == null || leadId.isEmpty()) {
            return;
        }
        Event toTell = null;
        // Under the same lock as the routing in record(), so a report is either already kept when this looks, or is routed to the lead afterwards.
        synchronized (routing) {
            String before = issuedBy.put(planId, leadId);
            if (leadId.equals(before)) {
                return;
            }
            for (Running hire : running) {
                if (planId.equals(hire.planId)) {
                    hire.leadId = leadId;
                    toTell = new Event("started", planId, hire.name, hire.seat, hire.brief, leadId, null, hire.background);
                }
            }
            List<Event> held = toTell != null || before == null ? null : waiting.get(rootOf(before));
            for (Event kept : held == null ? List.<Event>of() : held) {
                if (kept.planId().equals(planId) && held.remove(kept)) {
                    // Telling is not giving: only an offer puts a report in front of the lead's brain, and without one the report of a hire that
                    // ended before the lead learned it was its own was lost.
                    toTell = new Event(kept.kind(), kept.planId(), kept.name(), kept.seat(), kept.brief(), leadId, kept.answer(), kept.background());
                    route(inboxes.get(leadId), toTell);
                    break;
                }
            }
            // Closed and its report not yet kept: it is counted as out, so the lead waits for the report record() is about to bring.
            Inbox inbox = inboxes.get(leadId);
            if (toTell == null && inbox != null && backgroundPlans.contains(planId)) {
                inbox.expect(planId);
            }
        }
        if (toTell != null) {
            tell(toTell);
        }
    }

    /** Held while a report is routed and while a lead takes a hire over, so neither can miss the other. */
    private final Object routing = new Object();

    /**
     * Puts a background hire's report where it will be read: in front of its lead's brain when the lead's inbox takes it, else held on the
     * lead's own record while it runs, else kept for its chat.
     */
    private void route(Inbox inbox, Event ended) {
        if ((inbox == null || !inbox.offer(ended)) && !heldForItsLead(ended.leadId(), List.of(ended)) && !takenAbove(ended)) {
            keepForItsChat(ended);
        }
    }

    /**
     * The nearest hire that still runs at or above this caller in the chain of hires, by its plan id; none when no hire there runs, so only the
     * chat is above.
     */
    public Optional<String> runningLeadAtOrAbove(String callerId) {
        String current = callerId == null ? "" : callerId;
        for (int steps = 0; steps < 16 && !current.isEmpty(); steps++) {
            if (isLiveLead(current)) {
                return Optional.of(current);
            }
            current = issuedBy.getOrDefault(current, "");
        }
        return Optional.empty();
    }

    /**
     * Gives a report whose lead has ended to the nearest lead above it that still runs (D55), with who hired it written on it: in front of that
     * lead's brain when its inbox takes it, else held on its record until it ends. False when no lead above runs, so it goes to the chat.
     */
    private boolean takenAbove(Event report) {
        Optional<String> above = runningLeadAtOrAbove(issuedBy.getOrDefault(report.leadId(), ""));
        if (above.isEmpty()) {
            return false;
        }
        com.fasterxml.jackson.databind.JsonNode answer = report.answer();
        if (answer instanceof com.fasterxml.jackson.databind.node.ObjectNode told && !told.has("orphanOf")) {
            answer = told.deepCopy().put("orphanOf", labelOf(report.leadId()));
        }
        Event passed = new Event(report.kind(), report.planId(), report.name(), report.seat(), report.brief(), above.get(), answer,
            report.background());
        Inbox inbox = inboxes.get(above.get());
        return inbox != null && inbox.offer(passed) || heldForItsLead(above.get(), List.of(passed));
    }

    /** Whether this plan is the account's own or was issued under it, directly or through other hires (28h z120). */
    public boolean isOfAccount(String planId, String accountPlan) {
        String at = planId;
        for (int depth = 0; at != null && !at.isEmpty() && depth < 32; depth++) {
            if (at.equals(accountPlan)) {
                return true;
            }
            at = issuedBy.get(at);
        }
        return false;
    }

    /**
     * The plan ids of the running hires that have one and are not in the given lead's tree, so a lead's take-back leaves the files that
     * hires of another lead wrote alone (row 28hb-60).
     */
    public List<String> runningOutside(String leadPlan) {
        return running.stream()
            .map(hire -> hire.planId)
            .filter(planId -> !planId.isEmpty() && !isOfAccount(planId, leadPlan))
            .toList();
    }

    /** Whether this caller is a principal brain's own key, so a hire it issued has no lead above it but the chat. */
    public boolean isRoot(String callerId) {
        return callerId != null && speakingKeys.contains(callerId);
    }

    /**
     * Whether the report of a hire this caller starts comes back to it as a new turn (28h z62): when the caller is a principal brain of the jawata chat, or
     * a hire that traces back to one. Such a caller has nothing to wait for and ends its turn; any other caller is its own principal, nothing pushes the
     * report into its turn, and it collects it with {@code hire_wait}.
     */
    public boolean reportComesAsTurn(String callerId) {
        String current = callerId == null ? "" : callerId;
        for (int steps = 0; steps < 16 && !current.isEmpty(); steps++) {
            if (speakingKeys.contains(current)) {
                return true;
            }
            current = issuedBy.getOrDefault(current, "");
        }
        return false;
    }

    /** {@link #reportComesAsTurn} for the hire of this plan, by whoever issued it; false for a plan this engine knows no issuer of. */
    public boolean reportComesAsTurnForPlan(String planId) {
        return reportComesAsTurn(issuedBy.getOrDefault(planId, ""));
    }

    /** What the current thread asked to be told when the hire it is about to run opens its plan: the plan id and the hire's first name. */
    private final java.util.Map<Thread, java.util.function.BiConsumer<String, String>> planListeners = new ConcurrentHashMap<>();

    /**
     * Asks to be told, once, which plan id and first name the hire this thread runs next is given when its plan opens (Stage 24, M7): a call
     * that starts a hire on an engine thread answers the caller with that identity before the brain runs.
     */
    public void whenPlanOpened(java.util.function.BiConsumer<String, String> listener) {
        planListeners.put(Thread.currentThread(), listener);
    }

    /** Drops what the current thread asked in {@link #whenPlanOpened}, once its hire has ended. */
    public void forgetPlanListener() {
        planListeners.remove(Thread.currentThread());
    }

    /** Records the plan id of the hire running on the current thread, once its plan is open; a thread running no hire is ignored. */
    public void planOpened(String planId) {
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread()) {
                hire.planId = planId;
                hire.lastActivityMs = System.currentTimeMillis();
                issuedBy.put(planId, hire.leadId);
                labels.put(planId, labelOfHire(hire));
                java.util.function.BiConsumer<String, String> told = planListeners.get(hire.thread);
                if (told != null) {
                    told.accept(planId, hire.name);
                }
                if (hire.background) {
                    backgroundPlans.add(planId);
                }
                tell(new Event("started", planId, hire.name, hire.seat, hire.brief, hire.leadId, null, hire.background));
            }
        }
    }

    /** How a hire reads in a label, a refusal or a list: first name, a dot and seat; the seat alone for a hire that has no name (28hb-227). */
    private String labelOfHire(Running hire) {
        return hire.name.isEmpty() ? hire.seat : hire.name + " · " + hire.seat;
    }

    /**
     * Runs {@code work} as a hire of its own of {@code seat} under the hire of plan {@code leadPlan}, on a thread of its own, and waits for its
     * answer (28hb-136). A hire is known by its thread: work done on the thread of a hire that is still registered, as the observer is while
     * its worker's report is built, would open its plan as that hire's and show under that hire's name. Its own thread gives it its own card,
     * "first name · seat", under the hire it serves.
     *
     * @param task what its card says it does
     * @throws InterruptedException when the waiting thread is interrupted; the hire's own thread is interrupted with it
     */
    public <T> T asOwnHire(String seat, String brief, String task, String leadPlan, java.util.function.Function<Registration, T> work)
        throws InterruptedException {
        AtomicReference<T> answer = new AtomicReference<>();
        AtomicReference<RuntimeException> failed = new AtomicReference<>();
        Thread own = new Thread(() -> {
            try (Registration registered = begin(seat, brief, task, leadPlan, Optional.empty())) {
                answer.set(work.apply(registered));
            } catch (RuntimeException e) {
                failed.set(e);
            }
        }, "jawata-hire-" + seat);
        own.setDaemon(true);
        own.start();
        try {
            own.join();
        } catch (InterruptedException e) {
            own.interrupt();
            throw e;
        }
        if (failed.get() != null) {
            throw failed.get();
        }
        return answer.get();
    }

    /** The plan id of the running hire of this seat for this brief; none when no such hire is running or its plan is not open yet. */
    public Optional<String> planOf(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief)) && !hire.planId.isEmpty()) {
                return Optional.of(hire.planId);
            }
        }
        return Optional.empty();
    }

    /**
     * The plan id of the running hire that issued the running hire of this seat for this brief: the caller of a hire is the hired lead whose own
     * session id is that lead's plan id, so the lead is the running hire whose plan id equals the caller's id. None when the issuer is no running
     * hire, as for a hire the principal itself issued.
     */
    public Optional<String> leadPlanOf(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief)) && !hire.leadId.isEmpty()) {
                for (Running lead : running) {
                    if (lead != hire && hire.leadId.equals(lead.planId)) {
                        return Optional.of(lead.planId);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private synchronized Optional<String> claim(Running claimant, java.util.Collection<String> packages) {
        java.util.Set<String> wanted = new java.util.LinkedHashSet<>();
        for (String name : packages) {
            if (name != null && !name.isBlank()) {
                wanted.add(name.strip());
            }
        }
        for (Running holder : running) {
            if (holder == claimant || holder.claims.isEmpty() || isAncestorOf(holder, claimant) || isAncestorOf(claimant, holder)) {
                continue;
            }
            for (String held : holder.claims) {
                for (String asked : wanted) {
                    // 28h Stage 28 item 10 rule 5: claims are paths; the same file, or a folder over a file, overlaps
                    String heldForm = org.jawata.mcp.access.CallPlaces.comparable(held);
                    String askedForm = org.jawata.mcp.access.CallPlaces.comparable(asked);
                    if (heldForm.equals(askedForm) || heldForm.startsWith(askedForm + "/") || askedForm.startsWith(heldForm + "/")) {
                        return Optional.of("claim " + asked + " overlaps " + held + ", which is held by " + labelOfHire(holder)
                            + (holder.planId.isEmpty() ? "" : " (hire " + holder.planId + ")") + " since "
                            + java.time.LocalTime.ofInstant(java.time.Instant.ofEpochMilli(holder.claimedAtMs), java.time.ZoneId.systemDefault())
                                .truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
                            // the two ids the admission compared, so a lead's hire that was not recognised as below its lead shows whether they differ
                            + "; this claim was issued by " + (claimant.leadId.isEmpty() ? "nobody (no issuer id)" : claimant.leadId)
                            + ", and the admission needs that to be the holder's plan id");
                    }
                }
            }
        }
        claimant.claims = java.util.Set.copyOf(wanted);
        claimant.claimedAtMs = System.currentTimeMillis();
        claimWatchers.forEach(Runnable::run);
        return Optional.empty();
    }

    /** A file or folder a running hire holds, in the form paths are compared in, and its holder as first name, seat and plan id (28hb-85). */
    public record Held(String path, String holder) {
    }

    /** Who is told when the files running hires hold change. */
    private final List<Runnable> claimWatchers = new CopyOnWriteArrayList<>();

    /** Runs {@code watcher} each time a running hire takes, widens or gives up a claim (28hb-85), and answers what ends that. */
    public Runnable watchClaims(Runnable watcher) {
        claimWatchers.add(watcher);
        return () -> claimWatchers.remove(watcher);
    }

    /**
     * Every file and folder a running hire holds right now (28hb-85): what a principal that changes code itself leaves alone until that hire
     * has reported. A sprint claim is no path and is not listed.
     */
    public List<Held> heldByRunningHires() {
        List<Held> held = new java.util.ArrayList<>();
        for (Running hire : running) {
            for (String claimed : hire.claims) {
                if (!claimed.startsWith("sprint:")) {
                    held.add(new Held(org.jawata.mcp.access.CallPlaces.comparable(claimed), labelOfHire(hire) + (hire.planId.isEmpty() ? "" : " (hire " + hire.planId + ")")));
                }
            }
        }
        return held;
    }

    /**
     * Why a principal's own write of these files is refused (28hb-85): one of them lies in what a running hire holds, and two writers of one
     * file undo each other's work. None when no running hire holds any of them.
     */
    public Optional<String> heldRefusal(java.util.Collection<java.nio.file.Path> files) {
        List<Held> held = heldByRunningHires();
        for (java.nio.file.Path file : files) {
            String path = org.jawata.mcp.access.CallPlaces.comparable(file.toString());
            for (Held claim : held) {
                if (path.equals(claim.path()) || path.startsWith(claim.path() + "/")) {
                    return Optional.of(path + " is held by " + claim.holder() + ", which is still running: wait for its report, or stop it, "
                        + "before you change the file");
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The files and folders the running hire with this plan id holds (28h-bugfixes H27 (b)): a hired brain's own call of its compile check
     * counts only the errors inside them. Empty when no hire with this plan id runs, or it claimed nothing.
     */
    public java.util.Set<String> claimsOf(String planId) {
        for (Running hire : running) {
            if (planId != null && !planId.isEmpty() && planId.equals(hire.planId)) {
                return hire.claims;
            }
        }
        return java.util.Set.of();
    }

    /**
     * What the continuation of a seat's session is kept under for this caller (28h-bugfixes H24, his decision 2026-12-05: leads reuse their hires):
     * a principal's own id, and for a running hire its principal followed by the seats from the top down to it, such as {@code main>pm}. A lead
     * hired again under its earlier name gets a new plan id each time; keyed by that id, its own hires never continued and came with new names
     * each time (seen 2026-12-04 with the pm's chief engineers and developers). Keyed by the chain, they continue as main's hires do.
     */
    public String continuationKey(String callerId) {
        if (callerId == null || callerId.isEmpty()) {
            return "";
        }
        java.util.LinkedList<String> seats = new java.util.LinkedList<>();
        String at = callerId;
        for (int steps = 0; steps < 16 && !at.isEmpty(); steps++) {
            Running hire = null;
            for (Running candidate : running) {
                if (at.equals(candidate.planId)) {
                    hire = candidate;
                }
            }
            if (hire == null) {
                break;
            }
            seats.addFirst(hire.seat);
            at = hire.leadId;
        }
        // only a chain that reaches a principal is shared: a hire nobody issued keeps its own id, so unrelated hires never share a session
        return seats.isEmpty() || at.isEmpty() ? callerId : at + ">" + String.join(">", seats);
    }

    /**
     * The running hire outside this plan's chain that claims this file (28h-bugfixes H13 (b), F28): a file the tree shows changed and no call
     * recorded is committed with the plan, except one another running hire holds, which stays in that hire's lane. A hire issued under the plan,
     * and a lead above it, are in its chain and never count. None when nobody else holds the file.
     *
     * @param file        the absolute path of the file
     * @param accountPlan the plan whose commit asks
     * @return the holder as first name, seat and plan id
     */
    public Optional<String> claimantOutside(java.nio.file.Path file, String accountPlan) {
        String path = org.jawata.mcp.access.CallPlaces.comparable(file.toString());
        for (Running holder : running) {
            if (holder.planId.isEmpty() || isOfAccount(holder.planId, accountPlan) || isOfAccount(accountPlan, holder.planId)) {
                continue;
            }
            for (String claimed : holder.claims) {
                String held = org.jawata.mcp.access.CallPlaces.comparable(claimed);
                if (path.equals(held) || path.startsWith(held + "/")) {
                    return Optional.of(labelOfHire(holder) + " (hire " + holder.planId + ")");
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Why a write of these files by the caller is refused (28h-bugfixes H27 (d), his design of 2026-12-05): a hire that claimed files writes
     * only inside them, and asks its lead to widen the claim for anything else. None for a caller that is no running hire or claimed no file.
     *
     * @param callerId the caller id of the call that writes, which for a hired brain is its plan id
     * @param files    the absolute paths of the files the write changes
     */
    public Optional<String> writeRefusal(String callerId, java.util.Collection<java.nio.file.Path> files) {
        java.util.List<String> held = claimsOf(callerId).stream().filter(claim -> !claim.startsWith("sprint:")).toList();
        if (held.isEmpty()) {
            return Optional.empty();
        }
        java.util.List<String> heldForms = held.stream().map(org.jawata.mcp.access.CallPlaces::comparable).toList();
        for (java.nio.file.Path file : files) {
            String path = org.jawata.mcp.access.CallPlaces.comparable(file.toString());
            if (heldForms.stream().noneMatch(claim -> path.equals(claim) || path.startsWith(claim + "/"))) {
                return Optional.of(path + " is outside the files this hire claimed (" + String.join(", ", held) + "). Ask your lead to widen "
                    + "your claim with team(action=\"widen\", hireId=\"" + callerId + "\", claims=[...]); it can do so only while no other "
                    + "running hire holds that file");
            }
        }
        return Optional.empty();
    }

    /**
     * Widens the claim of a running hire by these files (28h-bugfixes H27 (d)): only the hire's lead, or a hire or principal above it, may,
     * and only while no other running hire holds them, which the same admission as a new claim refuses naming the holder.
     *
     * @param callerId the caller asking, which must be above the hire
     * @param planId   the plan id of the hire whose claim grows
     * @param files    the absolute paths of the files or folders added
     * @return the refusal, or empty when the claim was widened
     */
    public Optional<String> widen(String callerId, String planId, java.util.Collection<String> files) {
        Running hire = null;
        for (Running candidate : running) {
            if (planId != null && !planId.isEmpty() && planId.equals(candidate.planId)) {
                hire = candidate;
            }
        }
        if (hire == null) {
            return Optional.of("no running hire has the plan id " + planId);
        }
        boolean above = false;
        String issuer = hire.leadId;
        for (int steps = 0; steps < 16 && !issuer.isEmpty() && !above; steps++) {
            above = issuer.equals(callerId);
            issuer = issuedBy.getOrDefault(issuer, "");
        }
        if (!above) {
            return Optional.of("only the lead of hire " + planId + " (" + (hire.leadId.isEmpty() ? "nobody" : hire.leadId)
                + ") or one above it widens its claim");
        }
        java.util.Set<String> wider = new java.util.LinkedHashSet<>(hire.claims);
        wider.addAll(files);
        return claim(hire, wider);
    }

    /** Whether the hire {@code maybe} is above {@code hire} in the chain of hires that issued it: an ancestor's claim admits what its hires claim. */
    private boolean isAncestorOf(Running maybe, Running hire) {
        String above = hire.leadId;
        for (int steps = 0; steps < 16 && !above.isEmpty(); steps++) {
            if (above.equals(maybe.planId)) {
                return true;
            }
            above = issuedBy.getOrDefault(above, "");
        }
        return false;
    }

    /**
     * Stops the running hire with this plan id and every running hire below it in the chain of hires that issued them (Stage 24, M14, ND3): what
     * a person stopping a lead means is that nothing under it goes on spending. Answers each stopped hire as first name and seat, so the answer
     * can say who was stopped.
     * @param byHirer TODO
     */
    public List<String> stopTree(String planId, String byHirer) {
        StoppedAll stoppedTree = stopHiresOfTree(planId, byHirer);
        // 28hb-160: the processes the stopped hires started through the shell carry their plan's mark and outlive the stop unless ended here, as
        // stop-all ends them.
        endProcessesOf(stoppedTree.plans());
        return stoppedTree.names();
    }

    /** The locked half of {@link #stopTree}: stops the hires and answers their names and their non-empty plan ids. */
    private synchronized StoppedAll stopHiresOfTree(String planId, String byHirer) {
        List<String> stoppedNames = new java.util.ArrayList<>();
        for (Running hire : running) {
            boolean below = false;
            String above = hire.leadId;
            for (int steps = 0; steps < 16 && !above.isEmpty() && !below; steps++) {
                below = above.equals(planId);
                above = issuedBy.getOrDefault(above, "");
            }
            if (hire.planId.equals(planId) || below) {
                stop(byHirer, stoppedNames, hire);
            }
        }
        return new StoppedAll(stoppedNames, plansUnder(planId), 0);
    }

    private void stop(String byHirer, List<String> stoppedNames, Running hire) {
        hire.stoppedByHirer = byHirer;
        stopped.add(hire.thread);
        hire.onStop.forEach(Runnable::run);
        hire.thread.interrupt();
        stoppedNames.add(labelOfHire(hire));
    }

    /**
     * What a Stop stopped: each hire as first name and seat, every plan under the stopped root whose processes are to be ended, and how many
     * processes were ended (K3: the registry ends them, in {@link #endProcessesOf}, and the caller reads the count here).
     */
    public record StoppedAll(List<String> names, java.util.Set<String> plans, int processes) {
    }

    /**
     * Stops every running hire under this chat session, their hires included (28h-bugfixes 1a, M4), and ends every process of every plan the
     * session's hires have had, ended ones too. The answer carries how many processes it ended.
     */
    public StoppedAll stopAll(String sessionId) {
        StoppedAll stoppedHires = stopHiresUnder(sessionId);
        return new StoppedAll(stoppedHires.names(), stoppedHires.plans(), endProcessesOf(stoppedHires.plans()));
    }

    /** The locked half of {@link #stopAll}: stops the hires and answers their names and the plans under the session. */
    private synchronized StoppedAll stopHiresUnder(String sessionId) {
        List<String> names = new java.util.ArrayList<>();
        for (Running hire : running) {
            if (rootOf(hire.planId.isEmpty() ? hire.leadId : hire.planId).equals(sessionId)) {
                stop(null, names, hire);
            }
        }
        return new StoppedAll(names, plansUnder(sessionId), 0);
    }

    /**
     * The plan ids of {@code root} and of every hire issued under it, ended hires included: the one plan set every Stop ends processes for,
     * whether it stops one hire's tree (the root a plan id) or a whole chat (the root its session id).
     */
    private java.util.Set<String> plansUnder(String root) {
        java.util.Set<String> plans = new java.util.LinkedHashSet<>();
        for (String id : issuedBy.keySet()) {
            if (!speakingKeys.contains(id) && (id.equals(root) || issuedUnder(id, root))) {
                plans.add(id);
            }
        }
        return plans;
    }

    /** Whether the chain of hirers above {@code id} reaches {@code root}. */
    private boolean issuedUnder(String id, String root) {
        String above = issuedBy.getOrDefault(id, "");
        for (int steps = 0; steps < 16 && !above.isEmpty(); steps++) {
            if (above.equals(root)) {
                return true;
            }
            above = issuedBy.getOrDefault(above, "");
        }
        return false;
    }

    /**
     * Ends every process that carries one of these plans' mark and answers how many it ended: the processes a stopped hire started through the
     * shell outlive the stop unless ended here. Never called with the registry's monitor held: ending them looks up to 25 times 20 ms.
     */
    private int endProcessesOf(java.util.Set<String> plans) {
        return HireProcesses.endMarked(plans).size();
    }

    /**
     * Whether this caller may stop the hire with this plan id (28h z136): it issued that hire, or issued a hire above it. A hired lead's caller
     * id is its own plan id, so a lead stops the hires under it and never another lead's.
     */
    public boolean mayBeStoppedBy(String planId, String callerId) {
        String session = callerId != null && isRoot(callerId) ? issuedBy.get(callerId) : null;
        String above = issuedBy.get(planId);
        for (int steps = 0; steps < 16 && above != null; steps++) {
            if (above.equals(callerId) || (session != null && !session.isEmpty() && above.equals(session))) {
                return true;
            }
            above = above.isEmpty() ? null : issuedBy.get(above);
        }
        return false;
    }

    /** What each plan was, as first name and seat, kept so a report can say whose hire it was after that hire has ended. */
    private final java.util.Map<String, String> labels = new ConcurrentHashMap<>();

    /** The finished background hires no connection has taken the report of, by the chat session they trace back to, until one does. */
    private final java.util.Map<String, List<Event>> waiting = new ConcurrentHashMap<>();

    /**
     * Holds reports no brain of their lead will read on that lead's own record while it runs (28h-C27-18); once it has ended each is told again
     * and kept for its chat, whose principal receives it as the report of a hire whose lead has ended. Holding and ending take the registry's
     * lock, so a report is never held for a lead that has just ended: the answer is false then, and the caller passes the report on itself.
     *
     * @param leadId  the plan id of the lead
     * @param reports the reports that came for it
     * @return whether the reports are held (nothing to hold counts as held); false when the lead does not run
     */
    private synchronized boolean heldForItsLead(String leadId, List<Event> reports) {
        if (reports.isEmpty()) {
            return true;
        }
        for (Running hire : running) {
            if (leadId != null && !leadId.isEmpty() && leadId.equals(hire.planId) && !hire.closed) {
                hire.handedUp.addAll(reports);
                return true;
            }
        }
        return false;
    }

    /** Tells a report again for the chat above its ended lead, and keeps it until a connection takes it, as an orphaned report is kept. */
    private void retell(Event report) {
        if (takenAbove(report)) {
            return;
        }
        // 28h-bugfixes K22: this telling is the one the chat takes the report by, so the telling of its finish that record() still owes is dropped
        untoldFinish.remove(report.planId());
        keepForItsChat(report);
        tell(report);
    }

    /**
     * The plan ids of the background hires whose finish {@link #record} has routed and not yet told (28h-bugfixes K22). A lead that ends between
     * the routing and the telling hands the report up, and {@link #retell} tells it for the chat at once; the finish told after it would be a
     * second telling of the same report to the chat, so retell takes the plan off and record then tells nothing more.
     */
    private final Set<String> untoldFinish = ConcurrentHashMap.newKeySet();

    /** Tells the finish of a background hire to each subscriber while {@link #retell} has not told it for the chat (28h-bugfixes K22); the plan is off the list when this ends. */
    private void tellWhileOwed(Event ended) {
        try {
            for (java.util.function.Consumer<Event> subscriber : subscribers) {
                if (!untoldFinish.contains(ended.planId())) {
                    return;
                }
                tellOne(subscriber, ended);
            }
        } finally {
            untoldFinish.remove(ended.planId());
        }
    }

    /** The first name and seat of the hire with this plan id, running or ended; the id itself when it is no hire's. */
    public String labelOf(String planId) {
        return labels.getOrDefault(planId, planId);
    }

    /** Records that a connection has taken this report, so it is not handed over again. */
    public void markDelivered(Event event) {
        List<Event> held = waiting.get(rootOf(event.leadId()));
        if (held != null) {
            held.removeIf(kept -> kept.planId().equals(event.planId()));
        }
    }

    /**
     * Marks the report of the hire with this plan id as read (28h Stage 27, z30), for whichever chat it was kept for, so the chat does not hand
     * over a report a client already took with {@code hire_wait}. Answers whether it was still waiting to be read.
     *
     * <p>28h-bugfixes 2b_0 S3, candidate (i) of open list #18: only the chat the taker belongs to gives up its copy. Until then any caller
     * that asked {@code hire_wait} for a hire's id took the report from the chat it was kept for, which then never got it.</p>
     *
     * @param planId  the hire's plan id
     * @param takerId the caller id of whoever reads the report; its chain of hires ends at the chat whose kept copy this takes
     */
    public boolean takeReportOf(String planId, String takerId) {
        List<Event> held = waiting.get(rootOf(takerId));
        return held != null && held.removeIf(kept -> kept.planId().equals(planId));
    }

    /** The reports of finished background hires that trace back to this chat session and that no connection has taken, oldest first. */
    public List<Event> undeliveredFor(String sessionId) {
        return List.copyOf(waiting.getOrDefault(sessionId, new CopyOnWriteArrayList<>()));
    }

    /** How many hires are running now. */
    public int runningCount() {
        return running.size();
    }

    /** The threads whose next hire is started in the background; read once, when that hire is registered. */
    private final Set<Thread> backgroundNext = ConcurrentHashMap.newKeySet();

    /** The plan ids of the running hires that were started in the background, until their answers are kept. */
    private final Set<String> backgroundPlans = ConcurrentHashMap.newKeySet();

    /** Marks the hire the current thread registers next as started in the background (Stage 24, M7): its result comes back to its lead as a new turn. */
    public void nextHireIsBackground() {
        backgroundNext.add(Thread.currentThread());
    }

    /** The running hires this caller issued, each as "first name · seat", in the order they began: what is still out for a lead that has just had one report. */
    public List<String> runningNamesFor(String callerId) {
        List<String> names = new java.util.ArrayList<>();
        for (Running hire : running) {
            if (hire.leadId.equals(callerId) && !hire.leadId.isEmpty()) {
                names.add(labelOfHire(hire));
            }
        }
        return names;
    }

    /** The running hires this caller issued, each as "first name · seat (plan id)": what a lead that stopped hands to whoever hired it (28h z109). */
    public List<String> runningWithPlansFor(String callerId) {
        return runningHiresOf(callerId).stream().map(RunningHire::line).toList();
    }

    /** A running hire as its lead is told of it: the line a person reads, "first name · seat (plan id)", and the plan id as a value of its own. */
    public record RunningHire(String line, String planId) {
    }

    /**
     * Tells whoever hired the running hire of this plan that the hire was sent back to one step of the plan it entered for the second time
     * (28hb-13): the event's kind is "returned" and its answer is where the plan stands, the count of returns with it. Nothing is told when no
     * hire of that plan runs.
     */
    public void tellSentBackAgain(String planId, java.util.Map<String, Object> standing) {
        for (Running hire : running) {
            if (!planId.isEmpty() && planId.equals(hire.planId)) {
                tell(new Event("returned", hire.planId, hire.name, hire.seat, hire.brief, hire.leadId,
                    new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(standing), hire.background));
                return;
            }
        }
    }

    /**
     * The running hires this caller issued, in the order they began, each with its plan id beside its line (28hb-69): whoever needs the plan id,
     * to ask for the hire's facts, takes it from here and does not read it back out of the line.
     */
    public List<RunningHire> runningHiresOf(String callerId) {
        List<RunningHire> listed = new java.util.ArrayList<>();
        for (Running hire : running) {
            if (hire.leadId.equals(callerId) && !hire.leadId.isEmpty()) {
                listed.add(new RunningHire(labelOfHire(hire) + " (" + hire.planId + ")", hire.planId));
            }
        }
        return listed;
    }

    /**
     * Whether this plan id is the plan of a hire that is running right now (Stage 24, M11): a step of such a plan is waiting because a hire is
     * working on it, which is the normal state while a lead has hires out, and not a step that has been left behind.
     */
    public boolean isRunningPlan(String planId) {
        for (Running hire : running) {
            if (!planId.isEmpty() && planId.equals(hire.planId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether this plan is the plan of a hire that runs and has not ended its work (Phase 1b H1): only such a hire reads an inbox, takes reports
     * held for it and is a lead a report climbs to. A hire that closed its registration and awaits only its own report is
     * {@link #isRunningPlan running} and no live lead.
     */
    private boolean isLiveLead(String planId) {
        for (Running hire : running) {
            if (!planId.isEmpty() && planId.equals(hire.planId) && !hire.closed) {
                return true;
            }
        }
        return false;
    }

    /**
     * Lets go of the hire of the current thread that closed its registration with no report kept, after the engine has kept one for it that
     * says why (C1b A2: a hire that ends with no report gets an engine-made report), so its lead and its chat learn it ended and why.
     */
    public void releaseUnrecorded(String why) {
        List<Running> unkept = new java.util.ArrayList<>();
        synchronized (this) {
            for (Running hire : running) {
                if (hire.closed && !hire.reported && hire.thread == Thread.currentThread() && !hire.planId.isEmpty()) {
                    unkept.add(hire);
                }
            }
        }
        for (Running hire : unkept) {
            com.fasterxml.jackson.databind.node.ObjectNode made = ANSWER_JSON.createObjectNode().put("plan", hire.planId).put("name", hire.name)
                .put("cleanExit", false).put("answer", "").put("error", "no report was kept: " + why).put("madeBy", "engine");
            record(hire.seat, hire.brief, made);
        }
        running.removeIf(hire -> hire.closed && hire.thread == Thread.currentThread());
    }

    /** The first name of the running hire of this seat for this brief; none when no such hire is running. */
    public Optional<String> nameOf(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief))) {
                return hire.name.isEmpty() ? Optional.empty() : Optional.of(hire.name);
            }
        }
        return Optional.empty();
    }

    /** The plan of each lead that handed over (28hb-236, decision 15), by its plan id, with the plan id of the successor that holds it from then on. */
    private final java.util.Map<String, String> handedOver = new ConcurrentHashMap<>();

    /** The plan ids of the leads whose plan this lead holds since they handed it over (28hb-236, decision 15), oldest first. */
    public List<String> plansHeldBy(String successorPlan) {
        return handedOver.entrySet().stream().filter(held -> held.getValue().equals(successorPlan)).map(java.util.Map.Entry::getKey).sorted().toList();
    }

    /** A hire moved by a hand-over: how it reads, its plan id, and whether it had already ended (its report is then the one still to come to the successor). */
    public record MovedHire(String label, String planId, boolean ended) {
    }

    /** A report moved by a hand-over from the old lead's inbox to the successor's: the hire it came from as it reads, and its plan id. */
    public record MovedReport(String from, String planId) {
    }

    /**
     * What a hand-over did, or why it did nothing (28hb-236, decision 15).
     *
     * @param refusal the cause when the hand-over was refused, and then nothing moved; empty otherwise
     * @param hires   the running hires re-issued under the successor, in the order they began
     * @param reports the reports that waited undelivered in the old lead's inbox and now wait in the successor's, in the order they came
     * @param plan    the plan id of the old lead, which the successor holds from now on
     * @param steps   how many of the old lead's plan steps passed and how many it has, as the registry reads them; empty when it holds none
     * @param lastCheck how the old lead's last declared check came out, as the registry kept it; empty when none ran
     */
    public record HandOver(Optional<String> refusal, List<MovedHire> hires, List<MovedReport> reports, String plan, Optional<int[]> steps, Optional<String> lastCheck) {

        static HandOver refused(String cause) {
            return new HandOver(Optional.of(cause), List.of(), List.of(), "", Optional.empty(), Optional.empty());
        }
    }

    /** Whether the caller issued this hire or a hire above it, which is what lets a lead or a chat act for the hire. */
    private boolean isAboveHire(String callerId, Running hire) {
        String issuer = hire.leadId;
        for (int steps = 0; steps < 16 && !issuer.isEmpty(); steps++) {
            if (issuer.equals(callerId)) {
                return true;
            }
            issuer = issuedBy.getOrDefault(issuer, "");
        }
        return false;
    }

    /** The running hire with this plan id whose work has not ended, which is the only kind of hire a hand-over names; null when there is none. */
    private Running liveHireOfPlan(String planId) {
        for (Running hire : running) {
            if (!planId.isEmpty() && planId.equals(hire.planId) && !hire.closed) {
                return hire;
            }
        }
        return null;
    }

    /**
     * Hands a lead's running hires, their reports and its plan to a successor lead (28hb-236, decision 15), so that a lead at its context limit
     * can be replaced while its hires still run. Under the lock a report is routed under, so a report is either already in the old lead's inbox
     * and moves, or is routed to the successor afterwards. Refused, nothing moved, when the lead and its successor are the same hire, when the
     * lead is not a running lead of the caller, when the successor is not a running lead of the caller or is a lead of another seat.
     *
     * @param callerId      the caller handing over, which must be above both leads
     * @param oldPlan       the plan id of the lead being replaced
     * @param successorPlan the plan id of the lead that takes over
     */
    public HandOver handOver(String callerId, String oldPlan, String successorPlan) {
        if (oldPlan.equals(successorPlan)) {
            return HandOver.refused("the lead to replace and its successor are the same hire (" + oldPlan + "); name two leads of one seat");
        }
        synchronized (routing) {
            synchronized (this) {
                Running old = liveHireOfPlan(oldPlan);
                if (old == null) {
                    return HandOver.refused("no running hire has the plan id " + oldPlan + ", so it has nothing to hand over");
                }
                if (!isAboveHire(callerId, old)) {
                    return HandOver.refused("hire " + oldPlan + " is not a lead of the caller: only the lead of hire " + oldPlan + " ("
                        + (old.leadId.isEmpty() ? "nobody" : old.leadId) + ") or one above it hands it over");
                }
                Inbox oldInbox = inboxes.get(oldPlan);
                if (oldInbox == null) {
                    return HandOver.refused("hire " + oldPlan + " is no lead (it has no inbox), so it has no hires to hand over");
                }
                Running successor = liveHireOfPlan(successorPlan);
                if (successor == null) {
                    return HandOver.refused("the successor " + successorPlan + " has ended or never ran; a hand-over goes to a lead that still runs");
                }
                if (!old.seat.equals(successor.seat)) {
                    return HandOver.refused("the successor " + successorPlan + " is a lead of the seat " + successor.seat + " and hire " + oldPlan
                        + " one of the seat " + old.seat + "; a hand-over goes to a lead of the same seat");
                }
                Inbox successorInbox = inboxes.get(successorPlan);
                if (successorInbox == null) {
                    return HandOver.refused("the successor " + successorPlan + " is no lead (it has no inbox), so it cannot take hires over");
                }
                if (!isAboveHire(callerId, successor)) {
                    return HandOver.refused("the successor " + successorPlan + " is not a lead of the caller: only the lead of hire " + successorPlan
                        + " (" + (successor.leadId.isEmpty() ? "nobody" : successor.leadId) + ") or one above it takes a hand-over");
                }
                List<MovedHire> hires = new java.util.ArrayList<>();
                for (Running hire : running) {
                    if (hire != old && hire != successor && !hire.leadId.isEmpty() && hire.leadId.equals(oldPlan)) {
                        hire.leadId = successorPlan;
                        if (!hire.planId.isEmpty()) {
                            oldInbox.out.remove(hire.planId);
                            if (hire.background && !hire.reported) {
                                successorInbox.expect(hire.planId);
                            }
                        }
                        hires.add(new MovedHire(labelOfHire(hire), hire.planId, hire.closed));
                    }
                }
                // every hire the old lead issued, ended ones too, is the successor's from now on, so a report that comes later is routed to it
                issuedBy.replaceAll((planId, issuer) -> issuer.equals(oldPlan) ? successorPlan : issuer);
                List<Event> waitingReports = new java.util.ArrayList<>();
                synchronized (oldInbox) {
                    oldInbox.reports.drainTo(waitingReports);
                }
                List<MovedReport> reports = new java.util.ArrayList<>();
                for (Event waitingReport : waitingReports) {
                    Running unreadHire = unread.get(waitingReport.planId());
                    if (unreadHire != null) {
                        unreadHire.leadId = successorPlan;
                    }
                    route(successorInbox, new Event(waitingReport.kind(), waitingReport.planId(), waitingReport.name(), waitingReport.seat(),
                        waitingReport.brief(), successorPlan, waitingReport.answer(), waitingReport.background()));
                    reports.add(new MovedReport(waitingReport.label(), waitingReport.planId()));
                }
                handedOver.put(oldPlan, successorPlan);
                Optional<String> lastCheck = Optional.ofNullable(old.facts.lastCheck)
                    .map(check -> "check " + check.number() + " of " + check.of() + " (" + check.tool() + ") " + (check.passed() ? "passed" : "failed: " + check.why()));
                return new HandOver(Optional.empty(), List.copyOf(hires), List.copyOf(reports), oldPlan, stepsOf(oldPlan), lastCheck);
            }
        }
    }

    /**
     * The first name of the hire running on the current thread, which is the name the engine shows for it (28hb-236, decision 14); none when
     * this thread runs no hire or its hire carries no name, as an observer's does.
     */
    public Optional<String> nameOfThisThreadsHire() {
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread()) {
                return hire.name.isEmpty() ? Optional.empty() : Optional.of(hire.name);
            }
        }
        return Optional.empty();
    }

    /**
     * What the running hire of this seat for this brief works on, in the words of the agent that hired it (28h-bugfixes D4); none when no such
     * hire is running or it was registered without a task.
     */
    public Optional<String> taskOf(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief))) {
                return hire.task.isEmpty() ? Optional.empty() : Optional.of(hire.task);
            }
        }
        return Optional.empty();
    }

    /** The program the running hire of this seat for this brief runs on (28h-bugfixes); none when no such hire is running or none was said. */
    public Optional<String> brainOf(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief))) {
                return hire.brain.isEmpty() ? Optional.empty() : Optional.of(hire.brain);
            }
        }
        return Optional.empty();
    }

    /** The model asked of the running hire of this seat for this brief (28h-bugfixes); none when no such hire is running or none was named. */
    public Optional<String> modelOf(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief))) {
                return hire.model.isEmpty() ? Optional.empty() : Optional.of(hire.model);
            }
        }
        return Optional.empty();
    }

    /**
     * Why the newest finished project manager under this chat session failed or was stopped (28h-bugfixes 1a, M3); empty when it ended well or
     * the session has had none.
     */
    public synchronized Optional<String> failedManager(String sessionId) {
        com.fasterxml.jackson.databind.JsonNode newest = null;
        for (java.util.Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> kept : finished.entrySet()) {
            if (kept.getKey().startsWith("pm\u0000") && rootOf(kept.getValue().path("plan").asText("")).equals(sessionId)) {
                newest = kept.getValue();
            }
        }
        return Optional.ofNullable(newest).map(found -> HireOutcome.reasons(found)).filter(why -> !why.isEmpty()).map(why -> String.join("; ", why));
    }

    /** How many finished answers are kept. */
    static final int KEPT = 200;

    /**
     * What the hire tool answered for each hire it ran (Sprint 28h, S17): kept so the agent face can show a hire's outcome, tokens, cost and
     * changed files even when the hiring brain's stream does not carry the answer back. Cursor's agent reports the end of a tool call with
     * {@code {"success": true}} and nothing else, so a face that only reads the brain's echo shows every hire it ran as done, including one
     * the hire tool refused. The engine runs the hire itself, so it is the first-hand source. Bounded: the newest {@value #KEPT} are kept.
     */
    private final java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> finished = new java.util.LinkedHashMap<>();

    /** Keeps the answer of the hire of this seat for this brief, replacing an earlier one and dropping the oldest past the bound. */
    public void record(String seat, String brief, com.fasterxml.jackson.databind.JsonNode answer) {
        // 28hb-227: a hire that has no first name (an observer) leaves no empty name in the answer kept and told, so no card is built with one
        if (answer instanceof com.fasterxml.jackson.databind.node.ObjectNode object && object.path("name").isTextual() && object.path("name").asText().isEmpty()) {
            object.remove("name");
        }
        String key = seat + "\u0000" + normal(brief);
        synchronized (this) {
            finished.remove(key);
            finished.put(key, answer);
            while (finished.size() > KEPT) {
                finished.remove(finished.keySet().iterator().next());
            }
        }
        // Told outside the lock: a subscriber answers a host and takes locks of its own.
        String plan = answer.path("plan").asText("");
        Event ended;
        synchronized (routing) {
            ended = new Event("finished", plan, answer.path("name").asText(""), seat, normal(brief), issuedBy.getOrDefault(plan, ""), answer,
                backgroundPlans.remove(plan));
            // 28h z137: a hire that was itself an attempt at an earlier task is remembered with its number, so the next one counts on.
            if (answer.path("attempt").isNumber()) {
                attempts.put(plan, answer.path("attempt").asInt());
            }
            // 28h z136: what it used is added to its lead's one total, before any report of it is read.
            // 28hb-230: a hire's answer kept a second time (a report that reaches its lead twice) is not added to the lead's total twice
            if (!ended.leadId().isEmpty() && (plan.isEmpty() || countedPlans.add(plan))) {
                HireTotals used = HireTotals.of(answer);
                below.merge(ended.leadId(), used, HireTotals::plus);
                // A lead that has ended sent its total up without this one, so it counts under the nearest lead above that still runs too.
                if (!isRunningPlan(ended.leadId())) {
                    runningLeadAtOrAbove(issuedBy.getOrDefault(ended.leadId(), "")).ifPresent(above -> below.merge(above, used, HireTotals::plus));
                }
            }
            if (ended.background()) {
                if (!plan.isEmpty()) {
                    untoldFinish.add(plan);
                }
                route(inboxes.get(ended.leadId()), ended);
            }
            // Phase 1b H1: the report is in its lead's hands (or held for it); only now does a hire that closed its registration stop counting as running
            for (Running hire : running) {
                if (!plan.isEmpty() && hire.planId.equals(plan)) {
                    hire.reported = true;
                }
            }
            // C1b A1: a report its lead's inbox now holds unread keeps the hire listed, as ended with its report not yet read, until the lead's run
            // has put it in front of its brain or the inbox closes
            Inbox lead = inboxes.get(ended.leadId());
            if (ended.background() && lead != null && lead.holds(plan)) {
                for (Running hire : running) {
                    if (hire.closed && hire.planId.equals(plan)) {
                        unread.put(plan, hire);
                    }
                }
            }
            running.removeIf(hire -> hire.closed && hire.planId.equals(plan));
        }
        // A lead's run that reads an inbox takes the report there. When none takes it, a lead that still runs (its brain's turns are over, or its
        // brain is not started over ACP) has the report held and told again the moment it ends, for its chat (28h-C27-18). A background hire whose
        // lead does not run, a chat or a hire that has ended, has its report kept until a connection takes it, so a chat closed while it worked is
        // told when it is opened again (ND4).
        // Told whoever holds the report: the hire has finished, so its card ends now, while its lead still runs too. Not told when its lead ended
        // meanwhile and retell() told it already (28h-bugfixes K22): the chat would take the same report twice.
        if (!ended.background() || plan.isEmpty()) {
            tell(ended);
        } else {
            tellWhileOwed(ended);
        }
    }

    /** Keeps a finished hire's report for the chat its lead traces back to, until a connection takes it; the newest hundred are kept. */
    private void keepForItsChat(Event ended) {
        List<Event> held = waiting.computeIfAbsent(rootOf(ended.leadId()), root -> new CopyOnWriteArrayList<>());
        held.add(ended);
        while (held.size() > 100) {
            held.remove(0);
        }
    }

    /** The answer of the latest hire of this seat for this brief, or none when this engine ran no such hire. */
    public synchronized Optional<com.fasterxml.jackson.databind.JsonNode> answerOf(String seat, String brief) {
        return Optional.ofNullable(finished.get(seat + "\u0000" + normal(brief)));
    }

    /**
     * The kept answer of the hire whose plan this is (28h D57 (j)): what the commit tool reads the files a step produced from. None when this
     * engine kept no answer for that plan, which is also the answer for a plan older than the {@value #KEPT} kept.
     */
    public synchronized Optional<com.fasterxml.jackson.databind.JsonNode> answerOfPlan(String planId) {
        if (planId == null || planId.isBlank()) {
            return Optional.empty();
        }
        return finished.values().stream().filter(answer -> planId.equals(answer.path("plan").asText(""))).reduce((first, later) -> later);
    }

    private static String normal(String brief) {
        return brief == null ? "" : brief.strip();
    }

    /**
     * The seat this caller really is (28h Stage 27, z25), so a hire path does not take the caller's word for it: a hired brain's tool calls carry
     * its own plan id as the session, so the caller is the running hire with that plan id and its seat is that hire's; a principal brain's key is
     * main. None for a caller the registry knows nothing about, which is not guessed at.
     */
    public Optional<String> seatOfCaller(String callerId) {
        if (callerId == null || callerId.isEmpty()) {
            return Optional.empty();
        }
        for (Running hire : running) {
            if (callerId.equals(hire.planId)) {
                return Optional.of(hire.seat);
            }
        }
        return isRoot(callerId) ? Optional.of(SeatTree.TOP) : Optional.empty();
    }

    /**
     * The claim a pm takes for the sprint whose plan file is {@code boardFile} (28h Stage 27, z26): one pm runs a sprint, and a second is refused by
     * the same admission that refuses two hires on one file, naming the pm that holds it. The sprint is the plan file because no sprint id is
     * on the hire call; the key starts with {@code sprint:} and no file claim does, so it never clashes with one.
     */
    public String sprintClaim(String boardFile) {
        return "sprint:" + java.nio.file.Path.of(boardFile).toAbsolutePath().normalize();
    }

    /**
     * The claim for a file or folder a hire changes (28h Stage 28 item 10, rule 5): its absolute path with forward slashes, a relative one read
     * from the hire's working directory. None when {@code named} is no path, having no slash and no such file there: a package name taken as a
     * file nobody changes would hold nothing.
     */
    public Optional<String> fileClaim(java.nio.file.Path workingDirectory, String named) {
        String text = named.strip().replace('\\', '/');
        java.nio.file.Path file = workingDirectory.resolve(text).toAbsolutePath().normalize();
        if (text.indexOf('/') < 0 && !java.nio.file.Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(file.toString().replace('\\', '/'));
    }

    /**
     * How long the running hire with this plan id has shown no sign of life, in whole seconds (28h Stage 27, z28): a hire whose brain has made no
     * call, sent no usage report and begun no compaction since this long is quiet, and a principal that is told can look at it. None when no
     * hire with this plan id is running.
     */
    public java.util.OptionalLong idleSecondsOf(String planId) {
        for (Running hire : running) {
            if (planId != null && !planId.isEmpty() && planId.equals(hire.planId)) {
                return java.util.OptionalLong.of(effectiveIdleSeconds(hire, System.currentTimeMillis()));
            }
        }
        return java.util.OptionalLong.empty();
    }

    /**
     * What the engine knows of a running hire right now, from what ran and not from what any agent wrote (Phase 1b H3): whether it is working
     * in a turn or waiting for its hires, since when, and for whom. Absent for a plan no running hire holds.
     */
    public Optional<java.util.Map<String, Object>> factsOf(String planId) {
        return factsAt(planId, System.currentTimeMillis());
    }

    /** The facts of a running hire as they read at this moment, in milliseconds; what {@link #factsOf} answers for now. */
    Optional<java.util.Map<String, Object>> factsAt(String planId, long now) {
        if (planId == null || planId.isEmpty()) {
            return Optional.empty();
        }
        for (Running hire : running) {
            if (planId.equals(hire.planId)) {
                java.util.Map<String, Object> facts = facts(planId, now, hire);
                return Optional.of(facts);
            }
        }
        return Optional.empty();
    }

    private java.util.Map<String, Object> facts(String planId, long now, Running hire) {
        java.util.Map<String, Object> facts = new java.util.LinkedHashMap<>();
        boolean waitsInACall = !hire.facts.waitingOn.isEmpty();
        facts.put("state", hire.closed ? (hire.reported ? "ended, report not yet read" : "ended, report not yet kept")
            : hire.facts.waiting || waitsInACall ? "waiting" : "working");
        facts.put("sinceSeconds", Math.max(0, now - hire.facts.stateSinceMs) / 1000);
        // 28h-bugfixes H24: whether this agent carries on its seat's earlier session or started a new one
        // 28h-bugfixes H15: or it started clean from the report of the earlier hire of its seat, which reached its size
        facts.put("session", hire.fromHandover ? "from a handover" : hire.continued ? "continued" : "new");
        if (waitsInACall && !hire.closed) {
            facts.put("waitingOn", hire.facts.waitingOn);
        }
        if (hire.facts.waiting && !hire.closed) {
            facts.put("waitingFor", runningNamesFor(planId));
        }
        Question above = hire.facts.askedAbove;
        if (above != null && !above.settled() && !hire.closed) {
            facts.put("waitingForLead", hire.facts.askedWhom);
        }
        List<String> calls = hire.progress.calls();
        // 28hb-231: a call is current only while the hire works in it: a waiting, finished or failed hire has none, and neither has a hire
        // whose last call was seen to end
        boolean working = !hire.closed && !hire.facts.waiting && !waitsInACall;
        if (working && !calls.isEmpty() && hire.facts.lastCallAtMs > 0 && !hire.endedCalls.contains(calls.size() - 1)) {
            facts.put("currentCall", calls.get(calls.size() - 1));
            facts.put("currentCallSeconds", Math.max(0, now - hire.facts.lastCallAtMs) / 1000);
        }
        TestCounts tests = hire.facts.lastTests;
        if (tests != null) {
            facts.put("lastTests", tests.passed() + " of " + tests.total() + " passed, " + tests.failed() + " failed");
        }
        CheckResult check = hire.facts.lastCheck;
        if (check != null) {
            facts.put("lastCheck", "check " + check.number() + " of " + check.of() + " (" + check.tool() + ") "
                + (check.passed() ? "passed" : "did not pass" + (check.why().isBlank() ? "" : ": " + check.why())));
        }
        // Phase 1b H3: the plan steps whose checks passed, from the ledger
        stepsOf(hire.planId).ifPresent(steps -> facts.put("steps", steps[0] + " of " + steps[1] + " passed"));
        // Phase 1b (1b.2): a hire that works and has said nothing about what it does since it began is shown so
        if (!hire.closed && !hire.facts.waiting && hire.steps.latest().isEmpty() && now - hire.startedAtMs >= KICK_OFF_MS) {
            facts.put("kickOff", "missing: no STEP line in its first " + (now - hire.startedAtMs) / 1000 + " s");
        }
        lastSentence(hire.facts.textTail).ifPresent(said -> {
            facts.put("lastSaid", said);
            // 28hb-172: how long ago the brain wrote it, in whole seconds, when the time of its text is known
            if (hire.facts.lastTextAtMs > 0) {
                facts.put("lastSaidSeconds", Math.max(0, now - hire.facts.lastTextAtMs) / 1000);
            }
        });
        return facts;
    }

    /** How much of a hire's own text is kept to find its last sentence in (Phase 1b H3). */
    private static final int TEXT_TAIL = 2_000;

    /** The last sentence of this text: the last non-blank line, and in it the last part after a full stop, question or exclamation mark. */
    static Optional<String> lastSentence(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String[] lines = text.strip().split("\\R");
        String line = lines[lines.length - 1].strip();
        String[] parts = line.split("(?<=[.!?])\\s+");
        return Optional.of(parts[parts.length - 1].strip()).filter(said -> !said.isEmpty());
    }

    /**
     * The hire of this plan waits inside a call for {@code what}, such as its background command or its hire (28h-bugfixes H30, his words of
     * 2026-12-05: "some kind of jawata status like waiting or running"): until the answer is closed its facts read {@code waiting} with what it
     * waits on, not working. A plan no running hire holds is marked nowhere.
     */
    public Busy waitingOn(String planId, String what) {
        List<Running> marked = new java.util.ArrayList<>();
        for (Running hire : running) {
            if (planId != null && !planId.isEmpty() && planId.equals(hire.planId) && !hire.closed) {
                hire.facts.waitingOn = what == null || what.isBlank() ? "something it started" : what.strip();
                hire.facts.stateSinceMs = System.currentTimeMillis();
                marked.add(hire);
            }
        }
        return () -> marked.forEach(hire -> {
            hire.facts.waitingOn = "";
            hire.facts.stateSinceMs = System.currentTimeMillis();
        });
    }

    /** Tells the engine that the brain of the hire on the current thread has ended its turn and waits for its own hires (Phase 1b H3). */
    public void nowWaiting() {
        markState(true);
    }

    /** Tells the engine that the brain of the hire on the current thread is working in a turn again (Phase 1b H3). */
    public void nowWorking() {
        markState(false);
    }

    private void markState(boolean waits) {
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread() && hire.facts.waiting != waits) {
                hire.facts.waiting = waits;
                hire.facts.stateSinceMs = System.currentTimeMillis();
                if (waits) {
                    // 28hb-231: the turn it made its calls in is over
                    hire.endedCalls.add(hire.progress.calls().size() - 1);
                }
            }
        }
    }

    /** The jawata calls the engine is serving right now, by the plan id of the hire that made them (28h-bugfixes H8 (d)). */
    private final java.util.concurrent.ConcurrentHashMap<String, Integer> callsServed = new java.util.concurrent.ConcurrentHashMap<>();

    /** A call being served for a hire; closing it ends the call and counts as the hire's last sign of life. */
    public interface Busy extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Marks a jawata call the engine serves for this caller as running until the answer is closed (28h-bugfixes H8 (d)): while it runs, the hire
     * is not quiet, however long the call takes. Seen 2026-12-04: Ines was shown stalled for 50 minutes while her hires Greta and Luca ran
     * {@code run_tests}, because a call's start was the last sign of life anyone recorded. A caller that is no running hire is marked all the same
     * and costs nothing.
     */
    public Busy serving(String callerId) {
        if (callerId == null || callerId.isEmpty()) {
            return () -> { };
        }
        callsServed.merge(callerId, 1, Integer::sum);
        return () -> {
            callsServed.computeIfPresent(callerId, (id, count) -> count > 1 ? count - 1 : null);
            long now = System.currentTimeMillis();
            for (Running hire : running) {
                if (callerId.equals(hire.planId)) {
                    hire.lastActivityMs = Math.max(hire.lastActivityMs, now);
                }
            }
        };
    }

    /** How many levels of hires below a hire are followed when judging it silent, so a cyclic lead link cannot loop (28h z201). */
    private static final int LEVELS_BELOW = 16;

    /**
     * How long this running hire has been silent, in whole seconds, as of {@code now} (28h z201): the smallest idle among the hire and every running
     * hire below it at any depth, found by following each hire's lead id down to the plan ids of the hires beneath it, at most {@value #LEVELS_BELOW}
     * levels. A lead whose hire works is not silent, and a hire with nothing running below it has just its own idle. Never negative.
     */
    private long effectiveIdleSeconds(Running hire, long now) {
        // 28h-bugfixes H8 (d): a hire whose jawata call the engine is still serving is acting now, however long the call runs
        // 28h-bugfixes H30: a hire waiting on a background command of its own, between its turns, is waiting and not quiet
        long latestActivityMs = callsServed.getOrDefault(hire.planId, 0) > 0 || !hire.facts.waitingOn.isEmpty() ? now : hire.lastActivityMs;
        java.util.Set<String> frontier = new java.util.HashSet<>();
        if (!hire.planId.isEmpty()) {
            frontier.add(hire.planId);
        }
        for (int level = 0; level < LEVELS_BELOW && !frontier.isEmpty(); level++) {
            java.util.Set<String> next = new java.util.HashSet<>();
            for (Running below : running) {
                if (frontier.contains(below.leadId)) {
                    latestActivityMs = Math.max(latestActivityMs, callsServed.getOrDefault(below.planId, 0) > 0 || !below.facts.waitingOn.isEmpty() ? now : below.lastActivityMs);
                    if (!below.planId.isEmpty()) {
                        next.add(below.planId);
                    }
                }
            }
            frontier = next;
        }
        return Math.max(0, now - latestActivityMs) / 1000;
    }

    /** Keeps the reason a running hire gave for a full test run on that hire's record, for the pm that reads the hire (28h Stage 27, z27); a blank reason or a caller that is no running hire keeps nothing. */
    public void noteFullRunReason(String callerId, String reason) {
        if (callerId == null || callerId.isEmpty() || reason == null || reason.isBlank()) {
            return;
        }
        for (Running hire : running) {
            if (callerId.equals(hire.planId)) {
                synchronized (fullRunReasons) {
                    fullRunReasons.computeIfAbsent(callerId, plan -> new java.util.ArrayList<>()).add(reason.strip());
                    while (fullRunReasons.size() > KEPT) {
                        fullRunReasons.remove(fullRunReasons.keySet().iterator().next());
                    }
                }
            }
        }
    }

    /** The reasons the hire with this plan id gave for full test runs, in the order given, kept after the hire ends so its answer can carry them; none for any other id. */
    public List<String> fullRunReasonsOf(String planId) {
        synchronized (fullRunReasons) {
            return List.copyOf(fullRunReasons.getOrDefault(planId == null ? "" : planId, List.of()));
        }
    }

    /** The reasons each hire gave for its full test runs, by plan id; the newest {@value #KEPT} hires are kept (28h Stage 27, z27). */
    private final java.util.Map<String, List<String>> fullRunReasons = new java.util.LinkedHashMap<>();

    /**
     * Tells the subscribers, once for each stretch of quiet, of every running hire that has shown no sign of life for this many seconds or more
     * (28h Stage 27, z28, the first ceiling): the event {@code stalled}, so a card and a lead are told without anything having to ask. A hire that
     * acts and goes quiet again is told again. Answers who was told, as first name and seat.
     */
    public List<String> noteQuiet(long ceilingSeconds) {
        List<Event> told = new java.util.ArrayList<>();
        synchronized (this) {
            long now = System.currentTimeMillis();
            for (Running hire : running) {
                if (!hire.planId.isEmpty() && effectiveIdleSeconds(hire, now) >= ceilingSeconds && hire.quietToldAtMs != hire.lastActivityMs) {
                    hire.quietToldAtMs = hire.lastActivityMs;
                    told.add(new Event("stalled", hire.planId, hire.name, hire.seat, hire.brief, hire.leadId, null, hire.background));
                }
            }
        }
        // Told outside the lock: a subscriber answers a host and takes locks of its own.
        told.forEach(this::tell);
        return told.stream().map(Event::label).toList();
    }

    /**
     * Stops every running hire that has shown no sign of life for this many seconds or more (28h Stage 27, z28, the second ceiling): a hire that
     * goes quiet is not left running for ever, it is stopped the way a person's stop ends it, marked as a stall with how long it was quiet so its
     * answer can say why, and named in what this answers, as first name and seat. A hire with no plan open yet is not judged: nothing has been asked
     * of its brain.
     */
    public synchronized List<String> stopStalled(long ceilingSeconds) {
        List<String> stoppedNames = new java.util.ArrayList<>();
        long now = System.currentTimeMillis();
        for (Running hire : running) {
            // 28h z201: the effective idle replaces the z102 guard: a lead with a hire working below it, at any depth, is not silent, and a whole
            // quiet chain is stopped, each hire judged by the smallest idle of itself and the hires below it.
            long idle = effectiveIdleSeconds(hire, now);
            // C1b: a hire whose run has ended and whose report is still being kept is listed, not silent: there is nothing left to stop
            if (!hire.closed && !hire.planId.isEmpty() && idle >= ceilingSeconds && hire.stalledForSeconds < 0) {
                hire.stalledForSeconds = idle;
                stopped.add(hire.thread);
                hire.onStop.forEach(Runnable::run);
                hire.thread.interrupt();
                stoppedNames.add(labelOfHire(hire));
            }
        }
        return stoppedNames;
    }

    /** What the ended hires under each lead used (28h z136), by the lead's plan id; added up as each hire's answer is kept. */
    private final java.util.Map<String, HireTotals> below = new ConcurrentHashMap<>();

    /** The plans whose ended answer is already added to a lead's total in {@code below} (28hb-230), so each ended hire is added once. */
    private final java.util.Set<String> countedPlans = ConcurrentHashMap.newKeySet();

    /** How many hires have begun under each lead (28hb-16), by the lead's id, ended or still running. */
    private final java.util.Map<String, Integer> startedUnder = new ConcurrentHashMap<>();

    /** The most hires of each lead (28hb-16) that were in {@code running} at the same moment, by the lead's id. */
    private final java.util.Map<String, Integer> peakUnder = new ConcurrentHashMap<>();

    /**
     * The one total of what the ended hires under this lead used, theirs and what they carried from below, with how many hires of the lead have
     * begun and the most of them at once (28hb-16); none when the lead has begun no hire and none has ended. A lead whose hires all still run has
     * zero ended hires and its figures of what they used at zero.
     */
    public java.util.Optional<HireTotals> usedUnder(String leadPlanId) {
        String lead = leadPlanId == null ? "" : leadPlanId;
        HireTotals ended = below.get(lead);
        int started = startedUnder.getOrDefault(lead, 0);
        if (ended == null && started == 0) {
            return java.util.Optional.empty();
        }
        HireTotals used = ended == null ? new HireTotals(0, 0, 0, 0, 0, 0, 0, 0) : ended;
        return java.util.Optional.of(new HireTotals(used.hires(), used.costUsd(), used.withoutCost(), used.elapsedMs(), used.tokens(),
            used.withoutTokens(), started, peakUnder.getOrDefault(lead, 0)));
    }

    /** Which attempt at its task each ended hire was, by its plan id, for the hires that corrected an earlier one (28h z137). */
    private final java.util.Map<String, Integer> attempts = new ConcurrentHashMap<>();

    /** Which attempt at its task this ended hire was: 1 unless it corrected an earlier one, and then one more than that one's. */
    public int attemptOf(String planId) {
        return attempts.getOrDefault(planId == null ? "" : planId, 1);
    }

    /**
     * Keeps what the brain of the hire running on the current thread wrote to its caller, so its progress lines can be read while it runs
     * (28h z85). A chunk that finishes a STEP: line is told to subscribers as a {@code step} event, so the person's card of that hire says
     * what it is doing; no lead's inbox takes it, so no agent is woken by it.
     */
    public void noteText(String chunk) {
        noteText(chunk, System.currentTimeMillis());
    }

    /**
     * As {@link #noteText(String)}, with the time the text was written given, so a test places a line at a chosen time (28hb-172).
     *
     * @param chunk what the brain wrote
     * @param atMs  when it wrote it, in milliseconds
     */
    void noteText(String chunk, long atMs) {
        List<Event> told = new java.util.ArrayList<>();
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread()) {
                if (hire.steps.add(chunk)) {
                    hire.steppedEvent().ifPresent(told::add);
                }
                if (chunk != null) {
                    String tail = hire.facts.textTail + chunk;
                    hire.facts.textTail = tail.length() > TEXT_TAIL ? tail.substring(tail.length() - TEXT_TAIL) : tail;
                    if (!chunk.isBlank()) {
                        hire.facts.lastTextAtMs = atMs;
                    }
                }
                hire.lastActivityMs = System.currentTimeMillis();
            }
        }
        // Told outside the lock: a subscriber answers a host and takes locks of its own.
        told.forEach(this::tell);
    }

    /** Writes again the line of a call the hire on the current thread already made, from the input its brain has now sent; it counts no call (28h z129). */
    public void noteCallInput(String id, com.fasterxml.jackson.databind.JsonNode input) {
        for (Running hire : running) {
            java.util.Map.Entry<Integer, String> line = hire.thread == Thread.currentThread() ? hire.lines.get(id) : null;
            if (line != null) {
                Progress seen = hire.progress;
                List<String> calls = new java.util.ArrayList<>(seen.calls());
                calls.set(line.getKey(), new ToolCall(line.getValue(), input).line(line.getValue()));
                hire.progress = new Progress(seen.toolSteps(), seen.contextTokens(), seen.costUsd(), List.copyOf(calls));
            }
        }
    }

    /**
     * As {@link #noteToolCall(String)}, with the call's id and input: the kept line names what the input looked at, and
     * {@link #noteCallInput} writes it again when the input arrives after the call was opened (28h z129).
     *
     * @param id    the call's id as the brain streamed it
     * @param title the call's title as the brain streamed it; a blank one is counted and not kept
     * @param input the call's input as far as the brain has sent it
     */
    public void noteToolCall(String id, String title, com.fasterxml.jackson.databind.JsonNode input) {
        boolean kept = title != null && !title.isBlank();
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread() && kept) {
                hire.lines.put(id, java.util.Map.entry(hire.progress.calls().size(), title));
            }
        }
        noteToolCall(kept ? new ToolCall(title, input).line(title) : title);
    }

    /**
     * Stops every running hire of this seat for this brief, each with every hire below it as {@link #stopTree} does (28h z130: this stop,
     * used when a card knows no plan id, left a lead's developer running). A hire with no plan open yet has nothing below it. Answers each
     * stopped agent as first name and seat (28h z167), so the answer can say who.
     */
    public java.util.List<String> stopNaming(String seat, String brief) {
        StoppedAll stoppedNamed = stopHiresNaming(seat, brief);
        endProcessesOf(stoppedNamed.plans());
        return stoppedNamed.names();
    }

    /** The locked half of {@link #stopNaming}: stops the hires and their trees, and answers their names and plans; the processes are ended after the lock is released. */
    private synchronized StoppedAll stopHiresNaming(String seat, String brief) {
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.Set<String> plans = new java.util.LinkedHashSet<>();
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief))) {
                if (hire.planId.isEmpty()) {
                    stop(null, names, hire);
                } else {
                    StoppedAll tree = stopHiresOfTree(hire.planId, null);
                    names.addAll(tree.names());
                    plans.addAll(tree.plans());
                }
            }
        }
        return new StoppedAll(names, plans, 0);
    }

    /**
     * A question put to one hire when its team is asked (Phase 1b H4, his rule: "ask what they are really doing and not what the machine tells
     * me"). A lead that waits for its hires is given it as an answer-only turn and answers in its own words; one inside a turn is given it
     * when that turn ends, because a second prompt into a running turn cancels it.
     */
    public static final class Question {
        private final String asker;
        private final String text;
        private final java.util.concurrent.CompletableFuture<String> answer = new java.util.concurrent.CompletableFuture<>();
        /** Whether the lead's run ended before it gave this question a turn. */
        private volatile boolean ended;

        /** Whether this is the upward message of a lead this lead hired, which needs something of it (28h-bugfixes H10), and not its team being asked. */
        private final boolean fromBelow;

        /** Whether this is an instruction to the lead (28hb-234 F2): a working turn the lead does with its own tools, not an answer-only ask. */
        private boolean instruction;

        Question(String asker, String text) {
            this(asker, text, false);
        }

        /** An instruction from {@code asker} to the lead: its prompt opens a working turn, not an answer-only one. */
        static Question instruction(String asker, String text) {
            Question question = new Question(asker, text, false);
            question.instruction = true;
            return question;
        }

        Question(String asker, String text, boolean fromBelow) {
            this.asker = asker == null || asker.isBlank() ? "your principal" : asker.strip();
            this.text = text == null ? "" : text.strip();
            this.fromBelow = fromBelow;
        }

        /** What was answered, once it was; none while the question waits, or when the answer was empty or never given. */
        public Optional<String> answerGiven() {
            return answer.isDone() ? Optional.ofNullable(answer.getNow(null)) : Optional.empty();
        }

        /** Whether the question has been answered or will never be. */
        public boolean settled() {
            return answer.isDone() || ended;
        }

        /**
         * The turn a waiting lead is given: about its own work and back to waiting for its team's question; for the upward message of a lead it
         * hired (28h-bugfixes H10), a turn in which it does what that lead needs, or says why not, since the answer goes back to that lead.
         */
        public String prompt() {
            if (instruction) {
                return "INSTRUCTION. " + asker + " tells you:\n\"" + text + "\"\n"
                    + "Do it now, with your own tools, and hire if it needs hires: this is NOT an answer-only turn. "
                    + "After it you go on waiting for your hires' reports.";
            }
            if (fromBelow) {
                return "FROM BELOW. " + asker + ", whom you hired, needs this from you before it can go on:\n\"" + text + "\"\n"
                    + "Do what it needs now, with your own tools, or say why you will not. Your answer goes back to " + asker
                    + " as its next turn. After it you go on waiting for your hires' reports.";
            }
            return "ANSWER ONLY. " + asker + " asks the team: \"" + text + "\"\n"
                + "Answer in your own words, in two or three sentences, about your own work only: what you are really doing now and what you wait "
                + "for. Do not start work, do not call a tool, do not hire, and do not end: after this answer you go on waiting for your hires' reports.";
        }

    }

    /** What putting a question to a lead leads to (Phase 1b H4): answered now, at the lead's next pause between turns, or refused because it has ended. */
    public enum Delivery {
        NOW, AT_NEXT_PAUSE, REFUSED
    }

    /**
     * Puts the upward message of the lead whose hires are issued under {@code leadId} to the lead that hired it (28h-bugfixes H10, the 2026-12-04
     * standoff: the chief engineer waited on its pm and the pm on the chief engineer). The lead above is given it as a turn of its own at its next
     * pause, and until it answers the lead below reads as waiting for it. None when the lead below is not a running hire, or the one that hired it
     * is no lead whose run takes questions (main is told by the lead's report, as before).
     */
    public Optional<Question> askLeadAbove(String leadId, String message) {
        for (Running hire : running) {
            if (leadId.equals(hire.planId) && !hire.closed && hire.leadId != null) {
                Inbox above = inboxes.get(hire.leadId);
                if (above == null) {
                    return Optional.empty();
                }
                Question asking = new Question(hire.name, message, true);
                if (above.ask(asking) == Delivery.REFUSED) {
                    return Optional.empty();
                }
                String whom = hire.leadId;
                for (Running lead : running) {
                    if (hire.leadId.equals(lead.planId)) {
                        whom = lead.name;
                    }
                }
                hire.facts.askedWhom = whom;
                hire.facts.askedAbove = asking;
                return Optional.of(asking);
            }
        }
        return Optional.empty();
    }

    /**
     * Keeps what the hire on the current thread answered to a question, in its own words, and hands it to whoever is waiting for it (Phase 1b
     * H4). An empty answer counts as none.
     */
    public void answered(Question question, String said) {
        String words = said == null ? "" : said.strip();
        for (Running hire : running) {
            if (hire.thread == Thread.currentThread() && !words.isEmpty()) {
                hire.facts.lastAnswer = words;
            }
        }
        question.answer.complete(words.isEmpty() ? null : words);
    }

    /**
     * Asks every hire under this asker, at the same time and each for itself only, what it is doing (Phase 1b H4). A lead that waits for its
     * hires answers in its own words in an answer-only turn, and the answers are awaited together up to {@code waitMillis}; a hire inside a
     * turn is answered for by the engine from what ran, and a lead among them gets the question when its turn ends. No level summarises
     * another: the answer is the tree of hires, each row with the engine's facts and, under them, the agent's own words; a claim about tests
     * that what ran contradicts is marked. Every count is the engine's.
     *
     * @param askerId the caller id the asker's hires were issued under
     * @param asker   how the question names its asker to the agents
     */
    public java.util.Map<String, Object> askTeam(String askerId, String asker, String question, long waitMillis) {
        List<Running> team = new java.util.ArrayList<>();
        for (Running hire : running) {
            if (isUnder(hire, askerId)) {
                team.add(hire);
            }
        }
        // one snapshot per hire, taken as it is asked: the row, the counts and the reason all read it, so they cannot disagree (C1b R3)
        java.util.Map<Running, Question> asked = new java.util.HashMap<>();
        java.util.Map<Running, Delivery> delivered = new java.util.HashMap<>();
        java.util.Map<Running, Boolean> endedThen = new java.util.HashMap<>();
        // 28hb-153 (Q6): the state of each hire as of the ask, read once here, and the one time of the ask every row carries
        java.util.Map<Running, String> stateThen = new java.util.HashMap<>();
        // K5 (architect Q4 a): and its facts, read beside the state at the same instant, so a row never holds two readings of one hire
        java.util.Map<Running, java.util.Map<String, Object>> factsThen = new java.util.HashMap<>();
        long askedAt = System.currentTimeMillis();
        for (Running hire : team) {
            endedThen.put(hire, hire.closed);
            Inbox inbox = hire.planId.isEmpty() || hire.closed ? null : inboxes.get(hire.planId);
            Delivery delivery = null;
            if (inbox != null) {
                // 28hb-236 (a): the hire is addressed by the name the engine shows for it and its seat, so a question put to it by name is its own
                Question asking = new Question(asker, "To " + (hire.name.isEmpty() ? "" : hire.name + " ") + "(" + hire.seat + "): " + question);
                delivery = inbox.ask(asking);
                delivered.put(hire, delivery);
                if (delivery != Delivery.REFUSED) {
                    asked.put(hire, asking);
                }
            }
            factsThen.put(hire, facts(hire.planId, askedAt, hire));
            stateThen.put(hire, endedThen.get(hire) || delivery == Delivery.REFUSED ? "ended" : stateOfLive(hire));
        }
        long deadline = System.currentTimeMillis() + Math.max(0, waitMillis);
        int stepsPassed = 0;
        int stepsTotal = 0;
        java.util.Map<String, java.util.Map<String, Object>> rows = new java.util.LinkedHashMap<>();
        for (Running hire : team) {
            java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
            if (!hire.name.isEmpty()) {
                row.put("name", hire.name);
            }
            row.put("seat", hire.seat);
            row.put("planId", hire.planId);
            if (!hire.task.isEmpty()) {
                row.put("task", hire.task);
            }
            String stateAsked = stateThen.get(hire);
            row.put("state", stateAsked);
            row.put("askedAtMillis", askedAt);
            row.put("facts", factsThen.get(hire));
            // 2e W19 (D13 item 9): what this hire read so far, by kind and by arrival, as the engine kept it while it answered the hire's calls
            if (!hire.planId.isEmpty()) {
                row.put("read", ReadRecord.shared().of(hire.planId, hire.arrival));
            }
            Delivery delivery = delivered.get(hire);
            boolean gone = endedThen.get(hire) || delivery == Delivery.REFUSED;
            Optional<int[]> steps = stepsOf(hire.planId);
            if (steps.isPresent()) {
                stepsPassed += steps.get()[0];
                stepsTotal += steps.get()[1];
            }
            Question question1 = asked.get(hire);
            Optional<String> says = question1 == null ? Optional.empty()
                : delivery == Delivery.NOW ? answerBy(question1, deadline)
                : Optional.ofNullable(question1.answer.getNow(null));
            if (says.isPresent()) {
                row.put("says", says.get());
                row.put("saysIs", "its own words");
                row.put("claim", claimOf(says.get(), hire.facts.lastTests, steps));
            } else {
                row.put("answeredBy", "the engine, from what ran");
                row.put("questionDelivered", gone ? "not asked: it has ended, and its report answers"
                    : delivery == Delivery.NOW ? (question1.ended ? "asked; its run ended before it answered" : "asked; no answer within " + Math.max(0, waitMillis) / 1000 + " s")
                    : delivery == Delivery.AT_NEXT_PAUSE ? "when its turn ends"
                    : "never: it hires nobody, so no turn follows the one it is in; its report answers when it ends");
                if (!hire.facts.lastAnswer.isEmpty()) {
                    row.put("saidEarlier", hire.facts.lastAnswer);
                }
            }
            soFarOfPlan(hire.planId).ifPresent(so -> row.put("soFar", HireReport.soFar(so, rolledUpUnder(hire.planId))));
            nameStaleParts(row, hire, stateAsked, delivery, says.isPresent());
            rows.put(hire.planId.isEmpty() ? "thread:" + hire.thread.threadId() : hire.planId, row);
        }
        List<java.util.Map<String, Object>> top = new java.util.ArrayList<>();
        for (Running hire : team) {
            java.util.Map<String, Object> row = rows.get(hire.planId.isEmpty() ? "thread:" + hire.thread.threadId() : hire.planId);
            java.util.Map<String, Object> above = hire.leadId.isEmpty() ? null : rows.get(hire.leadId);
            if (above == null || above == row) {
                top.add(row);
            } else {
                @SuppressWarnings("unchecked")
                List<java.util.Map<String, Object>> under = (List<java.util.Map<String, Object>>) above.computeIfAbsent("team", key -> new java.util.ArrayList<>());
                under.add(row);
            }
        }
        // 28hb-155 (Q7): every count but the steps is read off the finished rows, once, so no count can disagree with a row
        int[] seen = new int[7];
        countRows(top, seen);
        java.util.Map<String, Object> counts = new java.util.LinkedHashMap<>();
        counts.put("hires", seen[0]);
        counts.put("working", seen[1]);
        counts.put("waiting", seen[2]);
        counts.put("ended", seen[3]);
        counts.put("ownWords", seen[4]);
        counts.put("fromFacts", seen[5]);
        counts.put("claimsNotBacked", seen[6]);
        counts.put("stepsPassed", stepsPassed);
        counts.put("stepsTotal", stepsTotal);
        java.util.Map<String, Object> answer = new java.util.LinkedHashMap<>();
        answer.put("question", question == null ? "" : question.strip());
        answer.put("counts", counts);
        answer.put("team", top);
        // 2e W19 (D13 item 9): the items more than one agent of this team read, each with who read it, how often and how much in all
        java.util.Map<String, String> agents = new java.util.LinkedHashMap<>();
        for (Running hire : team) {
            if (!hire.planId.isEmpty()) {
                agents.put(hire.planId, labelOfHire(hire));
            }
        }
        List<java.util.Map<String, Object>> readByMoreThanOne = ReadRecord.shared().byMoreThanOne(agents);
        if (!readByMoreThanOne.isEmpty()) {
            answer.put("readByMoreThanOne", readByMoreThanOne);
        }
        return answer;
    }

    /**
     * Adds up the rows of the answer of {@link #askTeam}, each row and every row nested under it, once (28hb-155): into {@code seen} as the number of rows,
     * of rows whose {@code state} is working, waiting and ended, of rows with {@code says}, with {@code answeredBy}, and with a claim not backed.
     */
    @SuppressWarnings("unchecked")
    private static void countRows(List<java.util.Map<String, Object>> rows, int[] seen) {
        for (java.util.Map<String, Object> row : rows) {
            seen[0]++;
            switch (String.valueOf(row.get("state"))) {
                case "working" -> seen[1]++;
                case "waiting" -> seen[2]++;
                case "ended" -> seen[3]++;
                default -> { }
            }
            if (row.containsKey("says")) {
                seen[4]++;
            }
            if (row.containsKey("answeredBy")) {
                seen[5]++;
            }
            if (row.get("claim") instanceof String claim && claim.startsWith(NOT_BACKED)) {
                seen[6]++;
            }
            if (row.get("team") instanceof List<?> under) {
                countRows((List<java.util.Map<String, Object>>) under, seen);
            }
        }
    }

    /** The state of a hire that has not ended, read now: waiting when it waits for its hires or inside a call, else working (28hb-153). */
    private static String stateOfLive(Running hire) {
        return hire.facts.waiting || !hire.facts.waitingOn.isEmpty() ? "waiting" : "working";
    }

    /**
     * Says in a row of {@link #askTeam} which of its parts is stale (28hb-153), K5: only what is outside the row's control, as its state and its
     * facts are both read at the ask, at one instant: {@code says} when the question reaches the hire only when its turn ends, and
     * {@code saidEarlier} always, as it answers an earlier question. {@code stale} and {@code staleBecause} (one sentence per part, in that order)
     * are put only when a part is stale; {@code endedSinceAsk} is put when the hire ended after the ask, with nothing named stale for it.
     */
    private void nameStaleParts(java.util.Map<String, Object> row, Running hire, String stateAsked, Delivery delivery, boolean saidNow) {
        List<String> stale = new java.util.ArrayList<>();
        List<String> because = new java.util.ArrayList<>();
        if (!"ended".equals(stateAsked) && (hire.closed || !running.contains(hire))) {
            row.put("endedSinceAsk", true);
        }
        if (!saidNow && delivery == Delivery.AT_NEXT_PAUSE) {
            stale.add("says");
            because.add("the lead is inside its turn: its question is answered when its turn ends, so its own words are not in this answer");
        }
        if (row.containsKey("saidEarlier")) {
            stale.add("saidEarlier");
            because.add("saidEarlier answers an earlier question, not this one");
        }
        if (!stale.isEmpty()) {
            row.put("stale", stale);
            row.put("staleBecause", because);
        }
    }

    /** The answer to this question if it comes before the deadline; none when the agent did not answer in time or its run ended first. */
    private static Optional<String> answerBy(Question asked, long deadline) {
        try {
            return Optional.ofNullable(asked.answer.get(Math.max(1, deadline - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS));
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException late) {
            return Optional.empty();
        } catch (InterruptedException cut) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** Whether this hire was issued by the asker or by a hire under it; a principal's key also reaches the chat it speaks for. */
    private boolean isUnder(Running hire, String askerId) {
        if (askerId == null || askerId.isEmpty() || askerId.equals(hire.planId)) {
            return false;
        }
        String chat = speakingKeys.contains(askerId) ? rootOf(askerId) : askerId;
        String current = hire.leadId;
        for (int steps = 0; steps < LEVELS_BELOW && current != null && !current.isEmpty(); steps++) {
            if (current.equals(askerId) || current.equals(chat)) {
                return true;
            }
            current = issuedBy.get(current);
        }
        return false;
    }

    /**
     * Whether an agent's words about its tests agree with its own last run_tests (Phase 1b H4): a mismatch is named, a claim the engine cannot
     * check, or a hire that ran no tests through jawata, is left as the agent's opinion.
     */
    static Optional<String> claimAgainstTests(String says, int total, int failed) {
        if (says == null || total < 0) {
            return Optional.empty();
        }
        String words = says.toLowerCase(java.util.Locale.ROOT);
        boolean green = words.matches("(?s).*\\b(tests?|suite)\\b.{0,40}\\b(green|pass(es|ed|ing)?)\\b.*");
        boolean red = words.matches("(?s).*\\b(tests?|suite)\\b.{0,40}\\b(red|fail(s|ed|ing)?)\\b.*");
        if (green && !red && failed > 0) {
            return Optional.of(NOT_BACKED + "it says the tests are green; its last run_tests had " + failed + " of " + total + " failing");
        }
        if (red && !green && failed == 0 && total > 0) {
            return Optional.of(NOT_BACKED + "it says tests fail; its last run_tests had all " + total + " passing");
        }
        return Optional.empty();
    }

    /** The last answer this hire gave to a question in its own words (Phase 1b H4); none when it was never asked or did not answer. */
    public Optional<String> lastAnswerOf(String planId) {
        for (Running hire : running) {
            if (!planId.isEmpty() && planId.equals(hire.planId)) {
                return hire.facts.lastAnswer.isEmpty() ? Optional.empty() : Optional.of(hire.facts.lastAnswer);
            }
        }
        return Optional.empty();
    }

    /** How many of a hire's calls, and of their jawata answers, its card unfolds: the latest ones (Phase 1b H5). */
    static final int CALLS_SHOWN = 50;

    /** How much of one jawata answer a card shows beside its call (Phase 1b H5). */
    private static final int ANSWER_SHOWN = 300;

    /** One mapper for every kept answer: the answers are written on the path of every jawata call of a running hire (C1b R3). */
    private static final com.fasterxml.jackson.databind.ObjectMapper ANSWER_JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * Keeps the answer of a jawata call a running hire made, short, so its card unfolds the call with what it answered (Phase 1b H5): the stream
     * of a hire's brain records a call and never its result, and the engine, which answers every jawata call, is the one place that has it.
     */
    public void noteAnswer(String callerId, String tool, com.fasterxml.jackson.databind.JsonNode arguments, org.jawata.mcp.models.ToolResponse response) {
        if (callerId == null || callerId.isEmpty() || response == null) {
            return;
        }
        String input = arguments == null ? "" : arguments.toString();
        String inputShown = input.length() > ANSWER_SHOWN ? input.substring(0, ANSWER_SHOWN) + "…" : input;
        String answer;
        if (response.isSuccess()) {
            String data;
            try {
                data = ANSWER_JSON.writeValueAsString(response.getData());
            } catch (com.fasterxml.jackson.core.JsonProcessingException unwritable) {
                data = String.valueOf(response.getData());
            }
            answer = data.length() > ANSWER_SHOWN ? data.substring(0, ANSWER_SHOWN) + "…" : data;
        } else {
            answer = "failed: " + String.valueOf(response.getError());
            answer = answer.length() > ANSWER_SHOWN ? answer.substring(0, ANSWER_SHOWN) + "…" : answer;
        }
        String bare = tool == null ? "" : tool;
        for (Running hire : running) {
            if (callerId.equals(hire.planId)) {
                // C1b round 2: the answer is tied to its call by the call's position: the oldest call of this tool after the last one paired,
                // because an answer comes when its call ends; -1 when the brain streamed no such call
                int callIndex = -1;
                synchronized (hire.facts) {
                    List<String> calls = hire.progress.calls();
                    for (int at = hire.facts.lastPaired.getOrDefault(bare, -1) + 1; at < calls.size(); at++) {
                        if (RunEffects.bareName(calls.get(at).strip().split("\\s+", 2)[0]).equals(bare)) {
                            callIndex = at;
                            hire.facts.lastPaired.put(bare, at);
                            // 28hb-231: the engine answered this call, so it is over
                            hire.endedCalls.add(at);
                            break;
                        }
                    }
                }
                hire.facts.answers.addLast(java.util.Map.of("tool", bare, "input", inputShown, "answer", answer, "callIndex", String.valueOf(callIndex)));
                while (hire.facts.answers.size() > CALLS_SHOWN) {
                    hire.facts.answers.pollFirst();
                }
            }
        }
    }

    /**
     * The hires running under one chat session as the engine holds them (Phase 1b H5): the Agent Control panel builds its cards from this list
     * on every refresh and reconnect, so a hire that runs is never missing for want of an event the panel missed. Each row carries who the hire
     * is, the hire above it when that is a hire too, the engine's facts and its latest calls and jawata answers.
     */
    public List<java.util.Map<String, Object>> teamOf(String sessionId) {
        List<java.util.Map<String, Object>> rows = new java.util.ArrayList<>();
        if (sessionId == null || sessionId.isEmpty()) {
            return rows;
        }
        long now = System.currentTimeMillis();
        List<Running> listed = new java.util.ArrayList<>(running);
        unread.values().stream().filter(hire -> !listed.contains(hire)).forEach(listed::add);
        for (Running hire : listed) {
            if (hire.planId.isEmpty() || !rootOf(hire.planId).equals(sessionId)) {
                continue;
            }
            java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("planId", hire.planId);
            if (!hire.name.isEmpty()) {
                row.put("name", hire.name);
            }
            row.put("seat", hire.seat);
            row.put("task", hire.task);
            row.put("brief", hire.brief);
            row.put("brain", hire.brain);
            row.put("model", hire.model);
            row.put("parentPlanId", labels.containsKey(hire.leadId) ? hire.leadId : "");
            row.put("elapsedMs", now - hire.startedAtMs);
            row.put("facts", facts(hire.planId, now, hire));
            List<String> calls = hire.progress.calls();
            int shownFrom = Math.max(0, calls.size() - CALLS_SHOWN);
            row.put("calls", List.copyOf(calls.subList(shownFrom, calls.size())));
            // each answer names the call it belongs to by its position in the calls shown; one whose call is not shown, or was not streamed, is left out
            List<java.util.Map<String, Object>> answers = new java.util.ArrayList<>();
            for (java.util.Map<String, String> kept : hire.facts.answers) {
                int at = Integer.parseInt(kept.getOrDefault("callIndex", "-1")) - shownFrom;
                if (at >= 0) {
                    java.util.Map<String, Object> shown = new java.util.LinkedHashMap<>(kept);
                    shown.put("callIndex", at);
                    answers.add(shown);
                }
            }
            row.put("answers", answers);
            rows.add(row);
        }
        return rows;
    }

    /**
     * The hires of one chat that have ended recently, with how each ended (C1b R4): the panel ends a card drawn from the engine's list whose
     * end event it missed, so no card stays working after its hire is gone. Bounded as the kept reports are.
     */
    public synchronized List<java.util.Map<String, Object>> endedOf(String sessionId) {
        List<java.util.Map<String, Object>> rows = new java.util.ArrayList<>();
        if (sessionId == null || sessionId.isEmpty()) {
            return rows;
        }
        for (com.fasterxml.jackson.databind.JsonNode answer : finished.values()) {
            String plan = answer.path("plan").asText("");
            if (plan.isEmpty() || !rootOf(plan).equals(sessionId) || unread.containsKey(plan)) {
                continue;
            }
            java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("planId", plan);
            row.put("state", HireOutcome.stateOf(HireOutcome.reasons(answer)));
            rows.add(row);
        }
        return rows;
    }

    /** Keeps the counts of the last run_tests of the hire whose plan made the call (Phase 1b H3), which its facts show and its claims are held to. */
    public void noteTestResult(String callerId, int total, int passed, int failed) {
        for (Running hire : running) {
            if (callerId != null && !callerId.isEmpty() && callerId.equals(hire.planId)) {
                hire.facts.lastTests = new TestCounts(total, passed, failed);
            }
        }
    }

    /** The counts of one run_tests, kept together so a reader never mixes two runs (C1b R1). */
    record TestCounts(int total, int passed, int failed) {
    }

    /** One run of a lead's declared check between its turns: which check of how many, its tool, whether it passed and why not (C1b round 2). */
    record CheckResult(int number, int of, String tool, boolean passed, String why) {
    }

    /**
     * Keeps how the declared check the engine just ran for this lead came out (Phase 1b H3, C1b round 2): a lead's checks run between its turns,
     * so its facts say the last result while it still works, and not only when it ends.
     */
    public void noteCheck(String planId, int number, int of, String tool, boolean passed, String why) {
        for (Running hire : running) {
            if (planId != null && !planId.isEmpty() && planId.equals(hire.planId)) {
                hire.facts.lastCheck = new CheckResult(number, of, tool == null ? "" : tool, passed, why == null ? "" : why);
            }
        }
    }

    /** How long a working hire may go without its first STEP line before its facts say the kick-off is missing (Phase 1b, row 1b.2). */
    static final long KICK_OFF_MS = 120_000;

    /** What a claim the engine found contradicted by what ran begins with, so it is counted and shown alike. */
    static final String NOT_BACKED = "claim not backed: ";

    /** Reads how many of a plan's steps have passed and how many it has, as {passed, total}; none for a plan the ledger does not hold. */
    private volatile java.util.function.Function<String, Optional<int[]>> stepsReader = planId -> Optional.empty();

    /** Installs where the passed steps of a hire's plan are read from: the engine's plan ledger (Phase 1b H3), given by whoever holds it. */
    public void readStepsWith(java.util.function.Function<String, Optional<int[]>> reader) {
        stepsReader = reader == null ? planId -> Optional.empty() : reader;
    }

    /** How many of this plan's steps passed, and how many it has; none for a plan with no steps or no plan. */
    private Optional<int[]> stepsOf(String planId) {
        if (planId == null || planId.isEmpty()) {
            return Optional.empty();
        }
        try {
            return stepsReader.apply(planId).filter(steps -> steps.length == 2 && steps[1] > 0);
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    /**
     * What the engine makes of an agent's own words (Phase 1b H4): a claim about its tests or its plan steps that what ran contradicts is
     * marked not backed; one that agrees is marked backed; words that name nothing the engine can check are the agent's opinion.
     */
    static String claimOf(String says, TestCounts tests, Optional<int[]> steps) {
        Optional<String> wrong = tests == null ? Optional.empty() : claimAgainstTests(says, tests.total(), tests.failed());
        if (wrong.isEmpty() && steps.isPresent()) {
            wrong = claimAgainstSteps(says, steps.get()[0], steps.get()[1]);
        }
        if (wrong.isPresent()) {
            return wrong.get();
        }
        String words = says == null ? "" : says.toLowerCase(java.util.Locale.ROOT);
        boolean aboutTests = tests != null && words.matches("(?s).*\\b(tests?|suite)\\b.*");
        boolean aboutSteps = steps.isPresent() && words.matches("(?s).*\\bsteps?\\b.*");
        return aboutTests || aboutSteps ? "backed: what it says of its " + (aboutTests ? "tests" : "steps") + " agrees with what ran"
            : "opinion: it names nothing the engine can check";
    }

    /** Whether an agent's words about its plan steps agree with the ledger; a mismatch is named. */
    static Optional<String> claimAgainstSteps(String says, int passed, int total) {
        String words = says == null ? "" : says.toLowerCase(java.util.Locale.ROOT);
        if (words.matches("(?s).*\\ball (the |my )?steps\\b.{0,30}\\b(done|passed|complete|green)\\b.*") && passed < total) {
            return Optional.of(NOT_BACKED + "it says all steps are done; the ledger has " + passed + " of " + total + " passed");
        }
        java.util.regex.Matcher step = java.util.regex.Pattern.compile("\\bstep (\\d+)\\b.{0,30}\\b(done|passed|complete|green)\\b").matcher(words);
        while (step.find()) {
            int named = Integer.parseInt(step.group(1));
            if (named > passed && named <= total) {
                return Optional.of(NOT_BACKED + "it says step " + named + " is done; the ledger has " + passed + " of " + total + " passed");
            }
        }
        return Optional.empty();
    }

    /**
     * Whether a stop has reached the running hire with this plan id, so a call that hire's thread is serving, such as a lead's wait in
     * {@code hire_wait}, can end instead of running on after the stop interrupted only the hire's own thread (28hb-190).
     */
    public boolean hasBeenStopped(String planId) {
        if (planId == null || planId.isEmpty()) {
            return false;
        }
        for (Running hire : running) {
            if (planId.equals(hire.planId) && stopped.contains(hire.thread)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The person sent a message to a chat (28hb-227): the names of its hires begin again from the first name of the chat's sequence, so the
     * same few names return message after message. The key is reduced to the chat it traces back to, as {@link #begin} reduces it before it
     * draws a name. A hire still running keeps its name, and {@link #begin} does not give that name to another hire.
     *
     * @param chatKey the id of the chat, or of a caller that traces back to it
     */
    public void messageBegins(String chatKey) {
        HireNames.shared().restart(rootOf(chatKey));
    }

    /** The next name of this chat's sequence that no running hire carries (28hb-227): after a restart the sequence meets names that still run. */
    private String nextFreeName(String chat) {
        String name = HireNames.shared().assign(chat);
        while (carriedByRunningHire(name)) {
            name = HireNames.shared().assign(chat);
        }
        return name;
    }

    private boolean carriedByRunningHire(String name) {
        return running.stream().anyMatch(other -> other.name.equals(name));
    }

    /**
     * The one roll-up of what the hires below a lead used (28hb-230): every hire below it at any depth, each once. The ended hires, with what they
     * carried from below, are the lead's ledger ({@link #usedUnder}); to it are added each hire below the lead that has not ended, as one hire with
     * the cost its brain reported so far, and what has ended under that hire, so a lead's figure is never smaller than its hire's own cost plus the
     * hires below that hire. None when no hire has begun under the lead.
     */
    public java.util.Optional<HireTotals> rolledUpUnder(String leadPlanId) {
        String lead = leadPlanId == null ? "" : leadPlanId;
        synchronized (routing) {
            java.util.Optional<HireTotals> ledger = usedUnder(lead);
            HireTotals total = ledger.orElse(new HireTotals(0, 0, 0, 0, 0, 0, 0, 0));
            boolean any = ledger.isPresent();
            long now = System.currentTimeMillis();
            for (Running hire : running) {
                if (hire.planId.isEmpty() || hire.reported || countedPlans.contains(hire.planId) || !isUnder(hire, lead)) {
                    continue;
                }
                java.util.OptionalDouble cost = hire.progress.costUsd();
                total = total.plus(new HireTotals(1, cost.orElse(0), cost.isPresent() ? 0 : 1, now - hire.startedAtMs, 0, 1, 0, 0));
                HireTotals under = below.get(hire.planId);
                if (under != null) {
                    total = total.plus(under);
                }
                any = true;
            }
            return any ? java.util.Optional.of(total) : java.util.Optional.empty();
        }
    }

    /**
     * Records that the call of this id, opened by the hire running on the current thread, has ended, as the brain's stream said it completed or
     * failed (28hb-231): its facts then show no current call. A call it never kept under that id, and a thread running no hire, are ignored.
     *
     * @param id the call's id as the brain streamed it
     */
    public void noteToolCallEnd(String id) {
        for (Running hire : running) {
            java.util.Map.Entry<Integer, String> line = hire.thread == Thread.currentThread() ? hire.lines.get(id) : null;
            if (line != null) {
                hire.endedCalls.add(line.getKey());
            }
        }
    }

    /**
     * Narrows the claim of a running hire to exactly these files (28hb-234 F1), the other way round from {@link #widen}: only the hire's lead,
     * or a hire or principal above it, may. A path the hire holds that no given path covers (equal, or under a given folder) is dropped, and
     * freed for other hires. Refused, nothing changed, when a hire under this hire holds a claim that overlaps a dropped path, naming that
     * holder, and when a given path is not inside what the hire holds now, since narrowing only shrinks.
     *
     * @param callerId the caller asking, which must be above the hire
     * @param planId   the plan id of the hire whose claim shrinks
     * @param files    the absolute paths of the files or folders the hire keeps
     * @return the refusal, or empty when the claim was narrowed
     */
    public synchronized Optional<String> narrow(String callerId, String planId, java.util.Collection<String> files) {
        Running hire = null;
        for (Running candidate : running) {
            if (planId != null && !planId.isEmpty() && planId.equals(candidate.planId)) {
                hire = candidate;
            }
        }
        if (hire == null) {
            return Optional.of("no running hire has the plan id " + planId);
        }
        boolean above = false;
        String issuer = hire.leadId;
        for (int steps = 0; steps < 16 && !issuer.isEmpty() && !above; steps++) {
            above = issuer.equals(callerId);
            issuer = issuedBy.getOrDefault(issuer, "");
        }
        if (!above) {
            return Optional.of("only the lead of hire " + planId + " (" + (hire.leadId.isEmpty() ? "nobody" : hire.leadId)
                + ") or one above it widens its claim");
        }
        java.util.Set<String> kept = new java.util.LinkedHashSet<>();
        for (String name : files) {
            if (name != null && !name.isBlank()) {
                kept.add(name.strip());
            }
        }
        java.util.List<String> heldPaths = hire.claims.stream().filter(claim -> !claim.startsWith("sprint:")).toList();
        for (String given : kept) {
            String givenForm = org.jawata.mcp.access.CallPlaces.comparable(given);
            if (heldPaths.stream().map(org.jawata.mcp.access.CallPlaces::comparable).noneMatch(held -> givenForm.equals(held) || givenForm.startsWith(held + "/"))) {
                return Optional.of(given + " is not inside the claims of hire " + planId + " (" + String.join(", ", hire.claims)
                    + "); narrow only shrinks a claim: use widen to add a path");
            }
        }
        for (String held : heldPaths) {
            String heldForm = org.jawata.mcp.access.CallPlaces.comparable(held);
            if (kept.stream().map(org.jawata.mcp.access.CallPlaces::comparable).anyMatch(given -> heldForm.equals(given) || heldForm.startsWith(given + "/"))) {
                continue;
            }
            for (Running holder : running) {
                if (holder == hire || !isAncestorOf(hire, holder)) {
                    continue;
                }
                for (String underClaim : holder.claims) {
                    String underForm = org.jawata.mcp.access.CallPlaces.comparable(underClaim);
                    if (heldForm.equals(underForm) || heldForm.startsWith(underForm + "/") || underForm.startsWith(heldForm + "/")) {
                        return Optional.of("narrow would drop " + held + ", which overlaps " + underClaim + ", held by " + labelOfHire(holder)
                            + (holder.planId.isEmpty() ? "" : " (hire " + holder.planId + ")") + ", a hire under hire " + planId);
                    }
                }
            }
        }
        java.util.Set<String> narrowed = new java.util.LinkedHashSet<>(kept);
        hire.claims.stream().filter(claim -> claim.startsWith("sprint:")).forEach(narrowed::add);
        hire.claims = java.util.Set.copyOf(narrowed);
        hire.claimedAtMs = System.currentTimeMillis();
        claimWatchers.forEach(Runnable::run);
        return Optional.empty();
    }

    /**
     * Gives the lead of a running hire an instruction (28hb-234 F2): a working turn it does with its own tools, not an answer-only ask. Only
     * the hire's own lead, or a hire or principal above it, may. It travels on the lead's question queue: a waiting lead is given the turn at
     * once, one inside a turn gets it after that turn. A running hire that is no lead takes it the same way while its run takes turns
     * (28h-bugfixes 2e W12): at once while it waits for a command of its own, else after its turn. Refused, nothing delivered, when no running
     * hire has the plan id, the caller is not above it, the text is blank, the hire is no lead and its run takes no instruction (its brain
     * runs once, or its run is ending), or a lead's run has ended.
     *
     * @param callerId the caller instructing, which must be above the hire
     * @param planId   the plan id of the lead hire to instruct
     * @param text     what the lead is told to do
     * @return the refusal, or empty when the instruction was delivered
     */
    public synchronized Optional<String> instruct(String callerId, String planId, String text) {
        Running hire = null;
        for (Running candidate : running) {
            if (planId != null && !planId.isEmpty() && planId.equals(candidate.planId)) {
                hire = candidate;
            }
        }
        if (hire == null) {
            return Optional.of("no running hire has the plan id " + planId);
        }
        boolean above = false;
        String issuer = hire.leadId;
        for (int steps = 0; steps < 16 && !issuer.isEmpty() && !above; steps++) {
            above = issuer.equals(callerId);
            issuer = issuedBy.getOrDefault(issuer, "");
        }
        if (!above) {
            return Optional.of("only the lead of hire " + planId + " (" + (hire.leadId.isEmpty() ? "nobody" : hire.leadId)
                + ") or one above it widens its claim");
        }
        if (text == null || text.isBlank()) {
            return Optional.of("an instruction needs a text");
        }
        Inbox inbox = inboxes.get(planId);
        if (inbox == null) {
            // 2e W12: a running hire that is no lead takes an instruction between its turns, while its run takes any
            java.util.Deque<String> waiting = workerInstructions.get(planId);
            if (waiting == null) {
                return Optional.of("hire " + planId + " has no inbox and takes no instruction now: it is no lead, and its brain runs once or its"
                    + " run is ending. Give the correction when its report has come: it then continues that worker");
            }
            waiting.add(instructionForAWorker(seatOfCaller(callerId).orElse("main"), text));
            return Optional.empty();
        }
        if (inbox.ask(Question.instruction(seatOfCaller(callerId).orElse("main"), text)) == Delivery.REFUSED) {
            return Optional.of("hire " + planId + " cannot be instructed: its run has ended");
        }
        return Optional.empty();
    }

    /**
     * The instructions that wait for running hires that are no leads (28h-bugfixes 2e W12, D13 item 6), by plan id, each as the turn the hire
     * is given, in the order they came. A hire's run opens its place when it starts and takes from it between its turns; a hire with no place
     * takes no instruction, and {@link #instruct} says so.
     */
    private final java.util.Map<String, java.util.Deque<String>> workerInstructions = new java.util.HashMap<>();

    /** The turn a running hire that is no lead is given for an instruction (2e W12): a working turn, after which it goes on with its own work. */
    static String instructionForAWorker(String asker, String text) {
        return "INSTRUCTION. " + asker + " tells you:\n\"" + text.strip() + "\"\n"
            + "Do it now, with your own tools: this is a working turn, and it comes before the rest of your work. Then go on with what your brief"
            + " still asks, and give your whole answer when all of it is done.";
    }

    /** Opens the place the instructions for this running hire wait in (2e W12); its run ends the taking with {@link #takeInstructionOrEnd}. */
    public synchronized void takesInstructions(String planId) {
        if (planId != null && !planId.isEmpty()) {
            workerInstructions.putIfAbsent(planId, new java.util.ArrayDeque<>());
        }
    }

    /** Whether an instruction waits for this hire (2e W12), so a hire that waits for a command of its own stops waiting and takes it. */
    public synchronized boolean hasInstruction(String planId) {
        java.util.Deque<String> waiting = workerInstructions.get(planId);
        return waiting != null && !waiting.isEmpty();
    }

    /** The next instruction that waits for this hire, as the turn it is given, taken out (2e W12); empty when none waits. */
    public synchronized Optional<String> takeInstruction(String planId) {
        java.util.Deque<String> waiting = workerInstructions.get(planId);
        Optional<String> taken = waiting == null ? Optional.empty() : Optional.ofNullable(waiting.poll());
        // 2e W19 (D13 item 9): an instruction its lead gives a worker while it runs is a new arrival of that agent, a correction; what it
        // reads from here on is counted under it
        taken.ifPresent(instruction -> ReadRecord.shared().instructed(planId));
        return taken;
    }

    /**
     * The next instruction that waits for this hire, or, when none waits, the end of its taking any (2e W12): asked by a run that is about to
     * end. From the moment it answers empty an instruction for the hire is refused, so none is accepted that no turn would read.
     */
    public synchronized Optional<String> takeInstructionOrEnd(String planId) {
        Optional<String> next = takeInstruction(planId);
        if (next.isEmpty()) {
            workerInstructions.remove(planId);
        }
        return next;
    }

    /**
     * Ends this hire's taking of instructions whatever waits (2e W12): its run ended without a last look, because its brain was stopped or
     * is gone. Answers the instructions that were accepted and that no turn read, so the run can say so.
     */
    public synchronized List<String> endInstructions(String planId) {
        java.util.Deque<String> waiting = workerInstructions.remove(planId);
        return waiting == null ? List.of() : List.copyOf(waiting);
    }

    /** How many ended hires are kept for a correction; the oldest goes first. */
    private static final int CONTINUABLES_KEPT = 500;

    private final java.util.Map<String, EndedWork> continuables = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, EndedWork> eldest) {
            return size() > CONTINUABLES_KEPT;
        }
    });

    /** Keeps what a correction needs to continue the ended hire with this plan id. */
    public void keepForACorrection(String planId, EndedWork kept) {
        continuables.put(planId, kept);
    }

    /**
     * Whether a caller may correct the work of a hire this lead led: the lead itself, or a hire or principal above it, found by walking
     * up who issued whom from the lead, as {@link #instruct} does for a running hire.
     */
    public synchronized boolean leadsOrIsAbove(String callerId, String leadId) {
        String issuer = leadId == null ? "" : leadId;
        for (int steps = 0; steps < 16 && !issuer.isEmpty(); steps++) {
            if (issuer.equals(callerId)) {
                return true;
            }
            issuer = issuedBy.getOrDefault(issuer, "");
        }
        return false;
    }

    /**
     * Keeps what one update of a call the hire on the current thread opened says of it (28h-C26-25): its status when it is {@code completed},
     * {@code failed} or {@code in_progress}, the diff content block, and the output text ({@code rawOutput} when it is text, else the text
     * of the content blocks). A part an earlier update gave stays when this one gives none. The call's line is not touched; a call never kept
     * under that id and a thread running no hire are ignored.
     *
     * @param id     the call's id as the brain streamed it
     * @param update the {@code tool_call_update} as the brain streamed it
     */
    public void noteCallUpdate(String id, com.fasterxml.jackson.databind.JsonNode update) {
        String status = update.path("status").asText("");
        Optional<String> kept = Set.of("completed", "failed", "in_progress").contains(status) ? Optional.of(status) : Optional.empty();
        Optional<CallDetail.Diff> diff = Optional.empty();
        StringBuilder blockText = new StringBuilder();
        for (com.fasterxml.jackson.databind.JsonNode block : update.path("content")) {
            if ("diff".equals(block.path("type").asText())) {
                diff = Optional.of(new CallDetail.Diff(block.path("path").asText(""),
                    block.path("oldText").isTextual() ? block.path("oldText").asText() : null, block.path("newText").asText("")));
            } else if ("text".equals(block.path("content").path("type").asText())) {
                blockText.append(blockText.length() > 0 ? "\n" : "").append(block.path("content").path("text").asText(""));
            }
        }
        String raw = update.path("rawOutput").isTextual() ? update.path("rawOutput").asText() : "";
        Optional<String> output = !raw.isEmpty() ? Optional.of(raw) : blockText.length() > 0 ? Optional.of(blockText.toString()) : Optional.empty();
        if (kept.isEmpty() && diff.isEmpty() && output.isEmpty()) {
            return;
        }
        CallDetail now = new CallDetail(kept, diff, output);
        for (Running hire : running) {
            java.util.Map.Entry<Integer, String> line = hire.thread == Thread.currentThread() ? hire.lines.get(id) : null;
            if (line != null) {
                hire.details.merge(line.getKey(), now, (earlier, later) -> new CallDetail(later.status().isPresent() ? later.status() : earlier.status(),
                    later.diff().isPresent() ? later.diff() : earlier.diff(), later.output().isPresent() ? later.output() : earlier.output()));
            }
        }
    }

    /**
     * What the running hire of this seat for this brief has kept of its calls beyond their lines (28h-C26-25), by the call's position among
     * {@link Progress#calls()}; a call no update said anything about has no entry. Empty when no such hire is running.
     */
    public java.util.Map<Integer, CallDetail> callDetails(String seat, String brief) {
        for (Running hire : running) {
            if (hire.seat.equals(seat) && hire.brief.equals(normal(brief))) {
                return java.util.Map.copyOf(hire.details);
            }
        }
        return java.util.Map.of();
    }

    /**
     * Whether the hire of this plan has ended and a later hire was issued with {@code fixes} naming it (28i R-A5b, TB1): no running hire has
     * this plan id, and {@link #noteFixes} recorded a link naming it. It reads no judgement: accepted-with-fix is also written for a lead's
     * commit by plan id and for the person's answer, neither of which names a later hire. Read-only: it records nothing.
     *
     * @param planId the engine plan id of the hire that owned a plan; none, or blank, is not superseded
     */
    public boolean isSupersededByFix(String planId) {
        if (planId == null || planId.isEmpty() || isRunningPlan(planId)) {
            return false;
        }
        return fixedByPlan.containsKey(planId);
    }

    /** The corrected plan id to the plan id of the hire whose {@code fixes} named it; in memory only, the first hire to name a plan keeps it. */
    private final java.util.Map<String, String> fixedByPlan = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Records that a hire issued with {@code fixes} naming {@code correctedPlanId} has the plan {@code fixingPlanId} (28i R-A5b). Written once
     * where the hire opens its plan; a plan already named keeps its first link, and a blank id on either side records nothing.
     *
     * @param correctedPlanId the plan id the hire's {@code fixes} names
     * @param fixingPlanId the plan id of the hire that names it
     */
    public void noteFixes(String correctedPlanId, String fixingPlanId) {
        if (correctedPlanId == null || correctedPlanId.isBlank() || fixingPlanId == null || fixingPlanId.isBlank()) {
            return;
        }
        fixedByPlan.putIfAbsent(correctedPlanId.strip(), fixingPlanId.strip());
    }

    /**
     * The plan id of the hire whose {@code fixes} named this plan, as {@link #noteFixes} recorded it; empty when no hire named it.
     *
     * @param correctedPlanId the plan id a hire may have corrected
     */
    public Optional<String> fixedBy(String correctedPlanId) {
        return correctedPlanId == null ? Optional.empty() : Optional.ofNullable(fixedByPlan.get(correctedPlanId.strip()));
    }

    /**
     * Whether a plan's owner is a hire that has ended (28h-bugfixes H17): its id is a hire's plan id and no hire of that plan runs. A session's
     * id and an empty owner are never taken for an ended hire.
     */
    public boolean ownerHasEnded(String owner) {
        return owner != null && owner.startsWith("plan-") && !isRunningPlan(owner);
    }

    /**
     * What is kept of the ended hire with this plan id, whether it ended clean or not and whether it reached its context size or not (28h-bugfixes
     * 2f S6): the rule that decides how a correction goes on is {@link EndedWork#continuedBy}. Empty when nothing is kept.
     */
    public java.util.Optional<EndedWork> endedWorkOf(String planId) {
        return Optional.ofNullable(planId == null ? null : continuables.get(planId));
    }

    /** The plan ids of ended hires whose report has been handed to a successor. */
    private final java.util.Set<String> handoverGiven = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Whether the report of the ended hire with this plan id is still to be handed to its successor (2f S6 (d)): true the first time it is asked
     * for a plan id and false for every later time, so the handover is given once.
     *
     * @param planId the plan id of the hire that reached its size
     * @return true the first time, false after that
     */
    public boolean handsOverOnce(String planId) {
        return handoverGiven.add(planId);
    }
}
