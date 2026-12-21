package org.jawata.mcp.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.LongSupplier;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.Judgement;
import org.jawata.mcp.execution.RunEffects;
import org.jawata.mcp.execution.SeatHire;
import org.jawata.mcp.execution.TreeAttribution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Reads the hires out of the tool calls a brain streams (Sprint 28h, S9, E3): a call to the engine's {@code hire} tool is a hire, and its
 * updates say who was hired, with what brief, and in the end how it went. Nothing is estimated: the seat and brief come from the call's
 * input, the brain and model from the seat file the call names, and the tokens and cost from the answer the hire gave. An update that is
 * not about a hire is ignored.
 *
 * <p>A hire's identity here is its tool call's id, because the engine's own plan id exists only in the answer, and an identity that changed
 * when the hire finished would make one row two.</p>
 */
final class HireWatch {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MAIN = "main";

    /** What is known of one hire so far. */
    private static final class Live {
        final String id;
        final long startedMs;
        String seat = "";
        String task = "";
        /** What the hire works on, in its hirer's few words (28h-bugfixes D4): from its call's task, else from the engine's registry; kept once read. */
        String workingOn = "";
        String hirer = "";
        /** The folder the hire ran in, from its call's {@code workingDirectory}: where a rejected proposal's files are put back. */
        String workingDirectory = "";
        String answer = "";
        String seatFile = "";
        /** The engine's own plan id for this hire, from its answer; the name a later hire gives in {@code fixes}. */
        String enginePlan = "";
        Optional<String> brain = Optional.empty();
        Optional<String> model = Optional.empty();
        Optional<String> parent = Optional.empty();
        Optional<String> brainSessionId = Optional.empty();
        /** How the hire ended, one of the six kinds (FX-E5); set when an answer ends the card as done or failed, and absent while it runs and when it was refused. */
        Optional<org.jawata.mcp.execution.HireOutcome.Kind> outcome = Optional.empty();
        /** The first name the hire carries: read from the registry while it runs and from its answer once it has answered (Stage 24, D55). */
        Optional<String> name = Optional.empty();
        /** The slash command the seat file gives the seat, when it gives one. */
        Optional<String> seatCommand = Optional.empty();
        List<String> changedFiles = List.of();
        /** The change file by file as old and new text, when the hire's answer carried it. */
        List<TreeAttribution.FileChange> changes = List.of();
        /** The changed files whose texts were too large to carry. */
        List<String> changesOmitted = List.of();
        boolean asked;
        String state = HireEntry.RUNNING;
        long endedMs = -1;
        long tokens;
        OptionalDouble cost = OptionalDouble.empty();
        /** How many files the hire's answer says its run changed; absent when the answer carries no count (Stage 27 (u)): a count nobody took is not zero. */
        java.util.OptionalInt changedCount = java.util.OptionalInt.empty();
        /** How the hire's run used jawata, as its answer reported it (Stage 27 (o)); absent when the answer carries none. */
        Optional<JsonNode> toolUse = Optional.empty();
        /** Tool calls the hire made, as its answer counted them (D10). */
        int toolSteps;
        /** The lines of the tool calls the hire made, in order, as its answer listed them: the tool and what it looked at (28h D57 (i), z129). */
        List<String> callLines = List.of();
        /** What the hire's answer said of each call beyond its line (28h-C26-25 B), by the call's position among {@link #callLines}; none for a call it said nothing of. */
        java.util.Map<Integer, HireRegistry.CallDetail> callDetails = java.util.Map.of();
        /** Code changes the hire's brain made by hand, outside any engine tool, as its answer counted them (D10). */
        int editsByHand;
        /** Whether an issuer gave the hire instructions that name tools, so an edit it made by hand was made where a tool was named (D10). */
        boolean instructed;
        /** Why the engine refused the hire before any brain started (28h z39); absent for every other hire. */
        Optional<String> refusal = Optional.empty();
        /** Why the hire failed, in the engine's words, with the check that did not pass (28h-bugfixes H9); absent for a hire that did not fail. */
        Optional<String> ended = Optional.empty();
        /** The engine version the hire ran on, from its answer (28h-bugfixes H20 (e)); absent until it has answered. */
        Optional<String> engineVersion = Optional.empty();

        Live(String id, long startedMs) {
            this.id = id;
            this.startedMs = startedMs;
        }
    }

    /**
     * What the hire tool's answer says in {@code brain.model} when the seat file, the person's pick and the registry setting all named no
     * model (the tool's own wording, in {@code HireTool}); it is the absence of a model and is never shown as one.
     */
    private static final String NO_MODEL_NAMED = "THE BRAIN'S OWN DEFAULT";

    /** What the card says beside a cost that is the last figure the brain reported: the hire ended without its brain's final cost event. */
    private static final String LAST_FIGURE_NOTE = "the cost shown is the last figure its brain reported while it ran";

    private final LongSupplier clock;
    /** How long a running hire may show no sign of life before its card says stalled. */
    private final long stallSeconds;
    private final java.util.function.Supplier<String> registry;
    private final Map<String, Live> hires = new LinkedHashMap<>();
    /** The id of the hire an observed update has just marked accepted-with-fix, until {@link #takeFixed()} hands it on. */
    private String justFixed;
    /** The ids of the hires whose accepted-with-fix this watch has already marked for hand-on, so a fix is marked once per hire. */
    private final Set<String> fixesMarked = new HashSet<>();

    /** @param clock the time in milliseconds, supplied so a test can say how long a hire ran */
    HireWatch(LongSupplier clock) {
        this(clock, () -> "");
    }

    /**
     * @param clock    the time in milliseconds, supplied so a test can say how long a hire ran
     * @param registry the text of the model registry setting, read each time a seat file names no model: the engine runs the hire on the
     *                 registry's model for the seat's brain then, so the card names it while the hire runs
     */
    HireWatch(LongSupplier clock, java.util.function.Supplier<String> registry) {
        this(clock, registry, USE_THE_REGISTRYS_CEILING);
    }

    /** Stands for the ceiling the registry holds, which is the host's setting when it set one: read when a card is made, not when the watch is. */
    private static final long USE_THE_REGISTRYS_CEILING = -1;

    /**
     * @param clock        the time in milliseconds, supplied so a test can say how long a hire ran
     * @param registry     the text of the model registry setting, read each time a seat file names no model
     * @param stallSeconds how long a running hire may show no sign of life before its card says it has stalled (28h Stage 27, z28)
     */
    HireWatch(LongSupplier clock, java.util.function.Supplier<String> registry, long stallSeconds) {
        this.stallSeconds = stallSeconds;
        this.clock = clock;
        this.registry = registry;
    }

    /** The entry this update shows, or none when the update is not about a hire. */
    synchronized Optional<HireEntry> observe(JsonNode update) {
        String id = update.path("toolCallId").asText("");
        if (id.isEmpty()) {
            return Optional.empty();
        }
        Live hire = hires.get(id);
        if (hire == null) {
            if (!isHireCall(update)) {
                return Optional.empty();
            }
            hire = new Live(id, clock.getAsLong());
            hires.put(id, hire);
        }
        JsonNode rawInput = update.path("rawInput");
        // Cursor wraps a tool's arguments: {providerIdentifier, toolName, args}; Claude sends the arguments themselves.
        // Antigravity wraps the arguments of a call of a server in its own configuration: {ServerName, ToolName, Arguments}.
        readInput(hire, rawInput.has("toolName") && rawInput.path("args").isObject() ? rawInput.get("args")
            : rawInput.has("ToolName") && rawInput.path("Arguments").isObject() ? rawInput.get("Arguments") : rawInput);
        String status = update.path("status").asText("");
        if ("failed".equals(status)) {
            // A hire call that came back failed was refused or went out empty: no hire exists for it, so it leaves no card (28h D57 (i)). A hire
            // that did start and whose call the brain gave up on is shown by the engine's own events, as a card of its own.
            hires.remove(id);
            return Optional.empty();
        }
        if ("completed".equals(status)) {
            readAnswer(hire, update);
        }
        if (hire.seat.isEmpty()) {
            // A call that names nobody, as the brain first streams it or as it ended (a completed call whose answer is the engine's refusal of
            // empty arguments), has no agent to show: a card with none in it would stay for the rest of the conversation. A hire that did start
            // is shown by the engine's own events, which carry its seat.
            if ("completed".equals(status)) {
                hires.remove(id);
            }
            return Optional.empty();
        }
        return Optional.of(entryOf(hire));
    }

    /**
     * The per-role figures of the measures (D10) over every hire seen, from the hires' own answers: the tokens and tool calls each reported,
     * and, for a developer, the code changes its brain made by hand in a hire whose instructions named tools. A chief engineer's edit orders
     * given where a tool existed are not counted: an instruction names a tool and does not label an edit order, so that part of D10 has
     * nothing to read yet and is reported by the server as not measured.
     */
    synchronized List<RoleFigures> figures() {
        return RoleFigures.of(hires.values().stream()
            .map(h -> new RoleFigures.HireFacts(h.seat, h.tokens, h.toolSteps, h.instructed ? h.editsByHand : 0, 0))
            .toList());
    }

    /** Every hire seen, in the order they began. */
    synchronized List<HireEntry> entries() {
        return hires.values().stream().map(this::entryOf).toList();
    }

    /** The hire with this id, if the agent saw it. */
    synchronized Optional<HireEntry> entry(String planId) {
        return Optional.ofNullable(hires.get(planId)).map(this::entryOf);
    }

    /**
     * The files a finished hire changed when the person has not yet been asked about them: present once per hire, for a hire that ended well and
     * changed files. That list is the hire's proposal. A hire that failed, changed nothing or has already been asked about is not asked again.
     */
    synchronized Optional<Proposal> proposalToAsk(String planId) {
        Live hire = hires.get(planId);
        // A chat puts a permission request to the person only when it carries a diff, and answers any other "allow once" at once; a request with
        // nothing to show would record a yes the person never gave, so a hire with no file to draw is not put to anyone.
        if (hire == null || hire.asked || !HireEntry.DONE.equals(hire.state) || hire.changedFiles.isEmpty() || hire.changes.isEmpty()) {
            return Optional.empty();
        }
        hire.asked = true;
        return Optional.of(new Proposal(hire.changedFiles, hire.changes, hire.changesOmitted, hire.workingDirectory));
    }

    /**
     * What a hire proposes: the files it changed, each with its old and new text where the hire's answer carried it, those it could not show,
     * and the folder it ran in (empty when its call named none).
     */
    record Proposal(List<String> files, List<TreeAttribution.FileChange> changes, List<String> omitted, String directory) {
    }

    /**
     * The card an observed hire has just marked accepted-with-fix, handed over once so the server can show and record the change; none when
     * no update since the last call marked one.
     */
    synchronized Optional<HireEntry> takeFixed() {
        String id = justFixed;
        justFixed = null;
        return id == null ? Optional.empty() : entry(id);
    }

    /**
     * Gives a hire's entry as it now stands, after the person's answer to its proposal was judged in the engine's registry; none when the agent
     * never saw the hire. It writes nothing: the person's word is the registry's ({@link HireRegistry#judge}), and the entry reads it from there.
     */
    synchronized Optional<HireEntry> answered(String planId) {
        return entry(planId);
    }

    /**
     * The key the engine's registry judges this hire's result under: the engine's own plan id when its answer gave one, else the id this watch
     * knows the hire by (a card whose engine plan is not known yet has no other name); the id itself when the agent never saw the hire.
     */
    synchronized String judgementKeyOf(String id) {
        Live hire = hires.get(id);
        return hire == null ? id : judgementKeyOf(hire);
    }

    private static String judgementKeyOf(Live hire) {
        return hire.enginePlan.isBlank() ? hire.id : hire.enginePlan;
    }

    /**
     * The registry judged a plan (the person answered its proposal, or a lead sent a fix): the card of that hire changes, and when the lead
     * accepted it with a fix the card is held to be handed on by {@link #takeFixed()}. A fix is marked for hand-on once per hire, however many
     * later judged events of its plan arrive. A plan this watch never saw has no card to change.
     */
    private Optional<Seen> judged(HireRegistry.Event event) {
        for (Live hire : hires.values()) {
            if (event.planId().equals(judgementKeyOf(hire))) {
                Optional<Judgement> judgement = HireRegistry.shared().judgementOf(event.planId());
                if (judgement.filter(kept -> kept.by() == Judgement.By.LEAD && Judgement.ACCEPTED_WITH_FIX.equals(kept.word())).isPresent() && fixesMarked.add(hire.id)) {
                    justFixed = hire.id;
                }
                return Optional.of(new Seen(entryOf(hire), false));
            }
        }
        return Optional.empty();
    }

    /** One thing said in a hire: who said it, and the words. */
    record Said(String from, String text, String role, java.util.Optional<org.jawata.mcp.execution.HireRegistry.CallDetail> detail) {

        public Said(String from, String text, String role) {
            this(from, text, role, java.util.Optional.empty());
        }
    }

    /**
     * What was said in one hire, in order: the brief its issuer gave, the tool calls the hire made (one {@code tool} turn each: by name as its
     * answer listed them, or by title as its brain streamed them while it still runs), then the answer the hire gave once it has finished. A hire still running has said nothing yet and an answer that holds
     * no text adds no turn, so a failure is never shown as an empty reply. None when the agent never saw a hire with this id.
     */
    synchronized Optional<List<Said>> transcript(String planId) {
        Live hire = hires.get(planId);
        if (hire == null) {
            return Optional.empty();
        }
        List<Said> turns = new java.util.ArrayList<>();
        turns.add(new Said(hire.hirer.isEmpty() ? MAIN : hire.hirer, hire.task, "user"));
        // A finished hire's answer lists its calls; a hire still running has them in the registry, by the titles its brain streamed.
        List<String> calls = !hire.callLines.isEmpty() ? hire.callLines
            : HireRegistry.shared().progress(hire.seat, hire.task).map(HireRegistry.Progress::calls).orElse(List.of());
        // 28h-C26-25: a running hire's calls also keep what their updates said (status, diff, output), by the call's position; a finished hire's
        // answer carries them beside its call lines (slice B).
        java.util.Map<Integer, HireRegistry.CallDetail> details = hire.callLines.isEmpty() ? HireRegistry.shared().callDetails(hire.seat, hire.task) : hire.callDetails;
        for (int index = 0; index < calls.size(); index++) {
            turns.add(new Said(hire.seat, calls.get(index), "tool", Optional.ofNullable(details.get(index))));
        }
        if (!hire.answer.isEmpty()) {
            turns.add(new Said(hire.seat, hire.answer, "assistant"));
        }
        return Optional.of(turns);
    }

    /**
     * Reads the {@code callDetails} of a finished hire's answer (28h-C26-25 B): an object keyed by the call's position, each holding the members its
     * updates carried: {@code status}, {@code diff} ({@code path}, {@code oldText}, {@code newText}) and {@code output}. A member that is absent stays absent;
     * a diff whose old text is JSON null is a new file.
     */
    private static java.util.Map<Integer, HireRegistry.CallDetail> callDetailsOf(JsonNode kept) {
        java.util.Map<Integer, HireRegistry.CallDetail> details = new java.util.HashMap<>();
        kept.fields().forEachRemaining(entry -> {
            JsonNode call = entry.getValue();
            Optional<String> status = call.hasNonNull("status") ? Optional.of(call.get("status").asText()) : Optional.empty();
            Optional<HireRegistry.CallDetail.Diff> diff = call.path("diff").isObject()
                ? Optional.of(new HireRegistry.CallDetail.Diff(call.path("diff").path("path").asText(""),
                    call.path("diff").path("oldText").isTextual() ? call.path("diff").get("oldText").asText() : null, call.path("diff").path("newText").asText("")))
                : Optional.empty();
            Optional<String> output = call.hasNonNull("output") ? Optional.of(call.get("output").asText()) : Optional.empty();
            try {
                details.put(Integer.parseInt(entry.getKey()), new HireRegistry.CallDetail(status, diff, output));
            } catch (NumberFormatException notAPosition) {
                // a key that is no position names no call; it is left out
            }
        });
        return java.util.Map.copyOf(details);
    }

    private static boolean isHireCall(JsonNode update) {
        // Claude names the call in its title (mcp__server__hire) and in _meta; Cursor names the tool in rawInput.toolName.
        for (String name : List.of(update.path("title").asText(""), update.path("_meta").path("claudeCode").path("toolName").asText(""),
                update.path("rawInput").path("toolName").asText(""))) {
            if (!name.isEmpty() && "hire".equals(RunEffects.bareName(name))) {
                return true;
            }
        }
        // 28h z64/z67: Antigravity titles a call of the engine's stdio server "Run mcp_jawata-engine_hire", and one of a server in its own
        // configuration "MCP Tool hire" with the server and the tool in the raw input; a server that is not ours is never taken for the engine.
        return "hire".equals(org.jawata.mcp.execution.AcpBrainSession.residentToolIn(update.path("title").asText("")))
            || "hire".equals(org.jawata.mcp.execution.AcpBrainSession.residentToolOf(update.path("rawInput")));
    }

    private void readInput(Live hire, JsonNode input) {
        if (input.hasNonNull("seat")) {
            hire.seat = input.get("seat").asText();
        }
        if (input.hasNonNull("brief")) {
            hire.task = input.get("brief").asText();
        }
        if (input.hasNonNull("task") && !input.get("task").asText().isBlank()) {
            hire.workingOn = input.get("task").asText().strip();
        }
        if (input.hasNonNull("hirer")) {
            hire.hirer = input.get("hirer").asText();
        }
        if (input.hasNonNull("workingDirectory")) {
            hire.workingDirectory = input.get("workingDirectory").asText();
        }
        if (input.hasNonNull("seatFile") && !input.get("seatFile").asText().equals(hire.seatFile)) {
            hire.seatFile = input.get("seatFile").asText();
            readSeatFile(hire);
        }
    }

    /** The seat brains the Seats page stores, read each time a hire's seat file is read: what the page chose shows on a running card above the seat file's own. */
    private volatile java.util.function.Supplier<String> seatBrains = () -> "";

    /** Installs the source of the stored seat brains (application wiring); none offered reads as nothing stored. */
    void useSeatBrains(java.util.function.Supplier<String> stored) {
        this.seatBrains = stored == null ? () -> "" : stored;
    }

    private void readSeatFile(Live hire) {
        try {
            // Sprint 28h-bugfixes D1: with the settings the studio stores beside the role texts laid over it, as a hire reads it.
            SeatHire file = SeatHire.read(org.jawata.mcp.execution.SeatSettingsService.roleTextLaid(Path.of(hire.seatFile)));
            // A seat file that names no brain does not become Claude on the card.
            if (file.brain() == null) {
                hire.brain = Optional.empty();
                hire.model = Optional.empty();
            } else {
                hire.brain = Optional.of(file.brain().label());
                // The seat file's own word first, then the registry's model for its brain: the order the hire tool runs the hire in.
                hire.model = file.model() == null || file.model().isBlank()
                    ? org.jawata.mcp.execution.Hirer.brainIn(registry.get(), file.brain().label())
                        .map(org.jawata.mcp.execution.Hirer.Brain::model).filter(offered -> !offered.isBlank())
                    : Optional.of(file.model());
            }
            hire.seatCommand = Optional.ofNullable(file.command()).map(command -> "/" + command);
            // 28h Stage 27 (z14) rule 2: the Seats page's choice for the seat is what the hire runs on, so it is what its card shows while it runs
            org.jawata.mcp.execution.SeatSettingsService.storedBrainOf(key -> Optional.of(seatBrains.get()), hire.seat).ifPresent(page ->
                org.jawata.mcp.execution.SeatHire.Brain.named(page[0]).ifPresent(chosen -> {
                    hire.brain = Optional.of(chosen.label());
                    hire.model = page[1] != null ? Optional.of(page[1])
                        : org.jawata.mcp.execution.Hirer.brainIn(registry.get(), chosen.label()).map(org.jawata.mcp.execution.Hirer.Brain::model).filter(offered -> !offered.isBlank());
                }));
        } catch (IOException | RuntimeException e) {
            hire.brain = Optional.empty();
            hire.model = Optional.empty();
            hire.seatCommand = Optional.empty();
        }
    }

    /** The finished hire's own answer: whether it ended clean, what it spent, what it cost. */
    private void readAnswer(Live hire, JsonNode update) {
        JsonNode answer = org.jawata.mcp.execution.StartedHires.answerOf(update);
        if ("running".equals(answer.path("state").asText("")) && answer.hasNonNull("hireId")) {
            // The background answer (Stage 24, M7): the hire is out and no result is in yet. The card stays running until the engine says it
            // ended; this answer only names the hire.
            hire.enginePlan = answer.get("hireId").asText();
            if (answer.hasNonNull("name")) {
                hire.name = Optional.of(answer.get("name").asText());
            }
            return;
        }
        if (answer.path("success").isBoolean() && !answer.get("success").asBoolean() && !answer.hasNonNull("hireId")) {
            // A hire call the engine refused (the access policy, a refused seat, a bad argument) opened no plan, so no engine event will ever
            // end its card; it ends here as refused, which takes it off the live card and counts it as an attempt (28h z42), with the reason.
            // 28h z39: the engine's own kept answer, when it kept one for this very hire, says the reason and whom to hire through.
            Optional<JsonNode> keptRefusal = HireRegistry.shared().answerOf(hire.seat, hire.task).filter(kept -> kept.path("refusedByEngine").asBoolean(false));
            if (keptRefusal.isPresent()) {
                applyAnswer(hire, keptRefusal.get());
                return;
            }
            endAsRefused(hire, "the engine refused this hire before any plan opened: " + answer.path("error").path("message").asText(""));
            return;
        }
        if (!answer.has("cleanExit")) {
            // The brain's echo carries no answer (Cursor sends {"success": true} only). The engine keeps what a hire answered once it ends; with
            // nothing kept the hire is still running, and the engine's own event ends this card, so an echo must not (found live, 2026-11-10).
            Optional<JsonNode> kept = HireRegistry.shared().answerOf(hire.seat, hire.task);
            if (kept.isEmpty()) {
                return;
            }
            answer = kept.get();
        }
        applyAnswer(hire, answer);
    }

    private void applyAnswer(Live hire, JsonNode answer) {
        if (answer.path("refusedByEngine").asBoolean(false)) {
            // 28h z39: the engine refused the hire before any brain started, so no program failed: the card ends as refused and names no
            // brain and no model, though the seat file names them, and carries the reason.
            endAsRefused(hire, "the engine refused this hire before any brain started: " + answer.path("error").asText("")
                + (answer.hasNonNull("hireThrough") ? "; hire it through " + answer.get("hireThrough").asText() : ""));
            return;
        }
        // 28h z90: an answer is judged by the report's own word (HireOutcome#stateOf), so the card and the report agree. Two exemptions stay: an
        // unclean exit or a timeout is not clean whatever else it carries, and an answer with no answer key whose only reason is the empty
        // answer is the echo of a brain that sends {"success": true} and nothing else, which is not a failure.
        List<String> reasons = answer.isMissingNode() ? List.of() : org.jawata.mcp.execution.HireOutcome.reasons(answer);
        boolean echoOnly = !answer.has("answer") && reasons.equals(List.of(org.jawata.mcp.execution.HireOutcome.EMPTY_ANSWER));
        boolean clean = answer.isMissingNode() || !(answer.path("cleanExit").asText("true").equals("false")
            || answer.path("timedOut").asBoolean(false))
            && (echoOnly || org.jawata.mcp.execution.HireOutcome.DONE.equals(org.jawata.mcp.execution.HireOutcome.stateOf(reasons)));
        finish(hire, clean ? HireEntry.DONE : HireEntry.FAILED);
        // FX-E5: a card that is clean by its own rule is done; one that is not takes the outcome the answer works out. Every way not to be clean
        // leaves a reason (an unclean exit and a timeout each give one in HireOutcome#reasons), so the table of kinds always applies.
        hire.outcome = Optional.of(clean ? org.jawata.mcp.execution.HireOutcome.Kind.DONE : org.jawata.mcp.execution.HireOutcome.kindOf(answer));
        // 28h-bugfixes H20 (e): which engine ran it, so a card from before a restart says so
        String version = answer.path("engineVersion").asText("");
        hire.engineVersion = version.isBlank() ? Optional.empty() : Optional.of(version);
        // 28h-bugfixes H9 (F21): a failed card says why, in the report's own words, and which check did not pass
        if (!clean) {
            String why = String.join("; ", reasons);
            String check = "";
            for (JsonNode gate : answer.path("gates")) {
                String verdict = org.jawata.mcp.step.GateOutcome.verdictOf(gate);
                if (!org.jawata.mcp.step.GateOutcome.PASSED.equals(verdict)) {
                    // K6 (Q5.2): the gate's own verdict, printed as the row states it; only a count of errors reads 'reported N error(s)' here
                    check = "check " + gate.path("tool").asText("?") + " " + (verdict.startsWith(org.jawata.mcp.step.GateOutcome.FAILED_PREFIX)
                        ? "reported " + verdict.substring(org.jawata.mcp.step.GateOutcome.FAILED_PREFIX.length()) : verdict);
                    break;
                }
            }
            String said = java.util.stream.Stream.of(why.isBlank() ? (answer.path("timedOut").asBoolean(false) ? "its time ran out" : "") : why, check)
                .filter(part -> !part.isBlank()).collect(java.util.stream.Collectors.joining("; "));
            hire.ended = said.isBlank() ? Optional.empty() : Optional.of(said);
        }
        // The model the hire tool says ran is the first-hand word: it includes the person's pick in the Agent Control panel, which neither the
        // seat file nor the registry shows.
        String ran = answer.path("brain").path("model").asText("");
        if (!ran.isBlank() && !NO_MODEL_NAMED.equals(ran)) {
            hire.model = Optional.of(ran);
        }
        // The same for the brain: after a Replace it is another brain than the one the seat file named when the hire began (D53 (i)).
        String answeredBy = answer.path("brain").path("brain").asText("");
        if (!answeredBy.isBlank()) {
            hire.brain = Optional.of(answeredBy);
        }
        hire.enginePlan = answer.path("plan").asText("");
        if (answer.hasNonNull("name")) {
            hire.name = Optional.of(answer.get("name").asText());
        }
        hire.answer = answer.path("answer").asText("");
        hire.brainSessionId = answer.hasNonNull("brainSessionId") ? Optional.of(answer.get("brainSessionId").asText()) : Optional.empty();
        List<String> files = new java.util.ArrayList<>();
        answer.path("changedFiles").forEach(file -> files.add(file.asText()));
        hire.changedFiles = List.copyOf(files);
        hire.changedCount = answer.path("changedFileCount").isInt() ? java.util.OptionalInt.of(answer.get("changedFileCount").asInt()) : java.util.OptionalInt.empty();
        hire.toolUse = answer.path("toolUse").isObject() ? Optional.of(answer.get("toolUse")) : Optional.empty();
        List<TreeAttribution.FileChange> shown = new java.util.ArrayList<>();
        answer.path("changes").forEach(file -> shown.add(new TreeAttribution.FileChange(file.path("path").asText(),
            file.hasNonNull("oldText") ? file.get("oldText").asText() : null, file.hasNonNull("newText") ? file.get("newText").asText() : null,
            file.path("cleanBefore").asBoolean(false))));
        hire.changes = List.copyOf(shown);
        List<String> omitted = new java.util.ArrayList<>();
        answer.path("changesOmitted").forEach(name -> omitted.add(name.asText()));
        hire.changesOmitted = List.copyOf(omitted);
        hire.toolSteps = answer.path("toolSteps").asInt(0);
        List<String> called = new java.util.ArrayList<>();
        // 28h z129: each call's line names what it looked at; a record written before lines were kept names the tools alone.
        answer.path(answer.has("callLines") ? "callLines" : "toolsCalled").forEach(name -> called.add(name.asText()));
        hire.callLines = List.copyOf(called);
        hire.callDetails = callDetailsOf(answer.path("callDetails"));
        hire.editsByHand = answer.path("codeChangesByHand").asInt(0);
        hire.instructed = answer.path("instructionScore").path("instructionsIssued").asInt(0) > 0;
        JsonNode tokens = answer.path("tokens");
        if (tokens.isObject()) {
            hire.tokens = tokens.hasNonNull("spent") ? tokens.get("spent").asLong()
                : tokens.path("input").asLong() + tokens.path("output").asLong() + tokens.path("reasoning").asLong();
        }
        if (answer.path("costUsd").isNumber()) {
            hire.cost = OptionalDouble.of(answer.get("costUsd").asDouble());
            // 28hb-157: a stopped hire has no final cost event; the engine kept the last figure its brain reported while it ran, and the card says so
            if (answer.path(HireRegistry.Ended.COST_IS_LAST_REPORTED).asBoolean(false)) {
                hire.ended = Optional.of(hire.ended.map(said -> said + "; ").orElse("") + LAST_FIGURE_NOTE);
            }
        }
    }

    /** A card this watch shows for a hire: the entry, and whether the host has not seen this card before. */
    record Seen(HireEntry entry, boolean created) {
    }

    /**
     * What the engine's registry says about a hire, as a card (Stage 24, M8): a hire that started or finished. A hire the principal's own brain
     * issued already has a card from that brain's call, which the event links to by seat and brief and by the plan id the call's answer gave; a
     * hire a lead issued has none, and the event creates it, with the plan id as its id. Nothing here reads a brain's echo.
     */
    synchronized Optional<Seen> engineEvent(HireRegistry.Event event) {
        if ("judged".equals(event.kind())) {
            return judged(event);
        }
        Live hire = null;
        for (Live other : hires.values()) {
            boolean byPlan = !event.planId().isEmpty() && event.planId().equals(other.enginePlan);
            // Only a card whose call is still open can be the one this event is for: a refused call's card has ended, and a retry of the same call
            // (found by the C24 audit of the live runs) would otherwise have its events land on that failed card.
            boolean byCall = other.endedMs < 0 && other.enginePlan.isEmpty() && other.seat.equals(event.seat()) && other.task.equals(event.brief());
            if (byPlan || byCall) {
                hire = other;
                break;
            }
        }
        boolean created = false;
        if (hire == null) {
            if (event.planId().isEmpty()) {
                return Optional.empty();
            }
            hire = new Live(event.planId(), clock.getAsLong());
            hire.seat = event.seat();
            hire.task = event.brief();
            hires.put(hire.id, hire);
            created = true;
        }
        hire.enginePlan = event.planId();
        if (!event.name().isEmpty()) {
            hire.name = Optional.of(event.name());
        }
        if ("finished".equals(event.kind()) && event.answer() != null) {
            applyAnswer(hire, event.answer());
        }
        return Optional.of(new Seen(entryOf(hire), created));
    }

    /** Ends the card of a hire that never ran: it names no brain and no model, though the seat file names them, and carries the reason. */
    private void endAsRefused(Live hire, String why) {
        finish(hire, HireEntry.REFUSED);
        hire.brain = Optional.empty();
        hire.model = Optional.empty();
        hire.refusal = Optional.of(why);
    }

    private void finish(Live hire, String state) {
        if (hire.endedMs < 0) {
            hire.endedMs = clock.getAsLong();
        }
        hire.state = state;
    }

    private HireEntry entryOf(Live hire) {
        long end = hire.endedMs >= 0 ? hire.endedMs : clock.getAsLong();
        // While the hire runs, what its brain has reported so far is read from the engine's registry of running hires; once it has answered,
        // the figures are the answer's own.
        Optional<HireRegistry.Progress> live = HireEntry.RUNNING.equals(hire.state)
            ? HireRegistry.shared().progress(hire.seat, hire.task) : Optional.empty();
        OptionalDouble cost = live.isPresent() && live.get().costUsd().isPresent() ? live.get().costUsd() : hire.cost;
        int steps = live.map(HireRegistry.Progress::toolSteps).orElse(hire.toolSteps);
        OptionalLong context = live.map(HireRegistry.Progress::contextTokens).orElse(OptionalLong.empty());
        // A hire whose brain is compacting its context is still running; its card says what it is doing.
        String state = HireEntry.RUNNING.equals(hire.state) && HireRegistry.shared().compacting(hire.seat, hire.task)
            ? HireEntry.COMPACTING : hire.state;
        // A running hire that has shown no sign of life for the first ceiling says so, before the engine's second ceiling stops it (28h Stage 27, z28).
        if (HireEntry.RUNNING.equals(state)
            && HireRegistry.shared().planOf(hire.seat, hire.task).map(plan -> HireRegistry.shared().idleSecondsOf(plan))
                .filter(idle -> idle.isPresent() && idle.getAsLong() >= (stallSeconds >= 0 ? stallSeconds : HireRegistry.shared().quietCeiling())).isPresent()) {
            state = HireEntry.STALLED;
        }
        if (hire.name.isEmpty()) {
            hire.name = HireRegistry.shared().nameOf(hire.seat, hire.task);
        }
        // 28h-bugfixes: a hire made by its role's name carries no role file in its call, so its program and model come from the engine's registry
        // while it runs; once read they stay, so a stopped or failed card still names them.
        if (hire.brain.isEmpty()) {
            hire.brain = HireRegistry.shared().brainOf(hire.seat, hire.task);
        }
        if (hire.model.isEmpty()) {
            hire.model = HireRegistry.shared().modelOf(hire.seat, hire.task);
        }
        // 28h-bugfixes D4: a hire a lead issued shows its task through the registry while it runs; once read it stays, for the ended card's "Did:"
        if (hire.workingOn.isEmpty()) {
            hire.workingOn = HireRegistry.shared().taskOf(hire.seat, hire.task).orElse("");
        }
        // THE PARENT FROM WHO ISSUED THE HIRE (Stage 24, D55): the caller's id is the plan id of the lead's own hire, so the lead is the hire
        // whose plan id it names. This wins over the guess by seat name that readInput makes, which cannot tell two project managers apart.
        HireRegistry.shared().leadPlanOf(hire.seat, hire.task).ifPresent(leadPlan -> hires.values().stream()
            .filter(other -> other != hire && leadPlan.equals(HireRegistry.shared().planOf(other.seat, other.task).orElse(other.enginePlan)))
            .findFirst().ifPresent(lead -> hire.parent = Optional.of(lead.id)));
        // 28h z85: what the running hire says it is doing, the latest STEP: line it has finished; an ended hire's card says how it ended instead.
        Optional<String> step = HireEntry.RUNNING.equals(hire.state)
            ? HireRegistry.shared().planOf(hire.seat, hire.task).flatMap(HireRegistry.shared()::latestStepOfPlan)
            : Optional.empty();
        return new HireEntry(hire.id, hire.seat, hire.brain, hire.model, state, end - hire.startedMs, hire.tokens, cost,
            hire.task, hire.parent, hire.brainSessionId, HireRegistry.shared().judgementOf(judgementKeyOf(hire)).map(Judgement::word), levelOf(hire), steps, context, hire.seatCommand,
            hire.enginePlan.isBlank() ? Optional.empty() : Optional.of(hire.enginePlan), hire.name, hire.changedCount, hire.toolUse, hire.refusal, step,
            hire.workingOn, hire.ended, hire.engineVersion, hire.outcome);
    }

    /** How many hires the agent saw above this one, so a root is level 0, the chief engineer it hires 1, and the developer under that 2. */
    private int levelOf(Live hire) {
        int level = 0;
        Optional<String> above = hire.parent;
        while (above.isPresent() && level < 16) {
            Live up = hires.get(above.get());
            if (up == null) {
                break;
            }
            level++;
            above = up.parent;
        }
        return level;
    }
}
