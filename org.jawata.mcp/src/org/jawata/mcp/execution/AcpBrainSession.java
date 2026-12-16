package org.jawata.mcp.execution;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.access.AccessPolicy;
import org.jawata.mcp.access.LookupDriver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The engine as an ACP client (Sprint 28h, S6, D1, D4, D28): one prompt run in a brain that speaks the Agent Client Protocol, over the
 * brain's stdio. It is the second way a brain is hired, beside {@link HiredBrain}'s per-vendor command lines, and it answers the same
 * {@link HiredBrain.Outcome}, so what reads an outcome does not care which way the brain was reached.
 *
 * <p><b>What a brain is given.</b> The resident as its one tool server, over HTTP with the resident's key, when the brain says it can
 * attach one; and the seat's allowlist, which is enforced where ACP lets a client enforce it: every {@code session/request_permission}
 * is answered by the allowlist, a tool the seat does not list is rejected, and an empty allowlist rejects every tool. A brain that
 * never asks permission for a tool is not bounded by this (measured in S2: a brain under the user's own pre-tool hooks never asks),
 * which is why the outcome names every tool call the brain made and the caller classifies them.</p>
 *
 * <p><b>Resume (D4).</b> Given the session id of an earlier run and a brain that advertises {@code loadSession}, the earlier session is
 * loaded instead of a new one opened, so a second hire of the same seat knows what the first saw. The history the brain replays while
 * loading is not collected as this run's answer. A brain that cannot load a session gets a new one, and the outcome carries the new id.</p>
 */
public final class AcpBrainSession {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int STDERR_TAIL_LIMIT = 8_192;
    private static final int METHOD_NOT_FOUND = -32601;
    /**
     * What each brain program's session offered as models the last time one opened: the engine's one catalogue of them (Sprint 28k, Stage 25m).
     * The chat's own session writes it as it opens, so a settings screen that reads it lists what the chat's brain offered.
     */
    private static final Map<Program, List<Model>> OFFERED = new java.util.concurrent.ConcurrentHashMap<>();

    /** The usual ways a brain says its user is not logged in: they decide whether the person is told how to connect it. */
    private static final java.util.regex.Pattern LOGIN_WORDS = java.util.regex.Pattern.compile(
        "authenticat|unauthorized|\\blog(ged|ging)?[ -]?(in|into|out)\\b|\\bsign(ed|ing)?[ -]?(in|into)\\b|credential|api[ _-]?key|token (has )?expired",
        java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Stands in every account of a brain that could not be loaded, so the chat can tell it from a run that failed (28h-bugfixes 1a M6). */
    public static final String NOT_LOADED = "could not be loaded: ";

    /** Whether what a brain said when it refused means its user must log in first. */
    public static boolean asksForLogin(String refusal) {
        return LOGIN_WORDS.matcher(refusal).find();
    }

    private AcpBrainSession() {
    }

    /**
     * The models this program's session offered the last time one of its sessions opened in this engine, in the order it listed them.
     *
     * @param program the brain program
     * @return the models, empty in the optional when no session of it has opened yet
     */
    public static Optional<List<Model>> offeredBy(Program program) {
        return Optional.ofNullable(OFFERED.get(program));
    }

    /**
     * The program a setting names: {@code {"command":[...],"env":{...}}}. None when the text is not a command line (a setting that is wrong
     * names no brain). The one reader of that form, for the principal's brain, the reviewer's and every hired seat's.
     *
     * @param setting the setting text
     * @param brain   the brain id the program runs as, whose adapter the session asks about the program's rules; empty when none is known
     */
    public static Optional<Program> parseProgram(String setting, String brain) {
        try {
            JsonNode root = JSON.readTree(setting);
            List<String> command = new ArrayList<>();
            root.path("command").forEach(part -> command.add(part.asText()));
            if (command.isEmpty()) {
                return Optional.empty();
            }
            Map<String, String> env = new LinkedHashMap<>();
            root.path("env").properties().forEach(entry -> env.put(entry.getKey(), entry.getValue().asText()));
            return Optional.of(new Program(command, env, brain == null ? "" : brain));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * The program one brain has in a registry setting: {@code {"<brain>":{"command":[...],"env":{...}},...}}, where the brain is named the
     * way its dialect names itself. None when the text is not JSON, the brain has no entry, or its entry is not a command line.
     */
    public static Optional<Program> programFor(String registry, String brain) {
        try {
            JsonNode entry = JSON.readTree(registry).path(brain);
            return entry.isObject() ? parseProgram(entry.toString(), brain) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * The brains a registry setting gives a program, in the order it names them.
     *
     * @param registry the brain registry setting
     * @return the names, empty when the text is not JSON or names none
     */
    public static List<String> brainsWithAProgramIn(String registry) {
        List<String> named = new ArrayList<>();
        try {
            JSON.readTree(registry == null || registry.isBlank() ? "{}" : registry).fieldNames()
                .forEachRemaining(id -> programFor(registry, id).ifPresent(program -> named.add(id)));
        } catch (IOException unreadable) {
            // a registry that is not JSON names no brain; the hire path refuses it in its own words
        }
        return named;
    }

    /**
     * The model a command line is given for a model a seat names: a name the kept catalogue holds becomes its value, any other model, and a
     * brain the registry names no program for, is passed as it is.
     *
     * @param registry the brain registry setting
     * @param brain    the brain
     * @param model    the model the seat names, or null for the brain's own
     * @return the model for the command line, or null
     */
    public static String commandLineModelIn(String registry, String brain, String model) {
        if (model == null || model.isBlank()) {
            return model;
        }
        String named = model.strip();
        String fromCatalogue = programFor(registry, brain).flatMap(AcpBrainSession::offeredBy)
            .flatMap(offered -> offered.stream().filter(one -> one.name().equalsIgnoreCase(named)).findFirst())
            .map(Model::value)
            .orElse(null);
        if (fromCatalogue != null) {
            return fromCatalogue;
        }
        // A session catalogue's value wins when one is held. With none held, the value is what the program's adapter makes of the name.
        return SeatHire.Brain.named(brain).map(SeatHire.Brain::adapter).orElse(AcpAdapter.NEUTRAL).commandLineModel(named);
    }

    /**
     * The models one brain of a registry offers: what the chat's own session of it offered, or, when none has opened yet, a session opened here
     * and closed again.
     *
     * @param registry the brain registry setting
     * @param brain    the brain
     * @return the models in the order the brain listed them
     * @throws IllegalArgumentException when the registry names no program for the brain
     * @throws java.io.UncheckedIOException when the brain's adapter cannot be started
     */
    public static List<Model> modelsOfferedIn(String registry, String brain) {
        Program program = programFor(registry, brain)
            .orElseThrow(() -> new IllegalArgumentException("The brain registry names no program for " + brain + "."));
        return offeredBy(program).orElseGet(() -> {
            try {
                Conversation session = Conversation.start(org.jawata.core.host.HostProcesses.system(), program, HireSite.in(listingFolder()), null,
                    List.of(), Optional.empty(), HiredBrain.Ceilings.of(java.time.Duration.ofSeconds(60)), OwnTools.KEPT);
                try {
                    return session.models();
                } finally {
                    session.close();
                }
            } catch (IOException failed) {
                throw new java.io.UncheckedIOException(brain + "'s adapter could not be started: " + failed.getMessage(), failed);
            }
        });
    }

    /**
     * The one folder a model listing opens its brain in, kept between listings (28h-C26-7). Claude and Cursor each keep a record per folder a
     * session was opened in, under the person's home, in a layout this engine does not own and cannot remove for every program, so a fresh folder
     * for every listing left one record behind for every listing. One named folder is one record, reused; it is named for the user so that
     * another user's folder of the name is never used, and it is made again when something removed it.
     */
    static java.nio.file.Path listingFolder() throws IOException {
        java.nio.file.Path folder = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "jawata-models-" + System.getProperty("user.name"));
        java.nio.file.Files.createDirectories(folder);
        return folder;
    }

    /**
     * The test of the model a seat names, through the program the registry names for the brain (28h-bugfixes 2e W20c): the engine's own
     * question about a brain, not a hire. Nothing when the registry names no program for the brain, and the caller then has no agent session
     * to ask. The registry is read here, with the other questions about a brain's program, and by no caller of its own.
     */
    static Optional<BrainRoster.Probe> modelTestIn(String registry, String brain, String model) {
        return programFor(registry, brain).map(program -> TimedProbe.modelTest(program, brain, model));
    }

    /** Times a prompt through the program the registry names for a brain (28h z93): the engine's own question about a brain, not a hire. */
    static java.util.List<java.util.Map<String, Object>> timedRunsIn(String brain, String model, String prompt,
            int repeat, boolean keepRunning, String registry) {
        Program program = programFor(registry, brain)
            .orElseThrow(() -> new IllegalArgumentException("The brain registry names no program for " + brain + "."));
        try {
            return TimedProbe.run(program, model, prompt, repeat, keepRunning);
        } catch (TimedProbe.FailedAfterStart failed) {
            // 28h-bugfixes K9 (z169): the program had started, so the sentence below, which names the start, would send its reader to the wrong place.
            throw new java.io.UncheckedIOException(brain + "'s program failed after it had started: " + failed.getMessage(), failed);
        } catch (java.io.IOException failed) {
            throw new java.io.UncheckedIOException(brain + "'s adapter could not be started: " + failed.getMessage(), failed);
        }
    }

    /**
     * What it takes to start a brain that speaks ACP: the command line the brain's own installation defines, and the variables it needs
     * beyond the resident's. Per brain, never per call.
     */
    public record Program(List<String> command, Map<String, String> environment, String brain) {

        /** A program of no known brain (a test's stand-in agent): the neutral adapter answers for it, and no program's rule applies. */
        public Program(List<String> command, Map<String, String> environment) {
            this(command, environment, "");
        }

        /** The same program as the brain {@code named} runs it: the one whose adapter the session asks about the rules of the program. */
        public Program named(String named) {
            return new Program(command, environment, named);
        }

        /** The adapter of this program: the one place its rules are asked. */
        public AcpAdapter adapter() {
            return SeatHire.Brain.named(brain).map(SeatHire.Brain::adapter).orElse(AcpAdapter.NEUTRAL);
        }
    }

    /**
     * One model a brain offers for its session: the {@code value} the brain's own model option takes, and the {@code name} a person reads. They
     * differ (Cursor's agent offers {@code grok-4.5[effort=high,fast=true]} as "grok-4.5"), and the value is the one that is sent back.
     */
    public record Model(String value, String name) {
    }

    /**
     * What asking a session for a model came to: whether it was {@code moved}, the model it is on {@code now} (none when the brain offers no
     * models), the models the brain {@code offered}, and one sentence {@code said} for a person about what happened and why.
     */
    public record ModelChoice(boolean moved, Optional<Model> now, List<Model> offered, String said) {
    }

    /**
     * Whether a brain keeps its own tools that write files or run commands (28h D57 (j)). Measured 2026-11-17 on this machine
     * ({@code 28h-S22-evidence/s26-j-probe}): Claude's ACP adapter ran its shell and wrote a file without asking the client, and Cursor's agent
     * asked before its shell but wrote a file without asking, even with the client's own file writing offered. So a permission answer alone
     * bounds neither; what does is the Claude adapter's session option {@code disallowedTools}. Cursor's read-only "ask" mode bounds it too, and
     * hides every jawata tool with it (finding 28h-C26-18), so Cursor's agent is left in its normal mode and what a lead or the main seat writes
     * with its own editor outside the documents is read from its stream and flagged afterwards ({@link OwnWrites}, Stage 27 (z2)).
     */
    public enum OwnTools {
        /**
         * The brain keeps its own editors, not its shell (28h z31: a worker does not run a shell itself, it hands the command to jawata's
         * {@code shell} tool): a worker that changes code.
         */
        KEPT,
        /**
         * They are withheld: the session is opened with them disallowed, and every permission request for an edit or a command is refused,
         * whatever the allowlist says. A brain that offers no way to withhold them is not moved into a read-only mode, which would hide hire
         * with the rest; its own writes are flagged afterwards. The principal and a hired lead, which change no code.
         */
        WITHHELD
    }

    /**
     * The Claude adapter's own tools that write a file or run a command, withheld through its {@code disallowedTools} option; with them its
     * helper agents ({@code Task}, {@code Agent}), which carry editors of their own (seen 2026-11-17: the principal, its editors withheld, tried to
     * hand the edit to one).
     */
    static final List<String> OWN_WRITERS = java.util.stream.Stream.concat(ProgramOwnTools.EDITORS.stream(), ProgramOwnTools.SHELL.stream()).sorted().toList();

    /**
     * The Claude adapter's own shell, withheld from every brain, a worker's too (28h z31), and its own agents (28h-bugfixes H34, his order
     * 2026-12-05: "Then we need to fucking switch that off"): an agent the brain starts itself works outside jawata's hierarchy, and its report
     * reaches nobody once the brain's process ends.
     */
    static final List<String> OWN_SHELL = ProgramOwnTools.SHELL.stream().sorted().toList();

    /** The kinds of tool call ACP gives an edit or a command; a permission request for one is refused when the brain's own tools are withheld. */
    static final Set<String> WRITING_KINDS = Set.of("edit", "delete", "move", "execute");

    /**
     * The person's answer to one tool call of a brain (FX-E4): the host that can ask the person installs one with {@link #askThePersonWith}, and
     * the session puts a call of the resident's shell to it when the brain's program has no hook guard and the access policy asks.
     */
    public interface ToolAsker {

        /**
         * The person's answer for one tool call.
         *
         * @param toolCall the {@code toolCall} object of the brain's permission request
         * @return true to allow it, false to refuse it; empty when no person could be asked or none answered
         */
        Optional<Boolean> allows(JsonNode toolCall);
    }

    /** The name the resident's shell tool answers to ({@code ShellTool#getName}). */
    private static final String RESIDENT_SHELL = "shell";

    /** The installed asker, or null when no host can ask the person. */
    private static volatile ToolAsker asker;

    /** Where the access policy file is found; a test points it at a file of its own and puts the default back. */
    static volatile java.util.function.Supplier<Optional<java.nio.file.Path>> policyFile = org.jawata.mcp.access.AccessCheck::installedFile;

    /**
     * Installs the asker that puts a tool call to the person. The host installs one; the last install wins, and null removes it, after which
     * a call that would be asked about is refused.
     *
     * @param toAsk the asker, or null for none
     */
    public static void askThePersonWith(ToolAsker toAsk) {
        asker = toAsk;
    }

    /**
     * The asker now installed, so a host that closes can take its own away without removing a later host's.
     *
     * @return the installed asker, or null when none is installed
     */
    public static ToolAsker installedAsker() {
        return asker;
    }

    /**
     * Runs one prompt.
     *
     * @param host         the process boundary
     * @param program      how to start the brain
     * @param base         where it runs and with what environment
     * @param prompt       the brief
     * @param mcp          the resident's own endpoint, or null for a brain that is given no tool server
     * @param allowedTools the tools the seat may use, by bare name or by the name the brain shows; empty allows none
     * @param resume       the session id of an earlier run to continue, if any
     * @param ceilings     what the run may consume
     * @param onText       called with each piece of the brain's answer as it arrives, or null when only the finished outcome is wanted
     * @param onToolUpdate called with each {@code tool_call} and {@code tool_call_update} the brain streams, the moment it is read, so a
     *                     host sees the brain's tool calls as they happen; null when nobody is listening
     * @param onThinking   called with each {@code agent_thought_chunk} (thinking) and {@code plan} (a plan update) the brain streams, the
     *                     moment it is read, so a host sees them as they happen; null when nobody is listening
     * @param model        the model the seat names, by the value or the name its session offers; null or blank for the brain's own default
     * @param effort       the seat's reasoning effort, set on the session where the brain takes it; null for the brain's own default
     * @param ownTools     whether the brain keeps its own editors: a hire whose seat may not change code has them withheld, as a lead's are
     *                     (28hb-121: a hired spec auditor wrote a file with its program's own Write tool)
     * @throws IOException when the brain cannot be started, or offers models and none is the one named
     */
    public static HiredBrain.Outcome run(HostProcesses host, Program program, HireSite base, String prompt, SelfEndpoint mcp,
            List<String> allowedTools, Optional<String> resume, HiredBrain.Ceilings ceilings, Consumer<String> onText, Consumer<JsonNode> onToolUpdate, Consumer<JsonNode> onThinking, String model, String effort, OwnTools ownTools) throws IOException, InterruptedException {
        return run(host, program, base, prompt, mcp, listing(allowedTools), resume, ceilings, onText, onToolUpdate, onThinking, model, effort, ownTools);
    }

    /**
     * {@link #run} with the seat's tools stated as a question asked at every permission request, not a list copied at the start: a hire's
     * answer is its plan's allowance as it stands (the seat's tools and the gate of every step still ahead), so the permission answer, the tool
     * list and the call check cannot disagree about a tool. The other parameters are as {@link #run} takes them.
     *
     * @param allowed whether a tool name is on the seat's list; asked with the name the brain shows, its bare form and the resident tool it calls
     */
    public static HiredBrain.Outcome run(HostProcesses host, Program program, HireSite base, String prompt, SelfEndpoint mcp,
            java.util.function.Predicate<String> allowed, Optional<String> resume, HiredBrain.Ceilings ceilings, Consumer<String> onText, Consumer<JsonNode> onToolUpdate, Consumer<JsonNode> onThinking, String model, String effort, OwnTools ownTools) throws IOException, InterruptedException {
        return run(host, program, base, prompt, mcp, allowed, resume, ceilings, onText, onToolUpdate, onThinking, model, effort, ownTools,
            soFar -> Optional.empty());
    }

    /**
     * {@link #run} for a hire whose checks are asked at the end of each of its turns (28h-bugfixes 2e W11, D13 item 6): once a turn has ended and
     * no background command of the hire still runs, {@code stillOpen} is asked with the run so far, and what it names is told to the same
     * session as its next turn. Each thing is told once: one that was told before and is still open ends the run, and so does a brain that a
     * ceiling or the clock stopped, or that is gone. The tool-step ceiling is counted over all the turns, as a lead's is. The outcome is the
     * whole run's ({@link Turns}): the last turn's answer, with the tool steps, calls, time in tools and tokens of every turn.
     *
     * @param stillOpen what the run so far leaves open, asked at the end of a turn; empty when nothing is
     */
    public static HiredBrain.Outcome run(HostProcesses host, Program program, HireSite base, String prompt, SelfEndpoint mcp,
            java.util.function.Predicate<String> allowed, Optional<String> resume, HiredBrain.Ceilings ceilings, Consumer<String> onText, Consumer<JsonNode> onToolUpdate, Consumer<JsonNode> onThinking, String model, String effort, OwnTools ownTools,
            Function<HiredBrain.Outcome, Optional<StillOpen>> stillOpen) throws IOException, InterruptedException {
        Conversation conversation;
        try {
            // 28h-bugfixes 2e W5: this is a hire's session, so it is asked what a hire's is (no skill listing, no instruction files)
            conversation = Conversation.open(host, program, base, mcp, allowed, resume, ceilings, ownTools, true, mcp == null ? null : mcp.sessionId(), null);
        } catch (IOException e) {
            throw new IOException("The brain " + NOT_LOADED + e.getMessage(), e);
        }
        Turns turns = new Turns();
        String owner = base.environment().getOrDefault(HireProcesses.VARIABLE, "");
        List<String> unread = List.of();
        try {
            conversation.onModel(model);
            conversation.onEffort(effort);
            // 2e W12: from here on the hire's lead can give it an instruction, which it takes between its turns
            HireRegistry.shared().takesInstructions(owner);
            Set<String> told = new HashSet<>();
            String next = prompt;
            HiredBrain.Ceilings forTurn = ceilings;
            while (next != null) {
                conversation.turn(next, List.of(), forTurn, onText, onToolUpdate, onThinking);
                turns.add(conversation.outcome());
                next = null;
                // 28h-bugfixes H30, his word 2026-12-05 (*"jawata is the agent"*): a hire that ends its turn while a command it started in the
                // background still runs is not finished. It waits, its card says on what, and the command's end comes to it as its next turn.
                while (!owner.isEmpty() && !conversation.lost()) {
                    // 2e W12: an instruction of its lead comes first, whether it came while the hire worked or while it waits
                    Optional<String> instruction = HireRegistry.shared().takeInstruction(owner);
                    if (instruction.isPresent()) {
                        conversation.turn(instruction.get(), List.of(), ceilings, onText, onToolUpdate, onThinking);
                        turns.add(conversation.outcome());
                        continue;
                    }
                    Optional<org.jawata.mcp.tools.ShellJobs.Status> ended = org.jawata.mcp.tools.ShellJobs.shared().nextUnseenEnd(owner, 0);
                    if (ended.isEmpty()) {
                        List<String> running = org.jawata.mcp.tools.ShellJobs.shared().runningFor(owner);
                        if (running.isEmpty()) {
                            break;
                        }
                        try (HireRegistry.Busy waiting = HireRegistry.shared().waitingOn(owner, "background command " + String.join(", ", running))) {
                            // the wait is asked in short pieces, so an instruction for the waiting hire is taken at once (2e W12)
                            long until = System.currentTimeMillis() + JOB_WAIT_SLICE_MS;
                            while (ended.isEmpty() && System.currentTimeMillis() < until && !conversation.lost()
                                    && !HireRegistry.shared().hasInstruction(owner)
                                    && !org.jawata.mcp.tools.ShellJobs.shared().runningFor(owner).isEmpty()) {
                                ended = org.jawata.mcp.tools.ShellJobs.shared().nextUnseenEnd(owner, INSTRUCTION_LOOK_MS);
                            }
                        }
                    }
                    if (ended.isPresent()) {
                        // 2e W12 (D13 item 6): the end of its command is no turn a hire may end its work in, so it is told to go on
                        conversation.turn(org.jawata.mcp.tools.ShellJobs.jobEndText(ended.get()) + GO_ON, List.of(), ceilings, onText, onToolUpdate,
                            onThinking);
                        turns.add(conversation.outcome());
                    }
                }
                // 2e W11: the turn is over and nothing of the hire still runs, so what it leaves open is asked now, while its session can mend it
                HiredBrain.Outcome last = conversation.outcome();
                boolean stepsUsedUp = ceilings.maxToolSteps() > 0 && turns.steps() >= ceilings.maxToolSteps();
                if (last.stoppedBy().isPresent() || last.timedOut() || conversation.lost() || stepsUsedUp) {
                    break;
                }
                Optional<StillOpen> open = stillOpen.apply(turns.asOne(last));
                if (open.isPresent() && told.add(open.get().what())) {
                    next = open.get().told();
                    forTurn = ceilings.maxToolSteps() > 0
                        ? new HiredBrain.Ceilings(ceilings.wallClock(), ceilings.maxToolSteps() - turns.steps(), ceilings.maxCostUsd())
                        : ceilings;
                } else {
                    // 2e W12: the run is about to end. An instruction that came just now is still taken, and from the moment none waits no
                    // further one is accepted for this hire, so none is accepted that no turn would read
                    next = HireRegistry.shared().takeInstructionOrEnd(owner).orElse(null);
                    forTurn = ceilings;
                }
            }
        } finally {
            conversation.end();
            unread = HireRegistry.shared().endInstructions(owner);
        }
        HiredBrain.Outcome whole = turns.asOne(conversation.outcome());
        if (unread.isEmpty()) {
            return whole;
        }
        // an instruction was accepted and the run ended without a turn for it (its brain was stopped or is gone): the run says so, since the
        // lead that gave it was told it would be read
        return turns.asOne(whole, Optional.of(whole.stoppedBy().map(stopped -> stopped + "; ").orElse("") + unread.size()
            + " instruction(s) of its lead were accepted and no turn read them"), whole.exitCode());
    }

    /**
     * What a hire is told after the end of its background command (28h-bugfixes 2e W12, D13 item 6: a worker does not stop after one step):
     * the end of a command is one step of its work, not the end of it.
     */
    static final String GO_ON = "\n\n[jawata] Go on with your work now: the end of this command is one step of it, not the end of your hire. Do what"
        + " your brief still asks, and give your whole answer only when all of it is done. If you start another command in the background, end"
        + " your turn again: its end comes back to you the same way.";

    /** How long a hire that waits for its background command waits at a time before it looks whether its lead gave it an instruction (2e W12). */
    static final long INSTRUCTION_LOOK_MS = 1_000;

    /**
     * What a hire's run still leaves open at the end of a turn (28h-bugfixes 2e W11).
     *
     * @param what the open thing, by a name that stays the same for as long as it stays open, so it is told once
     * @param told what the hire's brain is told as its next turn
     */
    public record StillOpen(String what, String told) {
    }

    /**
     * The turns of one run of a brain, summed (28h-bugfixes 2e W11). An outcome a conversation gives is one turn's; a run of several turns says
     * what it did as a whole through this: the tool steps, tool names and calls of every turn in their order, the time spent in tools, and the
     * tokens, which are absent once any turn reports none, since a partial sum would read as a cheaper run (28h z142).
     */
    static final class Turns {

        private int steps;
        private final List<String> names = new ArrayList<>();
        private final List<ToolCall> calls = new ArrayList<>();
        private long toolMillis;
        private Optional<TokenUsage> tokens = Optional.empty();
        private boolean any;

        /** Counts one more turn into the run. */
        void add(HiredBrain.Outcome turn) {
            steps += turn.toolSteps();
            names.addAll(turn.toolNames());
            calls.addAll(turn.toolCalls());
            toolMillis += turn.toolMillis();
            Optional<TokenUsage> ofTurn = turn.tokens();
            tokens = !any ? ofTurn : tokens.isPresent() && ofTurn.isPresent() ? Optional.of(tokens.get().plus(ofTurn.get())) : Optional.empty();
            any = true;
        }

        /** The tool steps of all the turns so far. */
        int steps() {
            return steps;
        }

        /** The run as one outcome: what its last turn said and how that turn ended, with what every turn did. */
        HiredBrain.Outcome asOne(HiredBrain.Outcome last) {
            return asOne(last, last.stoppedBy(), last.exitCode());
        }

        /**
         * The run as one outcome where the run itself says how it ended: a lead's run can end for a reason its last turn does not carry (an
         * answer-only turn reached a ceiling, its brain died with reports unread), and then says so, with the exit that goes with it.
         */
        HiredBrain.Outcome asOne(HiredBrain.Outcome last, Optional<String> stoppedBy, java.util.OptionalInt exit) {
            return new HiredBrain.Outcome(last.text(), last.costUsd(), steps, last.unreadableLines(), last.sawTerminalCost(), last.timedOut(),
                exit, last.stderrTail(), stoppedBy, List.copyOf(names), Optional.empty(), tokens, List.copyOf(calls),
                last.brainSessionId(), toolMillis);
        }
    }

    /** How long a hire waits for its background command at a time before it looks again whether it was lost (28h-bugfixes H30). */
    static final long JOB_WAIT_SLICE_MS = 30_000;

    /**
     * Runs the brain of a hired lead (Stage 24, M12): the first prompt as {@link #run} does, and then, while hires its brain started in the
     * background are still out, one more turn for each set of reports that comes, until nothing is out and nothing is waiting. The brain's
     * process stays alive between turns, so its context carries the reports. The wall-clock ceiling is armed for each turn and not across the
     * waits, and the tool-step ceiling is counted across the turns, so a lead that keeps going cannot spend without end. The wait goes on, in slices
     * of the lead's own wall-clock ceiling, for as long as a hire of the lead is out and running, because each hire is bounded by the ceilings of its
     * own seat and not by the lead's (Stage 27 (r), (v)); it ends when nothing is out, or when a hire is counted as out and none runs.
     * @param inbox  the reports of this lead's background hires, opened before the first turn so that none is missed
     * @param leadId the id this lead's hires are issued under, to say which of them are still out
     * @param model  the model the seat names, as {@link #run} takes it
     * @param openChecks what the lead's declared checks leave open, asked with its latest answer once nothing is out; empty when nothing is
     * @param effort the seat's reasoning effort, as {@link #run} takes it
     */
    public static HiredBrain.Outcome runAsLead(HostProcesses host, Program program, HireSite base, String prompt, SelfEndpoint mcp,
            List<String> allowedTools, Optional<String> resume, HiredBrain.Ceilings ceilings, Consumer<String> onText, Consumer<JsonNode> onToolUpdate,
            Consumer<JsonNode> onThinking, HireRegistry.Inbox inbox, String leadId, String model, Function<String, Optional<OpenCheck>> openChecks, String effort) throws IOException, InterruptedException {
        // A lead plans and hires and changes no code (28h D57 (l)): its brain's own editors and shell are withheld, as the principal's are.
        // Opened inside the try, so a brain that cannot be started still closes the inbox (the C27 audit).
        Conversation conversation = null;
        try {
            try {
                // 28h-bugfixes 2e W5: a hired lead is a hire too
                // the key this lead's brain presents is linked to the lead only after the brain is started (below), so the lead's own id is the caller
                conversation = Conversation.open(host, program, base, mcp, listing(allowedTools), resume, ceilings, OwnTools.WITHHELD, true, leadId, null);
            } catch (IOException e) {
                throw new IOException("The brain " + NOT_LOADED + e.getMessage(), e);
            }
            Conversation brain = conversation;
            conversation.onModel(model);
            conversation.onEffort(effort);
            // The key this lead's brain presents speaks for the lead's plan, so a hire its calls start is issued under the lead from the moment
            // it begins (28h-bugfixes, finding 28hb-21); a key that is the lead's own id needs no entry, and would make the lead its own lead.
            if (mcp != null && mcp.sessionId() != null && !mcp.sessionId().isEmpty() && !mcp.sessionId().equals(leadId)) {
                HireRegistry.shared().speaksFor(mcp.sessionId(), leadId);
            }
            // A hire this lead's brain starts is the lead's whatever caller id the engine saw its call under: the call's answer names the plan,
            // and the inbox counts the hires issued under the lead's own id (28h Stage 27, finding 28h-C27-1).
            Consumer<JsonNode> toolUpdates = update -> {
                if (onToolUpdate != null) {
                    onToolUpdate.accept(update);
                }
                StartedHires.planOf(update).ifPresent(started -> HireRegistry.shared().startedBy(started, leadId));
            };
            conversation.turn(prompt, List.of(), ceilings, onText, toolUpdates, onThinking);
            HiredBrain.Outcome last = conversation.outcome();
            // the run's turns, summed: its tool steps, calls, time in tools and tokens (28h z142; 2e W11: the one sum a worker's run uses too)
            Turns turns = new Turns();
            turns.add(last);
            int passedWhenLastTold = -1;
            // Phase 1b H2 (section 5b): the steps of the plan the lead entered are bounded too, by the same rule in a form that fits them
            int planPassedWhenLastTold = -1;
            int planToldWithoutProgress = 0;
            // Phase 1b H4: the answer-only turns this lead was given, counted into its steps, calls and tokens; and why one ended the run, if one did
            List<HiredBrain.Outcome> answering = new ArrayList<>();
            Optional<String> answerStopped = Optional.empty();
            // 28h-bugfixes Stage 2b, piece B, row 2: the waiting phase keeps the upward message this lead put to the lead above it and the last one sent
            LeadWaitingPhase phase = waitingPhaseOf(brain, inbox, ceilings, leadId, onText, toolUpdates, onThinking, answering, System::currentTimeMillis);
            // A turn the wall-clock watchdog reaped sets no stoppedBy (only the tool-step and cost ceilings do), and lost() cannot tell a reaped brain
            // from a living one until the JDK marks its process dead; the outcome's timedOut() says the clock ended the turn, so no further turn is sent.
            while (last.stoppedBy().isEmpty() && !last.timedOut() && !conversation.lost()) {
                List<HireRegistry.Event> reports = List.of();
                String next;
                if (inbox.outstanding() > 0 || !inbox.isEmpty()) {
                    // the wait for the reports of the lead's hires, its upward message and the answer of the lead above are the phase's
                    LeadWaitingPhase.Result waited = phase.await(last.text(), turns.steps());
                    answerStopped = waited.answerStopped();
                    reports = waited.reports();
                    // a report that came for a brain that has died is never put into it: closing the inbox hands it up (28h-C27-18)
                    if (answerStopped.isPresent() || (reports.isEmpty() && waited.fromAbove().isEmpty() && waited.interim().isEmpty()) || conversation.lost()) {
                        break;
                    }
                    next = waited.nextPrompt(HireRegistry.shared().runningNamesFor(leadId));
                } else {
                    // Design step 9: with nothing out and nothing unread, a lead whose declared check is still open gets another turn that says
                    // so, as long as the turn before moved a check; a lead that moves nothing ends, and its checks say what is left open.
                    Optional<OpenCheck> open = openChecks.apply(last.text());
                    if (open.isEmpty() || (!open.get().ofPlan() && open.get().passed() <= passedWhenLastTold)) {
                        break;
                    }
                    if (!open.get().ofPlan()) {
                        passedWhenLastTold = open.get().passed();
                    } else {
                        // An open step of the plan the lead entered is sent again while the plan moves (M3); asked twice with no step passed in between
                        // it is sent no more: the lead ends and its report carries where the plan stands, as for a declared check that moves nothing
                        planToldWithoutProgress = open.get().passed() <= planPassedWhenLastTold ? planToldWithoutProgress + 1 : 0;
                        if (planToldWithoutProgress >= MOST_SENDS_OF_AN_UNMOVED_PLAN) {
                            break;
                        }
                        planPassedWhenLastTold = open.get().passed();
                    }
                    next = open.get().told();
                }
                // Phase 1b H4: a question put to the lead while it worked is answered here, between its turns, in an answer-only turn of its own
                answerStopped = answerQuestions(brain, inbox, ceilings, turns.steps() + stepsOf(answering), answering, onText, toolUpdates, onThinking);
                if (answerStopped.isPresent() || conversation.lost()) {
                    break;
                }
                int used = turns.steps() + stepsOf(answering);
                HiredBrain.Ceilings left = ceilings.maxToolSteps() > 0
                    ? new HiredBrain.Ceilings(ceilings.wallClock(), Math.max(1, ceilings.maxToolSteps() - used), ceilings.maxCostUsd())
                    : ceilings;
                if (ceilings.maxToolSteps() > 0 && used >= ceilings.maxToolSteps()) {
                    break;
                }
                conversation.turn(next, List.of(), left, onText, toolUpdates, onThinking);
                if (!conversation.lost()) {
                    // the brain answered the turn that showed it these reports; a brain that died in it read none, and closing the inbox hands them up
                    inbox.delivered(reports);
                }
                last = conversation.outcome();
                turns.add(last);
            }
            // Phase 1b H4: a question still waiting when the lead's work is done is answered before it ends, unless something stopped it
            if (answerStopped.isEmpty() && last.stoppedBy().isEmpty() && !last.timedOut()) {
                answerStopped = answerQuestions(conversation, inbox, ceilings, turns.steps() + stepsOf(answering), answering, onText, toolUpdates, onThinking);
            }
            answering.forEach(turns::add);
            int steps = turns.steps();
            Optional<String> stoppedBy = last.stoppedBy().isPresent() ? last.stoppedBy() : answerStopped;
            java.util.OptionalInt exit = last.exitCode();
            if (stoppedBy.isEmpty() && conversation.lost() && (inbox.outstanding() > 0 || inbox.hasUndelivered())) {
                // the brain died with work of its hires still to read: it did not finish, so no check run afterwards proves its step, and the
                // outcome says so instead of the clean answer it gave before it died (the C27 audit)
                exit = conversation.outcome().exitCode();
                stoppedBy = Optional.of("the lead's brain ended" + (exit.isPresent() ? " (exit " + exit.getAsInt() + ")" : "")
                    + " while its hires were still out or their reports unread; those reports go to its chat");
            } else if (stoppedBy.isEmpty() && ceilings.maxToolSteps() > 0 && steps >= ceilings.maxToolSteps()
                && (inbox.outstanding() > 0 || inbox.hasUndelivered())) {
                stoppedBy = Optional.of("tool steps: " + steps + " over the ceiling of " + ceilings.maxToolSteps());
            } else if (stoppedBy.isPresent() && stoppedBy.get().startsWith("tool steps")) {
                stoppedBy = Optional.of("tool steps: " + steps + " over the ceiling of " + ceilings.maxToolSteps());
            }
            // 28h z109: a lead that was stopped does not wait for its hires, so it says which of them still run; they are its hirer's now.
            List<String> stillRunning = HireRegistry.shared().runningWithPlansFor(leadId);
            if (stoppedBy.isPresent() && !stillRunning.isEmpty()) {
                stoppedBy = Optional.of(stoppedBy.get() + "; its hires still running, now yours: " + String.join(", ", stillRunning));
            }
            return turns.asOne(last, stoppedBy, exit);
        } finally {
            try {
                if (conversation != null) {
                    conversation.end();
                }
            } finally {
                inbox.close();
            }
        }
    }

    /** The tool steps these turns took. */
    static int stepsOf(List<HiredBrain.Outcome> turns) {
        return turns.stream().mapToInt(HiredBrain.Outcome::toolSteps).sum();
    }

    /**
     * The waiting phase of one lead's run over this brain (28hb-69): it is handed the engine's registry, the answer-only turn of this session,
     * whether the brain is gone, and the slice after which a wait asks that again, so the phase itself knows nothing of the session.
     */
    static LeadWaitingPhase waitingPhaseOf(Conversation brain, HireRegistry.Inbox inbox, HiredBrain.Ceilings ceilings, String leadId,
            Consumer<String> onText, Consumer<JsonNode> toolUpdates, Consumer<JsonNode> onThinking, List<HiredBrain.Outcome> answering,
            java.util.function.LongSupplier clock) {
        long slice = ceilings.wallClock() == null ? DEATH_CHECK_MILLIS : Math.min(ceilings.wallClock().toMillis(), DEATH_CHECK_MILLIS);
        return new LeadWaitingPhase(HireRegistry.shared(), inbox, leadId,
            stepsSoFar -> answerQuestions(brain, inbox, ceilings, stepsSoFar + stepsOf(answering), answering, onText, toolUpdates, onThinking),
            brain::lost, slice, clock);
    }

    /**
     * Gives each question put to this lead an answer-only turn, between its turns, while its brain lives (Phase 1b H4, C1b R2): a question is
     * taken only from a living brain, so none is lost; each turn runs on the ceilings the run has left and its outcome is kept in
     * {@code answered}, to be counted. Answers why the run must end when an answer reached a ceiling or the clock; none otherwise.
     */
    static Optional<String> answerQuestions(Conversation brain, HireRegistry.Inbox inbox, HiredBrain.Ceilings ceilings, int stepsSoFar,
            List<HiredBrain.Outcome> answered, Consumer<String> onText, Consumer<JsonNode> toolUpdates, Consumer<JsonNode> onThinking)
            throws IOException, InterruptedException {
        int used = stepsSoFar;
        while (!brain.lost() && inbox.hasQuestion()) {
            if (ceilings.maxToolSteps() > 0 && used >= ceilings.maxToolSteps()) {
                return Optional.of("tool steps: " + used + " over the ceiling of " + ceilings.maxToolSteps());
            }
            Optional<HireRegistry.Question> asked = inbox.takeQuestion();
            if (asked.isEmpty()) {
                break;
            }
            HiredBrain.Ceilings left = ceilings.maxToolSteps() > 0
                ? new HiredBrain.Ceilings(ceilings.wallClock(), Math.max(1, ceilings.maxToolSteps() - used), ceilings.maxCostUsd())
                : ceilings;
            brain.turn(asked.get().prompt(), List.of(), left, onText, toolUpdates, onThinking);
            HiredBrain.Outcome answer = brain.outcome();
            answered.add(answer);
            used += answer.toolSteps();
            HireRegistry.shared().answered(asked.get(), brain.lost() || answer.timedOut() ? "" : answer.text());
            if (answer.stoppedBy().isPresent()) {
                return answer.stoppedBy();
            }
            if (answer.timedOut()) {
                return Optional.of("the wall clock ended its answer to a question");
            }
        }
        return Optional.empty();
    }

    /** What a lead's declared checks still leave open after a turn (design step 9): how many have passed, and what its brain is told. */
    public record OpenCheck(int passed, String told, boolean ofPlan) {

        public OpenCheck(int passed, String told) {
            this(passed, told, false);
        }
    }

    /**
     * The list of tool names a brain's seat may use, as the question "is this name listed": a copy taken now, so a list changed later does not
     * move the answer. The old way of stating a seat's tools; a caller whose plan decides, as a hire's does, passes the question itself.
     */
    private static java.util.function.Predicate<String> listing(List<String> allowedTools) {
        Set<String> names = new HashSet<>(allowedTools == null ? List.of() : allowedTools);
        return names::contains;
    }

    /** How many times a lead is told the same unmoved step of the plan it entered before it is told no more (Phase 1b H2, section 5b). */
    static final int MOST_SENDS_OF_AN_UNMOVED_PLAN = 2;

    /** How long a lead's wait for its hires' reports goes before it asks again whether its brain still lives. */
    static final long DEATH_CHECK_MILLIS = 1_000;

    /**
     * One brain process kept for a whole conversation (D53 (g)): started once, and prompted as often as the conversation has something to say.
     * Measured on 2026-11-08 with Cursor's agent, a process started for every message took 10.9 s to the first word of a conversation and over
     * 3 s to the first word of each later one, and a process kept running 1.4 to 1.9 s.
     */
    public static final class Conversation implements AutoCloseable {

        private final Process child;
        private final Wire wire;
        private final Thread drain;
        private final StringBuilder stderrTail;
        private Thread watchdog;
        private volatile boolean reaped;
        /** Whether the session asked for at the start was reloaded (28h-bugfixes 2a_2 P2); a brain that refused the load opened a new one. */
        private volatile boolean reloaded;
        private boolean endedByUs;
        private boolean takesImages;
        private String sessionId;
        private int promptId = 3;
        /** The models the brain offered when it opened this session, and the value of the one it is on; empty when it offers none. */
        private List<Model> models = List.of();
        private String modelValue = "";
        /** Whether the answer that opened the session says what models the brain offers: a new session's always does, a loaded one's only if it names them. */
        private boolean modelsAnswered;

        private StringBuilder said = new StringBuilder();
        private List<String> toolNames = new ArrayList<>();
        private List<ToolCall> toolCalls = new ArrayList<>();
        private OptionalDouble cost = OptionalDouble.empty();
        private String stoppedBy;
        private boolean answered;
        /** What the turn's prompt answer reported spending, when it did (28h z142). */
        private Optional<TokenUsage> tokens = Optional.empty();
        /** Whether the brain keeps its own editors and shell for this conversation (28h D57 (j)). */
        private final OwnTools ownTools;
        /** What the brain's program says over ACP; the neutral adapter until {@link #open} learns which program this is. */
        private AcpAdapter adapter = AcpAdapter.NEUTRAL;
        /**
         * Whether this is the session of a hire, worker or lead, and not the principal's (28h-bugfixes 2e W5): a hire's session is asked what
         * {@link AcpAdapter#hireOptions} adds, the principal's never. Set by {@link #open} before the session is opened.
         */
        private boolean hired;
        /**
         * The one sentence of the engine's test of a model when this session is such a test, else null (28h-bugfixes 2e W20c): a test's
         * session is asked what {@link AcpAdapter#modelTestOptions} adds. Set by {@link #open} before the session is opened.
         */
        private String modelTest;
        /** The models the program said the last turn ran on (2e W20c); empty for a program that names none and before the first turn. */
        private List<String> modelsOfTurn = List.of();
        /** The latest name the program gave its own session (28hb-228); kept across the conversation's turns, unlike what a turn said. */
        private Optional<String> sessionName = Optional.empty();
        /** The program this conversation runs, as a seat names it (28h-bugfixes 2e W18): a failure of its turn is told with it; empty for a program of no known brain. */
        private String program = "";
        /** The sentence that says why the turn failed, when the program answered its prompt with an error or wrote only its own error line (2e W18). */
        private String failed;

        private Conversation(Process child, java.util.function.Predicate<String> allowed, HiredBrain.Ceilings ceilings, OwnTools ownTools) {
            this.ownTools = ownTools;
            this.child = child;
            this.stderrTail = new StringBuilder();
            this.drain = AcpBrainSession.drain(child, stderrTail);
            this.wire = new Wire(child, allowed, ceilings, ownTools);
        }

        /**
         * Starts the brain and opens its session, with no ceiling running afterwards: the conversation waits for its first prompt.
         *
         * @param ownTools whether the brain keeps its own editors and shell; the principal's are withheld (28h D57 (j))
         */
        public static Conversation start(HostProcesses host, Program program, HireSite base, SelfEndpoint mcp, List<String> allowedTools,
                Optional<String> resume, HiredBrain.Ceilings ceilings, OwnTools ownTools) throws IOException {
            Conversation conversation = open(host, program, base, mcp, listing(allowedTools), resume, ceilings, ownTools, false, mcp == null ? null : mcp.sessionId(), null);
            conversation.disarm();
            return conversation;
        }

        /**
         * Starts the brain for the engine's one-word test of a model (28h-bugfixes 2e W20c, row 28hb-100): a new session the way a hire's is
         * opened, by the program's agent protocol, given none of the resident's tools and none of its own, and asked what
         * {@link AcpAdapter#modelTestOptions} adds. The test is no hire: it has no plan, no claims and no report.
         *
         * @param prompt the one sentence the test sends
         */
        static Conversation startForAModelTest(HostProcesses host, Program program, HireSite base, HiredBrain.Ceilings ceilings, String prompt)
                throws IOException {
            Conversation conversation = open(host, program, base, null, listing(List.of()), Optional.empty(), ceilings, OwnTools.WITHHELD, false, null, prompt);
            conversation.disarm();
            return conversation;
        }

        /** The models the program said the last turn ran on (2e W20c); empty for a program that names none, and before the first turn. */
        List<String> modelsOfTurn() {
            return modelsOfTurn;
        }

        /** The variable every brain the engine starts is given; the studio's hook reads it and writes such a session under a machine client name. */
        static final String MACHINE_SESSION = "JAWATA_MACHINE_SESSION";

        /**
         * How long a brain waits for one tool's answer. Claude Code gives up after 60 s without it ("The operation timed out"), while
         * {@code hire_wait} may wait 600 s (the person's ruling, 28h z211) and a test run or a shell command may take as long; measured
         * 2026-11-29 with a server answering after 75 s: failed at 60 s without, answered with it. Other programs ignore the variable.
         */
        static final String TOOL_WAIT = "MCP_TOOL_TIMEOUT";

        private static final String TOOL_WAIT_MILLIS = "900000";

        /** Sets {@link #TOOL_WAIT} unless the site or, where its environment is inherited, the engine's own already states it. */
        static void waitForToolAnswers(Map<String, String> environment, boolean clean) {
            if (!environment.containsKey(TOOL_WAIT) && (clean || System.getenv(TOOL_WAIT) == null)) {
                environment.put(TOOL_WAIT, TOOL_WAIT_MILLIS);
            }
        }

        /**
         * The environment a brain is started with: the site's, then the program's, and the machine-session mark last so nothing overrides it. A
         * session the engine starts for a brain is machine-made, and History leaves it out (his ruling 2026-11-18).
         */
        static Map<String, String> environmentOf(HireSite base, Program program) {
            return environmentOf(base, program, null);
        }

        /**
         * As {@link #environmentOf(HireSite, Program)}, for the brain of the caller {@code callerId}: its guard is told the workspace of the chat
         * session that id leads back to, when the engine declared that chat, and what every brain was told otherwise (28hb-292, step E3). The id is
         * the one the brain's calls will present, or the lead's own id when the key the brain will present is not yet linked to the lead.
         */
        static Map<String, String> environmentOf(HireSite base, Program program, String callerId) {
            Map<String, String> environment = new LinkedHashMap<>(base.environment());
            environment.putAll(program.environment());
            waitForToolAnswers(environment, base.cleanEnvironment());
            environment.put(MACHINE_SESSION, "1");
            // 28h-C27-31: where the guard in the brain's own client reads what the engine allows, on every call
            environment.putAll(HiredBrain.accessTold(callerId));
            return environment;
        }

        /**
         * The PATH a brain is started with (28h z21): the one in the environment {@link #environmentOf} builds (an adapter's folder first, from the
         * program), otherwise the engine's own, and "NOT SET" where the site starts the brain with a clean environment that names none.
         */
        public static String pathOf(HireSite base, Program program) {
            String own = environmentOf(base, program).get("PATH");
            if (own != null) {
                return own;
            }
            return base.cleanEnvironment() ? "NOT SET" : java.util.Optional.ofNullable(System.getenv("PATH")).orElse("NOT SET");
        }

        private static Conversation open(HostProcesses host, Program program, HireSite base, SelfEndpoint mcp, java.util.function.Predicate<String> allowed, Optional<String> resume, HiredBrain.Ceilings ceilings, OwnTools ownTools, boolean hired, String callerId, String modelTest) throws IOException {
            Map<String, String> environment = environmentOf(base, program, callerId);
            // 28h-bugfixes 2e W7 (row 28hb-260): a hire's program is started with the switches its adapter names for a hire and its own
            // help lists; the principal's with its own command
            Process child = host.start(new HostCommand(hired ? HireSwitches.commandFor(host, program, base, environment) : program.command(),
                base.workingDirectory(), environment, ceilings.wallClock(), false, base.cleanEnvironment()));
            // A stop from the Agent Control panel kills this process: the read of its output is blocked and a thread interrupt cannot end it.
            HireRegistry.shared().onStop(() -> HostProcesses.reap(child));
            Conversation conversation = new Conversation(child, allowed, ceilings, ownTools);
            // 28h-bugfixes H27 (d): which hire's claims bound the brain's own writes; every brain of a hire carries its plan id
            conversation.wire.planId = environment.getOrDefault(HireProcesses.VARIABLE, "");
            conversation.wire.folder = base.workingDirectory();
            conversation.adapter = program.adapter();
            conversation.wire.adapter = conversation.adapter;
            conversation.hired = hired;
            conversation.modelTest = modelTest;
            conversation.program = program.brain();
            conversation.arm(ceilings);
            try {
                conversation.handshake(base, mcp, resume);
            } catch (IOException e) {
                conversation.close();
                throw e;
            }
            // only an answer that names the models is kept; a resumed one that names none would replace what the brain offered with nothing
            if (conversation.modelsAnswered) {
                OFFERED.put(program, conversation.models());
            } else if (conversation.models.isEmpty()) {
                // 28h-bugfixes, finding 2026-12-05: a session resumed by session/load whose answer names no models takes the ones this program
                // offered before. Without them the chosen model was looked up in an empty list, the session silently stayed on the brain's
                // default (main went from Opus to Sonnet) and the chat's menu listed no models.
                conversation.models = OFFERED.getOrDefault(program, List.of());
            }
            return conversation;
        }

        private void arm(HiredBrain.Ceilings ceilings) {
            if (ceilings.wallClock() == null) {
                return; // a hire has no wall clock (28h z132): it ends when the brain does, or when it is stopped
            }
            watchdog = new Thread(() -> {
                try {
                    if (!child.waitFor(ceilings.wallClock().toMillis(), TimeUnit.MILLISECONDS)) {
                        reaped = true;
                        HostProcesses.reap(child);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "jawata-acp-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
        }

        private void disarm() {
            if (watchdog != null) {
                watchdog.interrupt();
                watchdog = null;
            }
        }

        private void handshake(HireSite base, SelfEndpoint mcp, Optional<String> resume) throws IOException {
            JsonNode init = wire.call(1, "initialize", params -> {
                params.put("protocolVersion", 1);
                params.putObject("clientCapabilities");
            });
            if (init == null) {
                return;
            }
            JsonNode capabilities = init.path("agentCapabilities");
            takesImages = capabilities.path("promptCapabilities").path("image").asBoolean(false);
            String cwd = base.workingDirectory() == null ? "" : base.workingDirectory().toString();
            ArrayNode servers = mcpServers(mcp, capabilities.path("mcpCapabilities").path("http").asBoolean(false));
            JsonNode opened = null;
            if (resume.isPresent() && capabilities.path("loadSession").asBoolean(false)) {
                String earlier = resume.get();
                opened = wire.call(2, "session/load", params -> {
                    params.put("sessionId", earlier);
                    params.put("cwd", cwd);
                    params.set("mcpServers", servers);
                    sessionOptions(params);
                });
                if (opened != null) {
                    sessionId = earlier;
                    reloaded = true;
                    readModels(opened, false);
                }
            }
            if (sessionId == null) {
                Consumer<ObjectNode> newSession = params -> {
                    params.put("cwd", cwd);
                    params.set("mcpServers", servers);
                    sessionOptions(params);
                };
                JsonNode created = wire.call(2, "session/new", newSession);
                if (created == null && wire.refusedForWantOfLogin() && init.path("authMethods").size() > 0) {
                    // A brain that wants its user logged in says so on session/new and lists how (Cursor's agent: cursor_login).
                    // Login is tried once, with the first method it listed, and only after the refusal, so a brain that never
                    // refuses is never sent authenticate.
                    String method = init.path("authMethods").get(0).path("id").asText();
                    if (wire.call(4, "authenticate", params -> params.put("methodId", method)) != null) {
                        created = wire.call(5, "session/new", newSession);
                    } else {
                        wire.loginFailed = true;
                    }
                }
                sessionId = created == null ? null : created.path("sessionId").asText(null);
                readModels(created, true);
                opened = created;
            }
            // 28h Stage 27 (z2): a brain with its own editors withheld is NOT moved into a read-only mode. Cursor's "ask" mode hides every jawata
            // tool with `hire` among them (measured live, finding 28h-C26-18), and a lead that cannot hire cannot hand work on. It stays in its
            // normal mode; what it writes with its own editor outside the documents is read from its stream and flagged afterwards.
        }

        /**
         * Sets the session's own options, the ones the brain's program takes and its adapter names (28h D57 (j)): a program that takes none gets
         * none.
         */
        private void sessionOptions(ObjectNode params) {
            adapter.sessionOptions(params, ownTools);
            if (hired) {
                adapter.hireOptions(params);
            }
            if (modelTest != null) {
                adapter.modelTestOptions(params, modelTest);
            }
        }

        /**
         * The brain's own model option, from the answer that opened the session: its values, and the one it is on. Nothing when it has none.
         * A new session's answer without the option says the brain offers no model; a loaded one that leaves it out says nothing (28h z82).
         */
        private void readModels(JsonNode opened, boolean newSession) {
            if (opened == null) {
                return;
            }
            modelsAnswered = newSession;
            for (JsonNode option : opened.path("configOptions")) {
                if ("model".equals(option.path("id").asText()) || "model".equals(option.path("category").asText())) {
                    List<Model> offered = new ArrayList<>();
                    option.path("options").forEach(choice -> offered.add(new Model(choice.path("value").asText(), choice.path("name").asText(choice.path("value").asText()))));
                    models = List.copyOf(offered);
                    modelValue = option.path("currentValue").asText("");
                    modelsAnswered = true;
                    return;
                }
            }
        }

        /** The models this brain offers for the session, in the order it listed them. */
        public List<Model> models() {
            return models;
        }

        /** The model this session is on: the one the brain said it was on when it opened, or the one last selected. None when the brain offers no models. */
        public Optional<Model> currentModel() {
            return models.stream().filter(model -> model.value().equals(modelValue)).findFirst();
        }

        /**
         * Moves the session to the model named {@code wanted}, matched against the brain's offered values and then its names, ignoring case, through
         * the brain's own model option. False when the brain offers no such model or does not accept the change, and then the session stays on the
         * model it was on: a model the account does not have is never an error that ends a conversation.
         */
        public boolean selectModel(String wanted) {
            return chooseModel(wanted).moved();
        }

        /** The prefix of a request for the newest model of a family ({@code latest:<family>}); the only model text this class holds. */
        private static final String LATEST = "latest:";

        /** The digit groups of a version: a number inside a text, its groups separated by dots or dashes. */
        private static final java.util.regex.Pattern VERSION = java.util.regex.Pattern.compile("\\d+(?:[.-]\\d+)*");

        /**
         * Asks the session for a model and says what came of it. {@code wanted} is a model's value or name (matched ignoring case, value first),
         * or {@code latest:<family>}: the offered model whose name or value holds the family, ignoring case, with the highest version (the
         * numbers inside its name, or inside its value when the name holds none; compared group by group as numbers, a missing group lower, a
         * model with no number lowest, the one listed first on a tie). The session is moved through the brain's own model option; when no
         * offered model fits, or the brain does not accept the change, nothing is sent or changed and the answer says what the brain offers.
         */
        public ModelChoice chooseModel(String wanted) {
            if (sessionId == null || wanted == null || wanted.isBlank()) {
                return answered(false, "No model was asked for" + (sessionId == null ? " and the brain has no open session" : "")
                    + "; the session stays on " + onNow() + ".");
            }
            String asked = wanted.strip();
            boolean newest = asked.regionMatches(true, 0, LATEST, 0, LATEST.length());
            String family = newest ? asked.substring(LATEST.length()).strip() : "";
            Optional<Model> found = newest ? newestOf(family) : models.stream().filter(model -> model.value().equalsIgnoreCase(asked)).findFirst()
                .or(() -> models.stream().filter(model -> model.name().equalsIgnoreCase(asked)).findFirst());
            if (found.isEmpty()) {
                return answered(false, "The brain offers no " + (newest ? "model of the family \"" + family + "\"" : "model \"" + asked + "\"")
                    + "; the session stays on " + onNow() + ". It offers " + models.stream().map(Model::name).toList() + ".");
            }
            if (!move(sessionId, found.get().value())) {
                return answered(false, "The brain would not move to " + found.get().name() + "; the session stays on " + onNow() + ".");
            }
            return answered(true, "Moved the session to " + found.get().name() + (newest ? ", the newest of \"" + family + "\" it offers" : "") + ".");
        }

        /** The offered model of {@code family} with the highest version, the first listed on a tie; none when the family is blank or none fits. */
        private Optional<Model> newestOf(String family) {
            String wantedFamily = family.toLowerCase(java.util.Locale.ROOT);
            if (wantedFamily.isEmpty()) {
                return Optional.empty();
            }
            Model best = null;
            List<java.math.BigInteger> bestVersion = List.of();
            for (Model model : models) {
                if (!model.name().toLowerCase(java.util.Locale.ROOT).contains(wantedFamily)
                    && !model.value().toLowerCase(java.util.Locale.ROOT).contains(wantedFamily)) {
                    continue;
                }
                List<java.math.BigInteger> version = versionOf(model);
                if (best == null || compareVersions(version, bestVersion) > 0) {
                    best = model;
                    bestVersion = version;
                }
            }
            return Optional.ofNullable(best);
        }

        /** The groups of the first version number in a model's name, or in its value when the name holds none; empty when neither does. */
        private static List<java.math.BigInteger> versionOf(Model model) {
            for (String text : List.of(model.name(), model.value())) {
                java.util.regex.Matcher found = VERSION.matcher(text);
                if (found.find()) {
                    return java.util.Arrays.stream(found.group().split("[.-]")).map(java.math.BigInteger::new).toList();
                }
            }
            return List.of();
        }

        /** Compares two versions group by group as numbers; a group one has and the other lacks counts for the one that has it. */
        private static int compareVersions(List<java.math.BigInteger> a, List<java.math.BigInteger> b) {
            for (int group = 0; group < Math.max(a.size(), b.size()); group++) {
                if (group >= a.size()) {
                    return -1;
                }
                if (group >= b.size()) {
                    return 1;
                }
                int order = a.get(group).compareTo(b.get(group));
                if (order != 0) {
                    return order;
                }
            }
            return 0;
        }

        private ModelChoice answered(boolean moved, String said) {
            return new ModelChoice(moved, currentModel(), models, said);
        }

        private String onNow() {
            return currentModel().map(Model::name).orElse("its default model");
        }

        private boolean move(String id, String value) {
            try {
                if (wire.call(promptId++, "session/set_config_option", params -> {
                    params.put("sessionId", id);
                    params.put("configId", "model");
                    params.put("value", value);
                }) == null) {
                    return false;
                }
            } catch (IOException e) {
                return false;
            }
            modelValue = value;
            return true;
        }

        /** What the brain said when it would not open a session, such as that its user must sign in; empty when it said nothing. */
        public String refusal() {
            String said = wire.lastError == null ? "" : wire.lastError.path("message").asText("");
            // A login that failed in its own words ("the account is locked") is still a login the person has to make.
            return wire.loginFailed && !asksForLogin(said) ? "Authentication required, and the login failed: " + said : said;
        }

        /**
         * Whether the earlier session this conversation was started with was reloaded (28h-bugfixes 2a_2 P2): false when none was asked for, and
         * when the brain refused the load and a new session was opened in its place, which the brain would otherwise start without knowing.
         */
        public boolean reloaded() {
            return reloaded;
        }

        /** Whether the brain is still there to be prompted: a process that died between two messages is started again by whoever holds this. */
        public boolean alive() {
            return child.isAlive() && sessionId != null;
        }

        /** Whether the last turn ended at the end of the brain's output with no answer, no ceiling and no clock having ended it. */
        private boolean endedUnanswered;

        /**
         * Whether the brain is gone: its process has ended, or its last turn ran into the end of its output unanswered. The second is said apart
         * because a brain that dies closes its output a moment before its process is seen to end, and in that moment {@link #alive()} still
         * says yes (the full suite, 2026-11-20: a lead took the report it showed a dying brain for read, and it was lost).
         */
        boolean lost() {
            return !alive() || endedUnanswered;
        }

        /**
         * Whether the last turn ended at the end of the brain's output with no answer: for a caller that reports that turn, where
         * {@link #lost()} is also true of a brain that answered and then ended.
         */
        boolean endedUnanswered() {
            return endedUnanswered;
        }

        /** Tells the brain the person stopped its turn; the brain ends the turn with its reply, and the read waiting for that reply returns. */
        public void cancel() {
            if (sessionId == null) {
                return;
            }
            try {
                wire.notifyBrain("session/cancel", params -> params.put("sessionId", sessionId));
            } catch (IOException e) {
                HostProcesses.reap(child); // the brain cannot be told, so the read is ended the only other way there is
            }
        }

        /** Answers one prompt in this conversation, pictures included where the brain takes them, within {@code ceilings}. */
        public HiredBrain.Outcome prompt(String prompt, List<JsonNode> images, HiredBrain.Ceilings ceilings, Consumer<String> onText,
                Consumer<JsonNode> onToolUpdate, Consumer<JsonNode> onThinking) throws IOException {
            turn(prompt, images, ceilings, onText, onToolUpdate, onThinking);
            return outcome();
        }

        private void turn(String prompt, List<JsonNode> images, HiredBrain.Ceilings ceilings, Consumer<String> onText, Consumer<JsonNode> onToolUpdate,
                Consumer<JsonNode> onThinking) throws IOException {
            said = new StringBuilder();
            toolNames = new ArrayList<>();
            toolCalls = new ArrayList<>();
            cost = OptionalDouble.empty();
            stoppedBy = null;
            answered = false;
            endedUnanswered = false;
            failed = null;
            tokens = Optional.empty();
            if (sessionId == null) {
                return;
            }
            if (watchdog == null) {
                arm(ceilings);
            }
            wire.beginTurn(ceilings, onText, onToolUpdate, onThinking);
            if (!images.isEmpty() && !takesImages && onText != null) {
                onText.accept("This brain does not take pictures, so the picture was not sent to it.\n\n");
            }
            try {
                String id = sessionId;
                // A new turn starts a new line, so a STEP line that opens it is not read as the end of the turn before (28h z85).
                HireRegistry.shared().noteText("\n");
                // 2e W18: an error an earlier request was answered with is not this prompt's; after the call the error is the prompt's own or none
                wire.lastError = null;
                JsonNode stop = wire.call(promptId++, "session/prompt", params -> {
                    params.put("sessionId", id);
                    ArrayNode blocks = params.putArray("prompt");
                    blocks.addObject().put("type", "text").put("text", prompt);
                    if (takesImages) {
                        images.forEach(blocks::add);
                    }
                });
                read(stop);
            } finally {
                disarm();
            }
        }

        private void read(JsonNode stop) {
            // 28h z142: the prompt answer carries the turn's own usage; cached input is outside inputTokens, as the recorded Claude sessions show.
            // A brain that died or was stopped answered no prompt, so it reported nothing.
            tokens = TokenUsage.read(stop == null ? null : stop.path("usage"), "inputTokens", false, "cachedReadTokens", new String[] {"cachedWriteTokens"}, "outputTokens", null, adapter.usageNote());
            // 2e W20c: the models the program says this turn ran on, in its own part of the answer, which its adapter reads
            modelsOfTurn = adapter.modelsOfTurn(stop);
            Map<String, Integer> callAt = new HashMap<>();
            java.util.Set<Integer> edits = new java.util.HashSet<>();
            // 28h-bugfixes 2b-B row 3 (z210): chunks that follow each other directly are one message; a chunk after a tool call, a tool
            // call update, a thought or a plan starts a new one, which is kept apart from the one before by a blank line.
            boolean startsMessage = false;
            for (JsonNode update : wire.events) {
                switch (update.path("sessionUpdate").asText()) {
                    case "agent_message_chunk" -> startsMessage = appendMessageChunk(update.path("content").path("text").asText(""), startsMessage);
                    case "tool_call" -> {
                        startsMessage = true;
                        String name = update.path("title").asText(update.path("kind").asText("tool"));
                        if ("edit".equals(update.path("kind").asText())) {
                            edits.add(toolNames.size());
                        }
                        // the name the program's own adapter gives an editor, a shell or a reader it opened under a title that does not say which
                        name = adapter.openedCallName(update, name);
                        callAt.put(update.path("toolCallId").asText(""), toolNames.size());
                        toolNames.add(name);
                        toolCalls.add(new ToolCall(name, update.has("rawInput") ? update.get("rawInput") : JSON.createObjectNode()));
                    }
                    case "tool_call_update" -> {
                        startsMessage = true;
                        // a program that opens a call with no name and gives it in a later update says so through its adapter, which reads the
                        // call in the form the classification reads, mcp__<server>__<tool>
                        Integer index = callAt.get(update.path("toolCallId").asText(""));
                        JsonNode raw = update.path("rawInput");
                        Optional<ToolCall> laterNamed = index == null ? Optional.empty() : adapter.callOfUpdate(update);
                        if (laterNamed.isPresent()) {
                            toolNames.set(index, laterNamed.get().name());
                            toolCalls.set(index, laterNamed.get());
                        } else if (index != null && raw.isObject() && !raw.isEmpty()) {
                            // 28h D57 (d): Claude's ACP adapter opens every call with an empty input and streams the input in later updates,
                            // partial and then whole (recorded 2026-11-17); the last input sent is the call's, so an instruction can be
                            // compared with it. An update with no input, as the call runs and completes, leaves it as it is.
                            toolCalls.set(index, new ToolCall(toolCalls.get(index).name(), raw));
                        }
                        // 28h D57 (d): Cursor's agent reports an edit of its own as "Edit File" with the path alone, and the replacement only
                        // as the diff of the completed call (measured 2026-11-17). Such an edit is kept as an Edit of that file with the text
                        // before and after, which an Edit instruction can be compared with; an input that names the replaced text is kept.
                        if (index != null && edits.contains(index) && !toolCalls.get(index).arguments().has("old_string")) {
                            for (JsonNode shown : update.path("content")) {
                                // A file the agent CREATES has a diff with no old text (architect watch of C27): it is an edit of that file all the same.
                                if ("diff".equals(shown.path("type").asText()) && shown.hasNonNull("newText")) {
                                    String name = java.util.Set.of("Edit", "Write", "MultiEdit").contains(toolNames.get(index)) ? toolNames.get(index) : "Edit";
                                    toolNames.set(index, name);
                                    com.fasterxml.jackson.databind.node.ObjectNode edit = JSON.createObjectNode().put("file_path", shown.path("path").asText(""));
                                    if (shown.hasNonNull("oldText")) {
                                        edit.put("oldText", shown.get("oldText").asText());
                                    }
                                    toolCalls.set(index, new ToolCall(name, edit.put("newText", shown.get("newText").asText())));
                                    break;
                                }
                            }
                        }
                        // 28h z120: a call that completed has its whole input, so what the brain's own editor wrote is kept as the hire's now.
                        if (index != null && "completed".equals(update.path("status").asText())) {
                            HireRegistry.shared().noteOwnWrites(List.of(toolCalls.get(index)));
                        }
                    }
                    case "usage_update" -> {
                        JsonNode amount = update.path("cost").path("amount");
                        if (amount.isNumber()) {
                            cost = OptionalDouble.of(amount.asDouble());
                        }
                    }
                    case "agent_thought_chunk", "plan" -> startsMessage = true;
                    case "session_info_update" -> adapter.sessionTitleIn(update).ifPresent(title -> sessionName = Optional.of(title));
                    // Row 28hb-254: the program says on its own that its options changed, as Claude's adapter does when the person types /model
                    // into it (measured 2026-12-14 with claude-agent-acp 0.106.0). The session is on the model it names from here on; before,
                    // only the answer that opened the session and the engine's own selection were read, and the menu named the model it had left.
                    case "config_option_update" -> readModels(update, modelsAnswered);
                    default -> { }
                }
            }
            // 28h z61: a program that spells a call of an MCP server in a form no rule that reads a call's name knows has its adapter give the
            // form every such rule reads, mcp__<server>__<tool>, so a hire's card counts its calls of the engine as such
            for (int i = 0; i < toolCalls.size(); i++) {
                ToolCall spelled = adapter.callSpelledByProgram(toolCalls.get(i));
                if (spelled != toolCalls.get(i)) {
                    toolNames.set(i, spelled.name());
                    toolCalls.set(i, spelled);
                }
            }
            wire.closeToolTime();
            stoppedBy = wire.stoppedBy;
            answered = stop != null;
            endedUnanswered = stop == null && !reaped && stoppedBy == null;
            // 28h-bugfixes 2e W18 (D13 item 7, row 28hb-250): a program's failure reaches the person in plain words. It comes as the error the
            // prompt was answered with, or as an answer that is nothing but the program's own error line; either is told in one sentence
            // that names the program and the model, says what it means and the ways out, and quotes the program. The sentence goes into
            // what the turn said and into the stream, so a chat that shows the stream and a report that shows the answer both carry it.
            Optional<BrainFailure> failure = endedUnanswered ? BrainFailure.ofError(wire.lastError == null ? "" : wire.lastError.path("message").asText(""))
                : answered && stoppedBy == null ? BrainFailure.ofAnswer(said.toString()) : Optional.empty();
            if (failure.isPresent()) {
                failed = failure.get().sentence(program, currentModel().map(Model::name));
                String added = (said.length() == 0 ? "" : "\n\n") + failed;
                said.append(added);
                if (wire.onText != null) {
                    wire.onText.accept(added);
                }
            } else if (endedUnanswered) {
                said.append(said.length() == 0 ? "" : "\n").append("(the brain ended before it answered the prompt)");
            }
        }

        /**
         * Adds one chunk of the brain's answer text to what it said. An empty text changes nothing and neither starts nor ends a message; a
         * chunk that starts a new message after text already said gets a blank line before it, unless the text already ends with one.
         *
         * @return whether the next chunk still starts a new message: false after a chunk with text, as it was given after an empty one
         */
        private boolean appendMessageChunk(String text, boolean startsMessage) {
            if (text.isEmpty()) {
                return startsMessage;
            }
            if (startsMessage && said.length() > 0 && !said.toString().endsWith("\n\n")) {
                said.append("\n\n");
            }
            said.append(text);
            return false;
        }

        private void end() throws InterruptedException {
            disarm();
            // 28hb-2c z91: what the brain program started, taken while the brain is alive: once the brain has exited by itself these are nobody's
            // children any more and no later sweep finds them, so they are ended below whether or not the brain had to be killed.
            List<ProcessHandle> startedByTheBrain = child.descendants().toList();
            try {
                child.getOutputStream().close();
            } catch (IOException ignored) {
                // the child is already gone
            }
            // A brain that has answered has nothing left to finish that is worth a person's wait (Cursor's agent does not exit at all when its input closes).
            if (!child.waitFor(answered ? 1 : 5, TimeUnit.SECONDS)) {
                endedByUs = true;
                HostProcesses.reap(child);
                child.waitFor(2, TimeUnit.SECONDS);
            }
            startedByTheBrain.forEach(ProcessHandle::destroyForcibly);
            drain.join(2_000);
        }

        private HiredBrain.Outcome outcome() {
            OptionalInt exit = child.isAlive() ? OptionalInt.empty() : OptionalInt.of(child.exitValue());
            // A brain that answered its prompt and then did not exit when its input closed (measured with Cursor's agent) was ended by this client,
            // and the status of that kill is not a verdict on its work: the run is clean when the answer came, no ceiling and no clock ended it.
            // The same holds for a brain still running because the conversation goes on.
            if (answered && (endedByUs || child.isAlive()) && !reaped && stoppedBy == null) {
                exit = OptionalInt.of(0);
            }
            // 28h-bugfixes 1a M6: a brain that opened no session did no work, and without this its hire ended with no reason anywhere.
            // 2e W18: a turn the program failed is a stopped run, and the sentence that says so is why
            String why = stoppedBy != null ? stoppedBy : failed;
            if (why == null && sessionId == null && !reaped) {
                why = "The brain " + NOT_LOADED + "it did not open a session" + (refusal().isBlank() ? "" : ": " + refusal());
            }
            return new HiredBrain.Outcome(said.toString(), cost, toolNames.size(), wire.unreadable, cost.isPresent(), reaped, exit,
                stderrTail.toString(), Optional.ofNullable(why), List.copyOf(toolNames), Optional.empty(), tokens,
                List.copyOf(toolCalls), Optional.ofNullable(sessionId), wire.toolMillis);
        }

        /** Ends the brain's process. */
        @Override
        public void close() {
            try {
                end();
            } catch (InterruptedException e) {
                HostProcesses.reap(child);
                Thread.currentThread().interrupt();
            }
        }

        /**
         * Moves a hire's session to the model its seat names (28h D57 (c)), before the brief is sent. Over ACP the model is a session option, not a
         * command-line flag (Cursor's agent ignores {@code --model} in this mode), so without this every hire ran on the brain's own default. A brain
         * that offers models but not this one refuses the hire, naming what it offers, so a hire never runs on another model than the one chosen; a
         * session that names none (a resumed one) runs as it opened.
         */
        void onModel(String model) throws IOException {
            if (model == null || model.isBlank() || models().isEmpty()) {
                return;
            }
            if (!selectModel(model)) {
                throw new IOException("The brain " + NOT_LOADED + "it could not be moved to the model " + model + "; its session offers "
                    + models().stream().map(Model::name).toList() + ".");
            }
        }

        /**
         * Sets the session's reasoning effort through the brain's own effort option (28h z96). A brain that has none, or does not take this
         * level, answers an error and keeps its own; the effort is a setting, never a reason to refuse the hire.
         */
        void onEffort(String effort) throws IOException {
            if (effort == null || effort.isBlank() || sessionId == null) {
                return;
            }
            String id = sessionId;
            wire.call(promptId++, "session/set_config_option", params -> {
                params.put("sessionId", id);
                params.put("configId", "effort");
                params.put("value", effort);
            });
        }

        /**
         * The name the brain's program gave its own session, the latest it sent (28hb-228), kept from one turn to the next; none when its adapter
         * reads none, as the adapters of four of the five programs do.
         */
        public Optional<String> sessionName() {
            return sessionName;
        }
    }

    /**
     * The tool name inside a permission title in the form of any program that has one for a tool of the resident, or null for any other title, so
     * a tool of another server is never taken for one of ours. The session itself asks its own program's adapter; this answers a reader that has
     * a title and no program.
     */
    public static String residentToolIn(String title) {
        return AcpAdapter.residentToolInAnyTitle(title);
    }

    /**
     * The tool of the resident a permission request names in its raw input in the form of any program that has one, or null. A server whose name
     * does not begin with ours is never taken for the resident.
     */
    public static String residentToolOf(JsonNode rawInput) {
        return AcpAdapter.residentToolInAnyInput(rawInput);
    }

    /** The resident as the brain's one tool server: over HTTP where the brain can attach one, else as a stdio program; none when there is no endpoint. */
    private static ArrayNode mcpServers(SelfEndpoint mcp, boolean brainCanAttachHttp) {
        ArrayNode servers = JSON.createArrayNode();
        if (mcp != null && brainCanAttachHttp) {
            ObjectNode server = servers.addObject();
            server.put("type", "http");
            server.put("name", SelfEndpoint.SERVER_NAME);
            // The session id goes in the URL as well as in a header (see SelfEndpoint#urlWithSession).
            server.put("url", mcp.urlWithSession());
            ArrayNode headers = server.putArray("headers");
            ObjectNode header = headers.addObject();
            header.put("name", "Authorization");
            header.put("value", "Bearer " + mcp.token());
            if (mcp.sessionId() != null) {
                ObjectNode session = headers.addObject();
                session.put("name", SelfEndpoint.SESSION_HEADER);
                session.put("value", mcp.sessionId());
            }
        } else if (mcp != null) {
            // 28h z67: a brain that cannot attach an HTTP server (Antigravity: mcpCapabilities.http false) is given the same endpoint as a stdio program
            // that carries each message to it, so its calls reach THIS engine, under this session, and its hires are seen by the chat.
            stdioServerFor(mcp).ifPresent(servers::add);
        }
        return servers;
    }

    /**
     * The resident as a stdio server (the program {@code jawata.jar --mcp} of the dist this engine runs from), or none when the dist's boot jar
     * cannot be found. Every ACP agent must accept a stdio server, which is why this is the way in for a brain that takes no HTTP one.
     */
    static Optional<ObjectNode> stdioServerFor(SelfEndpoint mcp) {
        String dist = System.getProperty("jawata.dist.root");
        if (dist == null || dist.isBlank()) {
            return Optional.empty();
        }
        java.nio.file.Path jar = java.nio.file.Path.of(dist, "jawata.jar");
        if (!java.nio.file.Files.isRegularFile(jar)) {
            return Optional.empty();
        }
        ObjectNode server = JSON.createObjectNode();
        server.put("name", SelfEndpoint.SERVER_NAME + "-engine");
        server.put("command", org.jawata.mcp.runtime.ChildJvm.binary(null, "java").toString());
        ArrayNode args = server.putArray("args");
        args.add("-jar");
        args.add(jar.toString());
        args.add("--mcp");
        ArrayNode env = server.putArray("env");
        env.addObject().put("name", "JAWATA_MCP_URL").put("value", mcp.urlWithSession());
        env.addObject().put("name", "JAWATA_KEY").put("value", mcp.token());
        // The program is told no tool names: the engine narrows the list it answers this session by the plan's allowance (the seat's tools and the
        // gate of every step ahead), so a copy of the seat's list here could only disagree with it (28hb B2).
        return Optional.of(server);
    }

    private static Thread drain(Process child, StringBuilder tail) {
        Thread drain = new Thread(() -> {
            try (BufferedReader err = new BufferedReader(new InputStreamReader(child.getErrorStream(), StandardCharsets.UTF_8))) {
                for (String line = err.readLine(); line != null; line = err.readLine()) {
                    synchronized (tail) {
                        if (tail.length() < STDERR_TAIL_LIMIT) {
                            tail.append(line).append('\n');
                        }
                    }
                }
            } catch (IOException ignored) {
                // the stream dies with the process
            }
        }, "jawata-acp-drain-err");
        drain.setDaemon(true);
        drain.start();
        return drain;
    }

    /** The brain's stdio as JSON-RPC lines: one request at a time, the brain's own requests answered while a reply is awaited. */
    /**
     * Why a write a brain's own editor asks for in a permission request is refused (28h-bugfixes H27 (d)): a hire that claimed files writes
     * only inside them. None for a request that writes nothing, names no file, or comes from a brain of no hire.
     *
     * @param tool   the request's {@code toolCall}
     * @param planId the plan id of the hire the brain works for, empty for none
     * @param folder the folder the brain runs in, from which a relative path is read; null for none
     */
    static Optional<String> outsideTheClaims(JsonNode tool, String planId, java.nio.file.Path folder) {
        String kind = tool.path("kind").asText("");
        boolean writes = "edit".equals(kind) || "delete".equals(kind) || "move".equals(kind)
            || RunEffects.isCliEditor(RunEffects.bareName(tool.path("title").asText("")));
        if (planId.isEmpty() || !writes) {
            return Optional.empty();
        }
        List<String> named = new ArrayList<>();
        TestFirst.writtenFile(new ToolCall("Write", tool.path("rawInput"))).ifPresent(named::add);
        for (JsonNode location : tool.path("locations")) {
            if (location.path("path").isTextual()) {
                named.add(location.path("path").asText());
            }
        }
        List<java.nio.file.Path> files = new ArrayList<>();
        for (String path : named) {
            try {
                java.nio.file.Path file = java.nio.file.Path.of(path);
                files.add(file.isAbsolute() || folder == null ? file : folder.resolve(file));
            } catch (java.nio.file.InvalidPathException notAPath) {
                // a value that is no path names no file to judge
            }
        }
        return files.isEmpty() ? Optional.empty() : HireRegistry.shared().writeRefusal(planId, files);
    }

    private static final class Wire {

        private final BufferedReader in;
        private final OutputStream out;
        /** Whether a tool name is on the list the brain's seat may use: asked at each permission request, so a plan's allowance decides it as it stands. */
        private final java.util.function.Predicate<String> allowed;
        final List<JsonNode> events = new ArrayList<>();
        private final Process child;
        private HiredBrain.Ceilings ceilings;
        private int steps;
        private double spent;
        int unreadable;
        boolean collect;
        String stoppedBy;
        /** The tool calls open right now, by their id; the time any of them is open is time in a tool. */
        private final java.util.Set<String> openCalls = new java.util.HashSet<>();
        /** When the first of the calls now open was opened, in nanoseconds; 0 when none is open. */
        private long openedAt;
        /** Milliseconds this turn in which at least one tool call was open, summed from the moments the updates were read. */
        long toolMillis;
        /** Called with each piece of the answer the moment it is read, so a host sees it stream; null when nobody is listening. */
        Consumer<String> onText;
        /** Called with each tool call update the moment it is read; null when nobody is listening. */
        Consumer<JsonNode> onToolUpdate;
        /** Called with each thinking chunk and each plan update the moment it is read; null when nobody is listening. */
        Consumer<JsonNode> onThinking;
        /** Whether the brain's own editors and shell are withheld, so a permission request for one is refused whatever the allowlist says. */
        private final OwnTools ownTools;
        /** The plan id of the hire this brain works for (28h-bugfixes H27 (d)); empty for a brain of no hire, whose writes no claim bounds. */
        String planId = "";
        /** What the brain's program says over ACP, asked for the rules that belong to one program. */
        AcpAdapter adapter = AcpAdapter.NEUTRAL;
        /** The folder the brain runs in, from which a relative path it writes is read; null when it has none. */
        java.nio.file.Path folder;

        private Optional<String> outsideTheClaims(JsonNode tool) {
            return AcpBrainSession.outsideTheClaims(tool, planId, folder);
        }

        Wire(Process child, java.util.function.Predicate<String> allowed, HiredBrain.Ceilings ceilings, OwnTools ownTools) {
            this.child = child;
            this.in = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
            this.out = child.getOutputStream();
            this.allowed = allowed;
            this.ceilings = ceilings;
            this.ownTools = ownTools;
        }

        /** Whether a permission request asks for a tool of the brain's own that this brain is refused: edits and commands, or only commands. */
        private boolean withheld(JsonNode tool) {
            String kind = tool.path("kind").asText("");
            String title = tool.path("title").asText("");
            if (ownTools == OwnTools.WITHHELD) {
                // a jawata call is not the brain's own tool: what a hire may call of jawata's is its seat's list, held at the call (28hb-121:
                // a hire that may not edit, such as a tester running jawata's shell, now has its own tools withheld)
                return WRITING_KINDS.contains(kind) && !title.startsWith("mcp__")
                    || adapter.canWithholdOwnEditors() && OWN_WRITERS.contains(RunEffects.bareName(title));
            }
            // a worker keeps its editors; a command of its own is refused, a jawata call is not one
            return "execute".equals(kind) && !title.startsWith("mcp__")
                || adapter.canWithholdOwnEditors() && OWN_SHELL.contains(RunEffects.bareName(title));
        }

        /** Readies the wire for the next prompt's answer: what streams from here on is that answer, not an earlier one or a history a load replayed. */
        void beginTurn(HiredBrain.Ceilings turnCeilings, Consumer<String> text, Consumer<JsonNode> toolUpdate, Consumer<JsonNode> thinking) {
            ceilings = turnCeilings;
            onText = text;
            onToolUpdate = toolUpdate;
            onThinking = thinking;
            events.clear();
            openCalls.clear();
            openedAt = 0;
            toolMillis = 0;
            steps = 0;
            spent = 0;
            stoppedBy = null;
            collect = true;
        }

        private synchronized void send(ObjectNode message) throws IOException {
            out.write((message.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        /** Sends a notification, from any thread: the answer to a request being read on another thread is not waited for here. */
        void notifyBrain(String method, Consumer<ObjectNode> fill) throws IOException {
            ObjectNode notification = JSON.createObjectNode();
            notification.put("jsonrpc", "2.0");
            notification.put("method", method);
            fill.accept(notification.putObject("params"));
            send(notification);
        }

        /** The next line the brain wrote, or null at the end of its output. Lines that are not JSON are counted. */
        private JsonNode next() throws IOException {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    return JSON.readTree(line);
                } catch (IOException e) {
                    unreadable++;
                }
            }
            return null;
        }

        /** The error object of the last reply the brain gave to a request, or null when that reply was a result. */
        private JsonNode lastError;

        /** Whether the brain refused to open a session for want of a login and the login it was then sent failed. */
        private boolean loginFailed;

        /** Whether the last reply was a refusal that says the user must log in first, in the words that make it worth sending the login. */
        boolean refusedForWantOfLogin() {
            return lastError != null && lastError.path("message").asText("").toLowerCase(java.util.Locale.ROOT).contains("authentication required");
        }

        /** Sends a request and returns its result, or null when the brain ended or answered with an error. */
        JsonNode call(int id, String method, Consumer<ObjectNode> fill) throws IOException {
            ObjectNode request = JSON.createObjectNode();
            request.put("jsonrpc", "2.0");
            request.put("id", id);
            request.put("method", method);
            fill.accept(request.putObject("params"));
            send(request);
            for (JsonNode message = next(); message != null; message = next()) {
                if (message.has("id") && !message.has("method")) {
                    if (message.get("id").asInt(-1) == id) {
                        lastError = message.get("error");
                        return lastError != null ? null : message.path("result");
                    }
                } else if (message.has("id")) {
                    answerRequest(message);
                } else if (collect && "session/update".equals(message.path("method").asText())) {
                    JsonNode update = message.path("params").path("update");
                    events.add(update);
                    noteToolTime(update);
                    noteProgress(update);
                    if (onText != null && "agent_message_chunk".equals(update.path("sessionUpdate").asText())) {
                        onText.accept(update.path("content").path("text").asText(""));
                    }
                    String updateKind = update.path("sessionUpdate").asText();
                    if (onToolUpdate != null && ("tool_call".equals(updateKind) || "tool_call_update".equals(updateKind))) {
                        onToolUpdate.accept(update);
                    }
                    if (onThinking != null && ("agent_thought_chunk".equals(updateKind) || "plan".equals(updateKind))) {
                        onThinking.accept(update);
                    }
                    if (exceeded(update)) {
                        HostProcesses.reap(child);
                        return null;
                    }
                }
            }
            return null;
        }

        /**
         * Adds to {@link #toolMillis} the time between a tool call opening and its last open call closing, read at the moments the updates
         * arrive: a call is open from its {@code tool_call} until an update of it says completed or failed, and two calls open together
         * count once. A call still open when the turn ends is closed by {@link #closeToolTime()}.
         */
        private void noteToolTime(JsonNode update) {
            String kind = update.path("sessionUpdate").asText();
            String id = update.path("toolCallId").asText("");
            String status = update.path("status").asText("");
            if ("tool_call".equals(kind) && !"completed".equals(status) && !"failed".equals(status)) {
                if (openCalls.isEmpty()) {
                    openedAt = System.nanoTime();
                }
                openCalls.add(id);
            } else if (("tool_call".equals(kind) || "tool_call_update".equals(kind)) && ("completed".equals(status) || "failed".equals(status))
                && openCalls.remove(id) && openCalls.isEmpty()) {
                toolMillis += (System.nanoTime() - openedAt) / 1_000_000L;
            }
        }

        /** Closes the time of any call still open at the end of the turn, so a brain stopped in a tool counts the time it spent there. */
        void closeToolTime() {
            if (!openCalls.isEmpty()) {
                toolMillis += (System.nanoTime() - openedAt) / 1_000_000L;
                openCalls.clear();
            }
        }

        /**
         * Tells the registry of running hires what this update shows of the hire on this thread: one more tool call, or the context size and
         * cost a usage report carries. A report is read as the brain sent it; a figure it does not carry is passed on as absent.
         */
        private void noteProgress(JsonNode update) {
            String kind = update.path("sessionUpdate").asText();
            Optional<Boolean> compaction = adapter.compactionIn(update);
            if (compaction.isPresent()) {
                // The brain compacting its context is not a tool call of the hire's work.
                HireRegistry.shared().noteCompaction(compaction.get());
            } else if ("agent_message_chunk".equals(kind)) {
                // 28h z85: its text as it arrives, so the lines it writes for its lead can be read while it runs.
                HireRegistry.shared().noteText(update.path("content").path("text").asText(""));
            } else if ("tool_call".equals(kind)) {
                HireRegistry.shared().noteToolCall(update.path("toolCallId").asText(""), update.path("title").asText(""), update.path("rawInput"));
            } else if ("tool_call_update".equals(kind) && update.path("rawInput").isObject() && !update.path("rawInput").isEmpty()) {
                // 28h z129: Claude's adapter sends a call's input after opening it, so the call's line is written again with it.
                HireRegistry.shared().noteCallInput(update.path("toolCallId").asText(""), update.path("rawInput"));
            } else if ("usage_update".equals(kind)) {
                JsonNode used = update.path("used");
                JsonNode amount = update.path("cost").path("amount");
                HireRegistry.shared().noteUsage(used.isNumber() ? java.util.OptionalLong.of(used.asLong()) : java.util.OptionalLong.empty(),
                    amount.isNumber() ? OptionalDouble.of(amount.asDouble()) : OptionalDouble.empty());
            }
            if ("tool_call_update".equals(kind)) {
                // 28h-C26-25: the status, the diff block and the output text this update carries, kept for the call beside its line.
                HireRegistry.shared().noteCallUpdate(update.path("toolCallId").asText(""), update);
            }
            // 28hb-231: the end of a call, whether or not the same update also carried its input, so the hire's facts stop showing it as current.
            String status = update.path("status").asText("");
            if ("tool_call_update".equals(kind) && ("completed".equals(status) || "failed".equals(status))) {
                HireRegistry.shared().noteToolCallEnd(update.path("toolCallId").asText(""));
            }
        }

        /** Counts a streamed tool call or cost against the ceilings as it arrives; true, with {@link #stoppedBy} set, once one is passed. */
        private boolean exceeded(JsonNode update) {
            String kind = update.path("sessionUpdate").asText();
            if ("tool_call".equals(kind)) {
                steps++;
            } else if ("usage_update".equals(kind) && update.path("cost").path("amount").isNumber()) {
                spent = update.path("cost").path("amount").asDouble();
            }
            if (ceilings.maxToolSteps() > 0 && steps > ceilings.maxToolSteps()) {
                stoppedBy = "tool steps: " + steps + " over the ceiling of " + ceilings.maxToolSteps();
            } else if (ceilings.maxCostUsd() != null && spent > ceilings.maxCostUsd()) {
                stoppedBy = "cost: " + spent + " over the ceiling of " + ceilings.maxCostUsd();
            }
            return stoppedBy != null;
        }

        /** The tool of the resident a permission request names, in the form the brain's program spells it in the title or in its raw input; null for any other. */
        private String residentToolNamedBy(JsonNode tool, String title) {
            String named = adapter.residentToolIn(title);
            return named != null ? named : adapter.residentToolOf(tool.path("rawInput"));
        }

        /**
         * FX-E4: a call of the resident's shell that the seat's list allows is put to the person when the brain's program has no hook guard and
         * the access policy asks (an absent file, key or other value asks too); it then stays allowed only when the installed asker answers yes.
         * A request already rejected is never put to the person.
         *
         * @param wanted        {@code allow} or {@code reject}, as the seat's list, the claims and the lookup rule decided
         * @param ofTheResident the tool of the resident the request names, or null
         * @param tool          the request's {@code toolCall}
         * @return {@code wanted}, or {@code reject} when the person was to be asked and did not say yes
         */
        private String putToThePersonIfShell(String wanted, String ofTheResident, JsonNode tool) {
            // A program that does not read the Claude form as the resident's tool (ofTheResident null) still names jawata's shell by it; bareName strips
            // only jawata's own server prefix, so another server's tool named shell stays "mcp__other__shell" and is not the resident's.
            String name = tool.path("title").asText(tool.path("kind").asText(""));
            boolean residentShell = RESIDENT_SHELL.equals(ofTheResident)
                || ofTheResident == null && name.startsWith("mcp__") && RESIDENT_SHELL.equals(RunEffects.bareName(name));
            if (!"allow".equals(wanted) || !residentShell || adapter.carriesHookGuard()) {
                return wanted;
            }
            var file = policyFile.get();
            if (file.isPresent() && !AccessPolicy.asksBeforeShell(file.get())) {
                return wanted;
            }
            ToolAsker asking = asker;
            return asking != null && asking.allows(tool).orElse(false) ? wanted : "reject";
        }

        /** Answers a request the brain sent: a permission request by the seat's allowlist, anything else as not supported. */
        private void answerRequest(JsonNode request) throws IOException {
            ObjectNode reply = JSON.createObjectNode();
            reply.put("jsonrpc", "2.0");
            reply.set("id", request.get("id"));
            if ("session/request_permission".equals(request.path("method").asText())) {
                JsonNode tool = request.path("params").path("toolCall");
                String name = tool.path("title").asText(tool.path("kind").asText(""));
                String ofTheResident = residentToolNamedBy(tool, name);
                // D22, the loop for lookups: a seat that may use the shell is still refused a text search over Java source
                boolean listed = allowed.test(name) || allowed.test(RunEffects.bareName(name))
                    || ofTheResident != null && allowed.test(ofTheResident);
                // A call of the resident is never "a command of the brain's own", whatever kind the brain files it under (agy files a tool of an MCP
                // server as kind execute, which a brain whose own tools are withheld is refused).
                String wanted = listed && (ofTheResident != null || !withheld(tool)) && LookupDriver.refusal(tool.path("rawInput")).isEmpty() ? "allow" : "reject";
                // 28h-bugfixes H27 (d): the brain's own editor writes only inside the files its hire claimed
                if ("allow".equals(wanted) && ofTheResident == null && outsideTheClaims(tool).isPresent()) {
                    wanted = "reject";
                }
                wanted = putToThePersonIfShell(wanted, ofTheResident, tool);
                String chosen = null;
                for (JsonNode option : request.path("params").path("options")) {
                    if (option.path("kind").asText("").startsWith(wanted)) {
                        chosen = option.path("optionId").asText();
                        break;
                    }
                }
                ObjectNode outcome = reply.putObject("result").putObject("outcome");
                if (chosen == null) {
                    outcome.put("outcome", "cancelled");
                } else {
                    outcome.put("outcome", "selected");
                    outcome.put("optionId", chosen);
                }
            } else {
                ObjectNode error = reply.putObject("error");
                error.put("code", METHOD_NOT_FOUND);
                error.put("message", "this client does not serve " + request.path("method").asText());
            }
            send(reply);
        }
    }
}
