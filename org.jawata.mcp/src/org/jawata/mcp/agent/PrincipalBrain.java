package org.jawata.mcp.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.BrainRoster;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.OwnWrites;
import org.jawata.mcp.execution.ScheduledHires;
import org.jawata.mcp.execution.SeatBrains;
import org.jawata.mcp.execution.SeatHire;
import org.jawata.mcp.execution.SeatPrompts;
import org.jawata.mcp.execution.SeatTree;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.execution.TreeAttribution;
import org.jawata.spi.host.McpEndpoint;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What answers a host's prompt (Sprint 28h, S7a, D1): the principal seat, main, run in a hired brain through the engine's ACP client. The
 * prompt goes to the brain, the brain is given the engine as its one tool server and the allowlist the hirer builds for main, and what the
 * brain says reaches the host as it is said. Each answered prompt leaves a hire record; the brain's session id is kept, so the next prompt
 * of the same connection continues the same brain session.
 *
 * <p>The brain is named by one host setting, {@value #SETTING}: a JSON object {@code {"command":[...],"env":{...}}}, the command line the
 * brain's own installation defines. With none, the agent says so and stays silent otherwise, as before.</p>
 */
public final class PrincipalBrain implements AgentBrain {

    /** The host setting that names the brain to hire for the principal seat. */
    public static final String SETTING = Hirer.MAIN_BRAIN_SETTING;

    /** The seat whose file names the brain of a side discussion; a file that names none leaves it on the principal's brain. */
    static final String SIDE_SEAT = "btw";

    static final String CONSULTANT_SEAT = "consultant";

    /** What a consultant of the side panel is told before its own instructions. */
    private static final String CONSULT_OPENING = "You are the consultant the person asked for a second opinion, in a panel beside their "
        + "conversation with jawata's agent. You may read the project's files and use the jawata analysis tools for what the question needs; "
        + "you change nothing. The person may ask you further questions. When you are asked to summarize for main, give your findings and what "
        + "the discussion with the person settled.";

    /**
     * One answered prompt, as the hire record says it.
     *
     * @param seat           the seat that ran
     * @param command        the program that was started
     * @param brainSessionId the brain's own session id, if it opened one
     * @param toolSteps      the tool calls the brain made
     * @param clean          whether the brain ended cleanly
     * @param stoppedBy      the ceiling that stopped it, if one did
     * @param elapsed        how long the prompt took
     * @param vendor         the brain product the command started, named as its dialect names itself, or none when the command names none
     */
    public record HireRecord(String seat, List<String> command, Optional<String> brainSessionId, int toolSteps, boolean clean,
            Optional<String> stoppedBy, Duration elapsed, Optional<String> vendor) {
    }

    private final HostProcesses host;
    private volatile Optional<AcpBrainSession.Program> program;
    private HireSite site; // guarded by starting: the folder is the conversation's, told by the host when it opens
    private final SelfEndpoint self;
    private final List<String> engineTools;
    private final Hirer hirer;
    private final HiredBrain.Ceilings ceilings;
    private final List<HireRecord> records = new ArrayList<>();
    private volatile Optional<String> resume = Optional.empty();
    /** The principal seat's own instructions, as its file says them now; none outside a seats folder (D53 (h)). */
    private final java.util.function.Supplier<Optional<String>> stance;
    /**
     * The brain process of this conversation (D53 (g)); changed only under {@link #starting}, and volatile so that Stop can reach it without
     * the lock: a person's Stop must never wait behind anything (28h S19, his report 2026-11-17).
     */
    private volatile AcpBrainSession.Conversation conversation;
    private final Object starting = new Object();
    /** Whether the brain is answering a prompt right now; a brain answers a change of its options only when its turn is over. */
    private volatile boolean turnRunning;
    /** Why the last turn's brain did not load, and why the open session is not on the model picked; empty when both are well (28h-bugfixes M6). */
    private volatile String sessionFailure = "";
    /** Whether this is a consultant of the side panel, whose calls only read (28h-bugfixes 1a M7). */
    private boolean consult;
    private volatile String modelFailure = "";

    /** A model the person picked while a turn ran, for the brain to move to before the next prompt; the row names it meanwhile. */
    private volatile Optional<String> pendingModel = Optional.empty();
    /** Set when the person has chosen another brain: the process goes at the next prompt, so the prompt running now is not cut off. */
    private volatile boolean brainChanged;
    /**
     * The model to move the brain's session to once it is open: what the principal's setting names beside its command line, or what the person
     * chose on the row. A model the brain does not offer is left alone, and the session stays on the brain's own default.
     */
    private Optional<String> preferredModel = Optional.empty();

    /**
     * The model the session of the program main is on was last on, with that program (row 28hb-254). The menu is given it, and the models the
     * program offered ({@link AcpBrainSession#offeredBy}), while that program is between two sessions, as at the first message of a conversation
     * opened again, when the session started ahead is closed and the conversation's own is loaded. Before, the menu was given nothing in that
     * time, and an options update sent then (another agent's models arriving from the background read) showed the bare agent until the turn ended.
     */
    private record LastOn(AcpBrainSession.Program program, Optional<AcpBrainSession.Model> model) {
    }

    private volatile LastOn lastOn;

    /** Keeps the model an open session of the program main is on is on, for the time between two sessions of that program. */
    private void noteLastOn(AcpBrainSession.Conversation open) {
        program.ifPresent(running -> lastOn = new LastOn(running, open.currentModel()));
    }

    /** What the session of the program main is on was last on, while that program has no session and no other has been picked; none otherwise. */
    private Optional<LastOn> betweenSessions() {
        LastOn last = lastOn;
        return last != null && !brainChanged && program.filter(last.program()::equals).isPresent() ? Optional.of(last) : Optional.empty();
    }

    /** The agent program this conversation runs on, when it is one the engine describes; it says whether a compaction size can take effect. */
    private volatile Optional<org.jawata.mcp.execution.SeatHire.Brain> kind = Optional.empty();
    /** The compaction size chosen for this conversation's seat, in tokens, zero for none (28h-bugfixes D3); its brain is started with it. */
    private volatile long compactAt;
    /** What a prompt is answered with while there is no brain to start. */
    private volatile String noBrain = AgentFace.NO_BRAIN;
    /** Pictures that go with the next prompt. */
    private volatile List<JsonNode> images = List.of();

    /** The correction for an own write of the main seat, owed to its brain at its next prompt (28h Stage 27 (z2)); empty when none is owed. */
    private volatile String owedCorrection = "";
    /** The conversation the brain comes into at its next prompt, after a reopen or a switch (28h-bugfixes 2a_2 P2); null while it carries on. */
    private volatile Reopen reopening;
    /** What the next prompt opens with about the conversation the brain came into, by his rule's case; empty when nothing is owed. */
    private volatile String owedNote = "";
    /** Whether that note goes into the brain's own reloaded session, which already holds the seat's text, or into a new one. */
    private volatile boolean noteOnOwnSession;

    /** A conversation to come into, and the turns it holds, oldest first. */
    private record Reopen(String conversation, List<AgentRecorder.Turn> turns) {
    }

    /** At most how long a summary of the left-out turns may be, in characters; the recent turns get the rest of the budget (2a_2 P3). */
    static final int SUMMARY_LIMIT = 6_000;

    /**
     * Writes the summary of the turns a handover leaves out, or none when it could not be made (2a_2 P3): asked once per reopen or switch, and
     * only when the conversation is longer than the handover allows.
     */
    private volatile java.util.function.Function<List<AgentRecorder.Turn>, Optional<String>> summaries = this::summarizeOnce;

    /** Makes the summaries with {@code made} instead of the brain's own program (tests, a stand-in that counts or fails). */
    void summarizeWith(java.util.function.Function<List<AgentRecorder.Turn>, Optional<String>> made) {
        summaries = made;
    }

    /** How long the summary of the left-out turns may take, in seconds, whoever makes it (28h-bugfixes K1): it holds up the person's prompt. */
    static final int SUMMARY_SECONDS = 120;

    private volatile int summarySeconds = SUMMARY_SECONDS;

    /** Sets the seconds the summary may take instead of {@value #SUMMARY_SECONDS} (tests, which must not wait two minutes). */
    void summaryClock(int seconds) {
        summarySeconds = seconds;
    }

    /**
     * The handover a brain that is not in its own session gets: the most recent turns, and the summary of those left out, which is asked for only
     * when some are left out; when it cannot be made, the note says no summary was made.
     */
    private String given(Handover.Case how, List<AgentRecorder.Turn> turns, String summary) {
        Handover.Recent whole = Handover.recent(turns, Handover.BUDGET);
        if (whole.given() == whole.total() && !whole.clipped()) {
            return Handover.note(how, whole, "");
        }
        return Handover.note(how, Handover.recent(turns, Handover.BUDGET - SUMMARY_LIMIT), summary);
    }

    /** The turns a handover leaves out of these, oldest first; none when the whole conversation fits the budget. */
    private static List<AgentRecorder.Turn> leftOutOf(List<AgentRecorder.Turn> turns) {
        Handover.Recent whole = Handover.recent(turns, Handover.BUDGET);
        if (whole.given() == whole.total() && !whole.clipped()) {
            return List.of();
        }
        return turns.subList(0, turns.size() - Handover.recent(turns, Handover.BUDGET - SUMMARY_LIMIT).given());
    }

    /** The summary made for one reopen outside the lock (28h-bugfixes K1), kept for that reopen only; its text is empty when none was made. */
    private record Summarised(Reopen reopen, String text) {
    }

    private volatile Summarised summarised;

    /** The summary made for this reopen before the lock was taken; empty when none was made, so the note says so. */
    private String summaryMadeFor(Reopen comingIn) {
        Summarised made = summarised;
        return made != null && made.reopen() == comingIn ? made.text() : "";
    }

    /**
     * Makes the summary of the turns a reopen leaves out, once, before {@link #starting} is taken (28h-bugfixes K1), so a summary that is slow
     * never holds another start. Only a reopen that will be given the turns is summarised: one whose program kept its own session of the
     * conversation is reloaded, and a reload that fails is told without a summary.
     */
    private void summariseOutsideTheLock(Reopen pending) {
        if (pending == null || summarised != null && summarised.reopen() == pending) {
            return;
        }
        boolean keepsItsOwn = currentBrain().flatMap(name -> MainSessions.installed().flatMap(sessions -> sessions.sessionOf(pending.conversation(), name)))
            .isPresent();
        List<AgentRecorder.Turn> leftOut = keepsItsOwn ? List.of() : leftOutOf(pending.turns());
        if (leftOut.isEmpty()) {
            return;
        }
        String text = madeWithinTheClock(leftOut).map(String::strip).map(said -> said.length() > SUMMARY_LIMIT ? said.substring(0, SUMMARY_LIMIT) : said)
            .orElse("");
        summarised = new Summarised(pending, text);
    }

    /** Asks the summary maker, whoever it is, on a thread of its own and gives up after {@link #summarySeconds}, interrupting it. */
    private Optional<String> madeWithinTheClock(List<AgentRecorder.Turn> leftOut) {
        java.util.concurrent.FutureTask<Optional<String>> task = new java.util.concurrent.FutureTask<>(() -> summaries.apply(leftOut));
        Thread maker = new Thread(task, "jawata-principal-summary");
        maker.setDaemon(true);
        maker.start();
        try {
            return task.get(summarySeconds, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException unanswered) {
            task.cancel(true);
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** The summary of the left-out turns, written once by the brain's own program in a session of its own, in an empty folder and with no tool. */
    private Optional<String> summarizeOnce(List<AgentRecorder.Turn> leftOut) {
        if (program.isEmpty()) {
            return Optional.empty();
        }
        StringBuilder said = new StringBuilder();
        leftOut.forEach(turn -> said.append(Handover.rendered(turn)));
        // the newest part when even the left-out turns are longer than one prompt should carry
        String text = said.length() > 400_000 ? said.substring(said.length() - 400_000) : said.toString();
        Path folder = null;
        try {
            folder = java.nio.file.Files.createTempDirectory("jawata-summary-");
            HiredBrain.Outcome made = AcpBrainSession.run(host, program.get(), HireSite.in(folder),
                "Summarise this earlier part of a conversation between a person and their agent, in at most 3,000 characters: what was asked, what was"
                    + " decided, what was done, and what is still open. Answer with the summary only, and call no tool.\n\n" + text,
                null, List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(summarySeconds)), null, null, null, null, null, AcpBrainSession.OwnTools.KEPT);
            return made.clean() && !made.text().isBlank() ? Optional.of(made.text()) : Optional.empty();
        } catch (IOException failed) {
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } finally {
            if (folder != null) {
                try (var walk = java.nio.file.Files.walk(folder)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
                } catch (IOException ignored) {
                    // whoever creates it removes it; a folder that could not be walked is left to the system's temp sweep
                }
            }
        }
    }

    /**
     * The session id this brain presents to the resident on every tool call (Sprint 28h, S3, D30), so the resident keeps its calls in a
     * history of their own and not in the one shared by callers that send none. One per brain, so two connections do not share one.
     */
    private final String sessionKey = "principal-" + java.util.UUID.randomUUID();

    public PrincipalBrain(HostProcesses host, Optional<AcpBrainSession.Program> program, HireSite site, SelfEndpoint self,
            List<String> engineTools, Hirer hirer, HiredBrain.Ceilings ceilings) {
        this(host, program, site, self, engineTools, hirer, ceilings, Optional::empty);
    }

    PrincipalBrain(HostProcesses host, Optional<AcpBrainSession.Program> program, HireSite site, SelfEndpoint self,
            List<String> engineTools, Hirer hirer, HiredBrain.Ceilings ceilings, java.util.function.Supplier<Optional<String>> stance) {
        this.stance = stance;
        this.host = host;
        this.program = program;
        this.site = site;
        this.self = self;
        this.engineTools = List.copyOf(engineTools);
        this.hirer = hirer;
        this.ceilings = ceilings;
    }

    /**
     * The principal brain for what the engine offers at this moment: the brain the host setting names, the engine's MCP address as its tool
     * server, and the engine's published tools. A connection opened later asks again, so a changed setting takes effect at the next
     * connection.
     */
    public static PrincipalBrain over(EngineApi engine, Path workingDirectory) {
        // 28h z78: the choice the Seats page shows comes first, the one a hire reads. Only where nothing is stored do the seat file and then
        // the host setting decide; a stored brain that cannot be started is said, never replaced by another.
        Optional<Stored> stored = storedChoice(engine, "main");
        Optional<AcpBrainSession.Program> seatProgram = stored.isPresent() ? Optional.empty() : programOfSeat(engine, "main");
        Optional<AcpBrainSession.Program> program = stored.isPresent() ? programNamed(engine, stored.get().brain())
            : seatProgram.or(() -> engine.settings().get(SETTING).flatMap(PrincipalBrain::programOfHostSetting));
        SeatPrompts seats = new SeatPrompts(() -> engine.settings().get(ScheduledHires.SEATS_SETTING).filter(folder -> !folder.isBlank()).map(Path::of));
        // The model the setting names beside its command line is the principal's own; a brain the seat file chose is not the one it describes,
        // so with a brain from the seat file the model is the one that file names beside it (D56 (f)), or the brain's own default.
        Optional<String> model = stored.isPresent() ? stored.map(Stored::model).filter(name -> !name.isBlank())
            : seatProgram.isPresent() ? seats.modelNamedBy("main")
            : engine.settings().get(SETTING).flatMap(Hirer::brainOf).map(Hirer.Brain::model).filter(name -> !name.isBlank());
        SelfEndpoint self = engine.mcp().map(PrincipalBrain::endpointOf).map(endpoint -> endpoint.withDoors(engine.doorSource())).orElse(null);
        List<Map<String, Object>> definitions = engine.tools().getToolDefinitions();
        List<String> tools = definitions.stream().map(d -> String.valueOf(d.get("name"))).toList();
        Set<String> codeChanging = codeChangingTools(definitions);
        // D51: who hires whom is what the seat files of the seats folder declare, laid over the signed tree.
        Hirer hirer = new Hirer(SeatTree.forSetting(engine.settings().get(ScheduledHires.SEATS_SETTING), codeChanging).tree(), Map.of(), codeChanging);
        // 28h-bugfixes H35: main runs without a wall clock, as every hire does (z132); thirty minutes reaped main in the middle of a long turn
        PrincipalBrain principal = new PrincipalBrain(HostProcesses.system(), program, HireSite.in(workingDirectory), self, tools, hirer,
            HiredBrain.Ceilings.none(), () -> seats.text("main"));
        principal.preferredModel = model;
        // 28h-bugfixes D3: the program named the way the choice above named it, and the size the Seats page chose for main
        principal.kind = stored.isPresent() ? org.jawata.mcp.execution.SeatHire.Brain.named(stored.get().brain())
            : seatProgram.isPresent() ? seats.brainNamedBy("main").flatMap(org.jawata.mcp.execution.SeatHire.Brain::named)
            : program.flatMap(start -> vendorOf(start.command())).flatMap(org.jawata.mcp.execution.SeatHire.Brain::named);
        principal.compactAt = seats.compactionSizeOf("main");
        if (stored.isPresent() && program.isEmpty()) {
            principal.noBrain = stored.get().cannot();
        }
        return principal;
    }

    /**
     * The brain of a side discussion (D53 (b)): the program the side setting names, and the principal's where it names none. It answers as itself,
     * without the principal seat's instructions: a side discussion is a question beside the work.
     */
    public static PrincipalBrain forSide(EngineApi engine, Path workingDirectory) {
        PrincipalBrain principal = over(engine, workingDirectory);
        Optional<Stored> stored = storedChoice(engine, SIDE_SEAT);
        Optional<AcpBrainSession.Program> side = stored.isPresent() ? programNamed(engine, stored.get().brain())
            : programOfSeat(engine, SIDE_SEAT).or(() -> principal.program);
        PrincipalBrain discussion = new PrincipalBrain(principal.host, side, principal.site, principal.self, principal.engineTools, principal.hirer,
            principal.ceilings);
        discussion.preferredModel = stored.map(Stored::model).filter(name -> !name.isBlank());
        discussion.noBrain = stored.isPresent() ? stored.get().cannot() : principal.noBrain;
        // 28h-bugfixes D3: btw's own program and its own size, never main's
        SeatPrompts seats = new SeatPrompts(() -> engine.settings().get(ScheduledHires.SEATS_SETTING).filter(folder -> !folder.isBlank()).map(Path::of));
        Optional<org.jawata.mcp.execution.SeatHire.Brain> ownSeat = seats.brainNamedBy(SIDE_SEAT).flatMap(org.jawata.mcp.execution.SeatHire.Brain::named);
        discussion.kind = stored.isPresent() ? org.jawata.mcp.execution.SeatHire.Brain.named(stored.get().brain())
            : ownSeat.isPresent() && programOfSeat(engine, SIDE_SEAT).isPresent() ? ownSeat : principal.kind;
        discussion.compactAt = seats.compactionSizeOf(SIDE_SEAT);
        return discussion;
    }

    /**
     * The brain of a consult (28h-bugfixes 1a, M7): the program and model the Seats page names for the consultant, its own instructions, and
     * tools that only read. It is a conversation of its own beside main's. The consultant's rule holds here as on a hire: it is not started on
     * main's own company's agent, and the person is told why.
     */
    public static PrincipalBrain forConsult(EngineApi engine, Path workingDirectory) {
        PrincipalBrain principal = over(engine, workingDirectory);
        SeatPrompts seats = new SeatPrompts(() -> engine.settings().get(ScheduledHires.SEATS_SETTING).filter(folder -> !folder.isBlank()).map(Path::of));
        Optional<Stored> stored = storedChoice(engine, CONSULTANT_SEAT);
        Optional<AcpBrainSession.Program> program = stored.isPresent() ? programNamed(engine, stored.get().brain())
            : programOfSeat(engine, CONSULTANT_SEAT);
        PrincipalBrain consultant = new PrincipalBrain(principal.host, program, principal.site, principal.self,
            principal.engineTools.stream().filter(org.jawata.mcp.execution.ConsultAccess::reads).toList(), principal.hirer, principal.ceilings,
            () -> seats.text("consult"));
        consultant.consult = true;
        consultant.preferredModel = stored.isPresent() ? stored.map(Stored::model).filter(name -> !name.isBlank())
            : seats.modelNamedBy(CONSULTANT_SEAT);
        consultant.kind = stored.isPresent() ? org.jawata.mcp.execution.SeatHire.Brain.named(stored.get().brain())
            : seats.brainNamedBy(CONSULTANT_SEAT).flatMap(org.jawata.mcp.execution.SeatHire.Brain::named);
        consultant.compactAt = seats.compactionSizeOf(CONSULTANT_SEAT);
        consultant.noBrain = stored.isPresent() ? stored.get().cannot()
            : "The consultant has no agent of its own: choose one for it on the studio's Seats page.";
        Optional<String> refusal = program.flatMap(start -> consultantRefusal(engine, consultant.kind
            .map(org.jawata.mcp.execution.SeatHire.Brain::label).or(() -> vendorOf(start.command())).orElse("")));
        if (refusal.isPresent()) {
            consultant.program = Optional.empty();
            consultant.noBrain = "The consultant was not started: " + refusal.get() + ". Set its agent on the studio's Seats page.";
        }
        return consultant;
    }

    /**
     * The consultant's rule as the ACP server asks it for a pick in the consult's panel (C1b-2 audit): why the consultant may not run on the brain
     * of that name, or none. The same rule a new consult is started under.
     */
    static java.util.function.Function<String, Optional<String>> consultRule(EngineApi engine) {
        return brainName -> consultantRefusal(engine, brainName);
    }

    /** The consultant's rule, asked as the hire tool asks it: main's company and the consultant's must be known and differ. */
    private static Optional<String> consultantRefusal(EngineApi engine, String consultantBrain) {
        Hirer rule = new Hirer(SeatTree.forSetting(engine.settings().get(ScheduledHires.SEATS_SETTING), Set.of()).tree(), Map.of(), Set.of());
        // 28h-bugfixes H11: main's vendor is that of the agent the Seats page stores for main, which the chat's main runs on; the older main setting
        // only where nothing is stored. Seen 2026-12-04: the setting named Cursor while main ran on Claude Code, and the consult was refused.
        Optional<Hirer.Brain> main = storedChoice(engine, "main").map(Stored::brain).filter(brain -> !brain.isBlank())
            .flatMap(brain -> engine.settings().get(Hirer.BRAINS_SETTING).flatMap(registry -> Hirer.brainIn(registry, brain)))
            .or(() -> engine.settings().get(Hirer.MAIN_BRAIN_SETTING).flatMap(Hirer::brainOf));
        Optional<Hirer.Brain> own = engine.settings().get(Hirer.BRAINS_SETTING).flatMap(registry -> Hirer.brainIn(registry, consultantBrain));
        if (main.isPresent()) {
            rule = rule.withBrain("main", main.get());
        }
        if (own.isPresent()) {
            rule = rule.withBrain(CONSULTANT_SEAT, own.get());
        }
        return rule.refuseKnown("main", CONSULTANT_SEAT);
    }

    /** What is stored for one seat: the brain and model to start, and what the person is told when that brain cannot be started. */
    private record Stored(String brain, String model, String cannot) {
    }

    /**
     * The choice the Seats page shows for {@code seat}, read as a hire reads it: the brain under its own name, and the registry's model where the
     * entry names none. None only when nothing is stored for the seat. A choice that cannot be read is answered with no brain and the sentence
     * saying so, so that no other agent is started in its place (28h z78).
     */
    private static Optional<Stored> storedChoice(EngineApi engine, String seat) {
        Optional<SeatBrains.Store> store = SeatBrains.installed();
        // An opened store whose file cannot be read answers null, which is unreadable and not "nothing stored".
        String text = store.isPresent() ? store.get().text() : engine.settings().get(SettingKeys.SEATS_BRAINS.name()).orElse("");
        List<SeatBrains.Notice> rows;
        try {
            rows = SeatBrains.listed(text);
        } catch (IllegalArgumentException unreadable) {
            return Optional.of(new Stored("", "", AgentFace.NO_BRAIN + " The stored agent choices could not be read. " + SeatBrains.WHERE));
        }
        return rows.stream().filter(row -> row.seat().equals(seat) && !row.brain().isBlank()).findFirst().map(row -> {
            String brain = SeatHire.Brain.named(row.brain()).map(SeatHire.Brain::label).orElse(row.brain());
            String model = SeatBrains.modelOf(row.model(), engine.settings().get(Hirer.BRAINS_SETTING).orElse(""), brain);
            return new Stored(brain, model, unavailable(row));
        });
    }

    /** The program the brain registry starts {@code brain} with; none when there is no registry or it does not offer that brain. */
    private static Optional<AcpBrainSession.Program> programNamed(EngineApi engine, String brain) {
        return engine.settings().get(Hirer.BRAINS_SETTING).flatMap(registry -> AcpBrainSession.programFor(registry, brain));
    }

    /** What the person is told when the stored choice cannot be started. */
    private static String unavailable(SeatBrains.Notice stored) {
        return AgentFace.NO_BRAIN + " Seat '" + stored.seat() + "' is set to run on '" + stored.brain()
            + "', which the brain registry does not offer. " + SeatBrains.WHERE;
    }

    /**
     * The program of the brain a seat's own file names (D53 (j)): the default the person set in the studio's Seats view, read for each new
     * conversation. None when the file names no brain or the registry has no program for it, and the host setting then decides.
     */
    private static Optional<AcpBrainSession.Program> programOfSeat(EngineApi engine, String seat) {
        Optional<Path> folder = engine.settings().get(ScheduledHires.SEATS_SETTING).filter(text -> !text.isBlank()).map(Path::of);
        Optional<String> registry = engine.settings().get(Hirer.BRAINS_SETTING);
        if (folder.isEmpty() || registry.isEmpty()) {
            return Optional.empty();
        }
        return new SeatPrompts(() -> folder).brainNamedBy(seat).flatMap(brain -> AcpBrainSession.programFor(registry.get(), brain));
    }

    /**
     * The published tools that change code, read from the flag each tool publishes of itself ({@code _meta."jawata/changesCode"}, the
     * engine's own answer to "did this call change code?") instead of from a list kept here. The annotations cannot answer it:
     * {@code destructiveHint} is absent for {@code format}, {@code quick_fix}, {@code refactoring} and {@code dependency}, which change
     * code. The principal is a lead: it carries every other tool and none of these, so the code is changed by the seats that are allowed
     * to, never by the one that decides, and a tool added later is held back from it the day it says it changes code.
     */
    static Set<String> codeChangingTools(List<Map<String, Object>> definitions) {
        return SeatTree.codeChangingIn(definitions);
    }

    /** The program the host setting's command line starts, running as the brain its command line is the binary of; as none when no brain is. */
    private static Optional<AcpBrainSession.Program> programOfHostSetting(String setting) {
        return AcpBrainSession.parseProgram(setting, "").map(bare -> bare.named(vendorOf(bare.command()).orElse("")));
    }

    /**
     * The brain product a start command runs, named the way its dialect names itself ({@code cursor}, {@code copilot},
     * {@code claude-code}, {@code codex}): the first word of the command line that is the binary of one of them, taken without its folder
     * and its {@code .exe} or {@code .cmd}. None when no word is, because a vendor is read from the command line and never guessed.
     */
    static Optional<String> vendorOf(List<String> command) {
        for (String word : command) {
            String name = word.substring(Math.max(word.lastIndexOf('/'), word.lastIndexOf('\\')) + 1).toLowerCase(java.util.Locale.ROOT);
            name = name.replaceFirst("\\.(exe|cmd|bat)$", "");
            Optional<SeatHire.Brain> brain = SeatHire.Brain.named(name).filter(known -> known != SeatHire.Brain.SCRIPT);
            if (brain.isEmpty()) {
                // the other binaries a brain is started by, from its description: an ACP adapter's name, or another name it installs as
                String started = name;
                brain = SeatHire.Brain.programs().stream().filter(known -> known.program().otherNames().contains(started)
                    || known.program().acp().stream().anyMatch(start -> start.program().equals(started))).findFirst();
            }
            if (brain.isPresent()) {
                return Optional.of(brain.get().label());
            }
        }
        return Optional.empty();
    }

    private static SelfEndpoint endpointOf(McpEndpoint endpoint) {
        return new SelfEndpoint(endpoint.url().toString(), endpoint.key().orElse(""));
    }

    @Override
    public void answer(String prompt, Consumer<String> chunks) {
        answer(prompt, chunks, null);
    }

    @Override
    public java.util.Optional<String> toolSessionKey() {
        return self == null ? java.util.Optional.empty() : java.util.Optional.of(sessionKey);
    }

    @Override
    public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls) {
        answer(prompt, chunks, toolCalls, null);
    }

    @Override
    public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls, Consumer<JsonNode> thinking) {
        if (program.isEmpty()) {
            chunks.accept(noBrain);
            return;
        }
        sessionFailure = "";
        long started = System.nanoTime();
        boolean[] streamed = {false};
        HiredBrain.Outcome outcome;
        List<JsonNode> pictures = images;
        images = List.of();
        TreeAttribution census = null;
        String refusal;
        try {
            // B1FIX2: a prompt for a chat other than the one the open door was built under starts the conversation again, with its door built after the tie
            closeWhenTheChatMoved();
            AcpBrainSession.Conversation brain = conversation();
            // A model picked while the last turn ran moves the session now, between two turns, when the brain answers at once.
            pendingModel.ifPresent(model -> {
                pendingModel = Optional.empty();
                choose(brain, model);
            });
            census = censusBeforeTurn();
            atTurnStart = org.jawata.mcp.execution.HireRegistry.shared().workMark();
            Optional<String> onBefore = brain.currentModel().map(AcpBrainSession.Model::value);
            turnRunning = true;
            try {
                String owed = owedCorrection;
                owedCorrection = "";
                outcome = brain.prompt(opening(owed.isEmpty() ? prompt : owed + "\n\n" + prompt), pictures, ceilings,
                    piece -> {
                        streamed[0] = true;
                        chunks.accept(piece);
                    }, toolCalls, thinking);
            } finally {
                turnRunning = false;
            }
            // Row 28hb-254: a model the agent's own session moved to during the turn (the person typed /model into it) is the conversation's
            // model from here on, so a later session of the conversation is put on it and not back on the one chosen before. A pick made in
            // the menu during the turn still waits, and wins.
            Optional<String> onAfter = brain.currentModel().map(AcpBrainSession.Model::value);
            if (onAfter.isPresent() && !onAfter.equals(onBefore) && pendingModel.isEmpty()) {
                preferredModel = onAfter;
            }
            noteLastOn(brain);
            refusal = brain.refusal();
        } catch (IOException e) {
            sessionFailure = brainLabel() + ": jawata's agent could not reach its brain: " + e.getMessage();
            chunks.accept("jawata's agent could not reach its brain: " + e.getMessage());
            return;
        }
        outcome.brainSessionId().ifPresent(id -> resume = Optional.of(id));
        if (!streamed[0] && !outcome.text().isBlank()) {
            chunks.accept(outcome.text());
        }
        if (outcome.brainSessionId().isEmpty()) {
            // Most often a brain that wants its user signed in: the panel says so instead of staying silent (D53 (b)).
            // 28h z55, his word: a brain that is not connected is said, with the way to connect it, and never met with silence.
            sessionFailure = noSession(vendorOf(program.get().command()).map(BrainRoster::labelOf), refusal);
            chunks.accept(sessionFailure);
        }
        // 28h Stage 27 (z2): the main seat edits no code. Its brain keeps an editor of its own (Cursor's agent runs in its normal mode, which keeps
        // `hire` for it), so what it wrote outside the documents is read from its stream: the person sees the correction in the chat, and the
        // brain is told it at its next turn. Nothing is put back, because a revert cannot tell the brain's edit from the person's own.
        // C27, his word that it must not be possible: what the brain wrote to the folder, by any means, is read from the folder itself, and code that
        // was clean before the turn is put back.
        // 28h-bugfixes 1a M2 (Decision F): that holds while autocontinue is on; switched off, main works itself and its edits are its work.
        // A consultant changes nothing either (28h-bugfixes 1a M7); a brain that keeps its own editor has its code put back the same way.
        String correction = consult ? putBackCode(census, outcome.toolCalls())
            : mode != org.jawata.mcp.execution.Mode.TEAM ? "" : String.join("\n\n", java.util.stream.Stream.of(OwnWrites.correction(OwnWrites.flags(outcome.toolCalls())),
                putBackCode(census, outcome.toolCalls())).filter(text -> !text.isEmpty()).toList());
        if (!correction.isEmpty()) {
            chunks.accept("\n\n" + correction);
            owedCorrection = correction;
        }
        synchronized (records) {
            records.add(new HireRecord("main", program.get().command(), outcome.brainSessionId(), outcome.toolSteps(), outcome.clean(),
                outcome.stoppedBy(), Duration.ofNanos(System.nanoTime() - started), vendorOf(program.get().command())));
        }
    }

    /**
     * What the person is told when the brain opened no session: which brain, what it said, and, when it said nothing or asked for a login, how to
     * connect it. The editor that hears this may have no jawata studio, so the terminal comes first.
     */
    static String noSession(Optional<String> brainLabel, String refusal) {
        String said = brainLabel.orElse("The brain") + " did not open a session" + (refusal.isBlank() ? "" : ": " + refusal) + ".";
        if (!refusal.isBlank() && !AcpBrainSession.asksForLogin(refusal)) {
            return said;
        }
        return said + CONNECT_HINT;
    }

    /** How a person connects a brain that asks for a login; the editor that hears this may have no jawata studio, so the terminal comes first. */
    static final String CONNECT_HINT = " If it is not connected: run its own login in a terminal, or, if you use jawata studio, press Connect beside it in"
        + " jawata studio, Seats (its own login opens your browser).";

    /** The name the person knows the brain by. */
    private String brainLabel() {
        return program.flatMap(known -> vendorOf(known.command())).map(BrainRoster::labelOf).orElse("The brain");
    }

    /** Moves the session to the picked model, and keeps why when it offers models and not that one. */
    private void choose(AcpBrainSession.Conversation brain, String model) {
        AcpBrainSession.ModelChoice choice = brain.chooseModel(model);
        // A session that names no models (one loaded again) cannot say that it lacks this one.
        modelFailure = choice.moved() || choice.offered().isEmpty() ? "" : brainLabel() + ": " + choice.said();
    }

    @Override
    public Optional<String> loadFailure() {
        return Optional.of(sessionFailure.isEmpty() ? modelFailure : sessionFailure).filter(why -> !why.isEmpty());
    }

    /** The state of the working folder before a turn, to read afterwards what the brain wrote there by any means; null when there is no folder. */
    private TreeAttribution censusBeforeTurn() {
        HireSite where = site;
        return where == null || where.workingDirectory() == null ? null : TreeAttribution.before(host, where.workingDirectory());
    }

    /**
     * Puts back the code the brain wrote this turn that was clean before it, and says what was put back and what was kept; empty when the brain
     * wrote no code. The main seat edits no code, so this is what makes it impossible for a brain that keeps an editor of its own (C27, his
     * word). A document, a data file or a picture is left; a file that already had changes of the person's is kept and named, not touched.
     */
    private String putBackCode(TreeAttribution census, List<org.jawata.mcp.execution.ToolCall> made) {
        if (census == null) {
            return "";
        }
        TreeAttribution.Attribution seen = census.after();
        // 28h z114: while a hire works, the folder also changes by the hire's hands, and a change is never main's because it happened during
        // main's turn. Then only what main's own calls name as written is its own; without a hire the folder is read as before.
        if (org.jawata.mcp.execution.HireRegistry.shared().workedSince(atTurnStart)) {
            seen = seen.only(org.jawata.mcp.execution.OwnWrites.pathsWritten(made));
        }
        return OwnCodeTakeBack.of(host, site.workingDirectory().toString(), seen);
    }

    /** The hires at work when the running turn started. */
    private org.jawata.mcp.execution.HireRegistry.WorkMark atTurnStart;

    /** The brain process of this conversation, started if there is none, it has died, or the person has chosen another brain. */
    private AcpBrainSession.Conversation conversation() throws IOException {
        // 28h-bugfixes K1: the summary of a reopened conversation is made here, under its clock and outside the lock, never inside it
        summariseOutsideTheLock(reopening);
        synchronized (starting) {
            if (brainChanged && conversation != null) {
                conversation.close();
                conversation = null;
            }
            if (brainChanged) {
                resume = Optional.empty();
                brainChanged = false;
            }
            // 28h-bugfixes 1a M2: a switch since this conversation opened reopens it on the same brain session, so the next turn has the new tools.
            if (toolsChanged && conversation != null) {
                conversation.close();
                conversation = null;
            }
            toolsChanged = false;
            // 28h-bugfixes 2a_2 P2: a conversation reopened or switched to another program chooses its program's own kept session first
            Reopen comingIn = reopening;
            reopening = null;
            if (comingIn != null) {
                if (conversation != null) {
                    conversation.close();
                    conversation = null;
                }
                comeInto(comingIn);
            }
            if (conversation == null || !conversation.alive()) {
                boolean on = mode == org.jawata.mcp.execution.Mode.TEAM;
                if (consult) {
                    org.jawata.mcp.execution.ConsultAccess.mark(sessionKey);
                } else {
                    org.jawata.mcp.execution.PrincipalGrant.set(sessionKey, mode);
                }
                // B1FIX2: the chat this door is built under, so that a prompt after the tie moved can see it has moved
                String tiedTo = org.jawata.mcp.execution.HireRegistry.shared().rootOf(sessionKey);
                doorChat = tiedTo == null || tiedTo.equals(sessionKey) ? null : tiedTo;
                AcpBrainSession.Conversation started = AcpBrainSession.Conversation.start(host, program.get(), siteWithAutonomyFile(),
                    self == null ? null : self.forSession(sessionKey), consult ? engineTools : org.jawata.mcp.execution.PrincipalGrant.mainTools(on
                        ? hirer.allowlist("main", engineTools) : engineTools, mode), resume, ceilings,
                    consult || on ? AcpBrainSession.OwnTools.WITHHELD : AcpBrainSession.OwnTools.KEPT);
                // 28h D57 (j), now with autocontinue on: the principal changes no code, so its brain's own editors and shell are withheld, for any
                // brain. Off (28h-bugfixes 1a M2, Decision F), it keeps its editors and the engine's shell, and its own shell stays withheld.
                // The model the person or the studio chose, applied through the brain's own model option once its session is open (D54 (a)).
                modelFailure = "";
                preferredModel.ifPresent(model -> choose(started, model));
                if (comingIn != null && resume.isPresent() && !started.reloaded()) {
                    // 2a_2 P2 (d): its own session was asked for and not reloaded: a new session, given the conversation, and told the reload failed
                    owedNote = given(Handover.Case.RELOAD_FAILED, comingIn.turns(), summaryMadeFor(comingIn));
                    noteOnOwnSession = false;
                }
                // Published only now: the model lookups read this field without the lock (28h z48), and must never see a session half set up.
                noteLastOn(started);
                conversation = started;
            }
            return conversation;
        }
    }

    /**
     * What the brain is sent for the first prompt it sees: the principal seat's own instructions, what has been said so far when it came in part
     * way through, and the prompt. A later prompt is the prompt alone, because the brain's session already holds the rest (D53 (h)).
     */
    private String opening(String prompt) {
        // 28h-bugfixes 2a_2 P2: after a reopen or a switch the prompt opens with which case the brain came in under, and what it is given
        String note = owedNote;
        owedNote = "";
        if (resume.isPresent() && (note.isEmpty() || noteOnOwnSession)) {
            return note + prompt;
        }
        StringBuilder opening = new StringBuilder();
        if (consult) {
            opening.append(CONSULT_OPENING).append("\n\n");
            stance.get().ifPresent(text -> opening.append(text).append("\n\n"));
        } else {
            stance.get().ifPresent(text -> opening.append("You are jawata, the principal agent the person is talking to in this conversation.\n\n").append(text).append("\n\n")
                .append("Those rules are for work. A greeting or a plain question is answered at once, in a sentence or two, without calling a tool.\n\n"));
        }
        if (!note.isEmpty()) {
            opening.append(note);
        }
        return opening.append(prompt).toString();
    }

    @Override
    public Optional<String> programSession() {
        return resume;
    }

    @Override
    public Optional<String> sessionName() {
        AcpBrainSession.Conversation open = conversation;
        return open == null ? Optional.empty() : open.sessionName();
    }

    @Override
    public void reopen(String conversationId, List<AgentRecorder.Turn> turns) {
        // only noted: the process is left alone, since a turn of another conversation on this connection may be running in it (audit: a close
        // here cut a running turn after five seconds); the next prompt closes it and chooses the session kept for this conversation
        reopening = new Reopen(conversationId, List.copyOf(turns));
    }

    /**
     * Chooses, for the conversation the brain comes into, the session its program kept of it, and what the next prompt says (28h-bugfixes 2a_2 P2,
     * his rule): the same program reloads its own session; one that answered before a detour through another reloads it and is given the turns
     * since; a program with none kept is given the most recent turns. Called under {@link #starting}, before the brain is started.
     */
    private void comeInto(Reopen comingIn) {
        Optional<String> program = currentBrain();
        Optional<MainSessions> kept = MainSessions.installed();
        Optional<String> own = program.flatMap(name -> kept.flatMap(sessions -> sessions.sessionOf(comingIn.conversation(), name)));
        resume = own;
        if (own.isEmpty()) {
            owedNote = given(Handover.Case.GIVEN, comingIn.turns(), summaryMadeFor(comingIn));
            noteOnOwnSession = false;
            return;
        }
        List<MainSessions.Answered> answered = kept.get().turns(comingIn.conversation());
        int since = 0;
        for (int i = answered.size() - 1; i >= 0 && !answered.get(i).program().equals(program.get()); i--) {
            since++;
        }
        List<AgentRecorder.Turn> turns = comingIn.turns();
        owedNote = since == 0 ? Handover.note(Handover.Case.RELOADED, Handover.recent(List.of(), Handover.BUDGET), "")
            : given(Handover.Case.RELOADED_AFTER_DETOUR, turns.subList(Math.max(0, turns.size() - since), turns.size()), "");
        noteOnOwnSession = true;
    }

    /**
     * The commands main's current program carries by itself, as the chat lists them (row 28hb-286): what the adapter of that program declares,
     * each in the group {@code utility}; none while main has no program. The adapter's own type lives in the execution package, which does not
     * know this one, so the entry is made here.
     */
    @Override
    public List<AdvertisedCommand> ownCommands() {
        return program.map(known -> known.adapter()
            .ownCommands().stream().map(command -> new AdvertisedCommand(command.name(), command.description(), "utility")).toList())
            .orElse(List.of());
    }

    @Override
    public Optional<String> currentBrain() {
        return program.flatMap(known -> vendorOf(known.command()));
    }

    /**
     * The model the brain's session is on, as the brain reported it when it opened the session and as it was last changed: what is running.
     * Before a session is open there is none to name, because a model the brain has not confirmed is not one a row may claim.
     */
    @Override
    public Optional<String> currentModel() {
        // No lock in the three lookups: the menu build calls them on the connection's one worker thread, and the lock is held for as long as
        // the brain takes to start, so every message behind it waited out the start (28h z48).
        Optional<String> pending = pendingModel;
        if (pending.isPresent()) {
            // the pick the person made during a turn: the row names it, and the brain moves to it before the next prompt
            return liveConversation().flatMap(open -> open.models().stream().filter(model -> model.value().equals(pending.get())).findFirst())
                .map(AcpBrainSession.Model::name);
        }
        // row 28hb-254: between two sessions of one program, the model its last session was on, which that program confirmed
        Optional<AcpBrainSession.Conversation> open = liveConversation();
        return (open.isPresent() ? open.flatMap(AcpBrainSession.Conversation::currentModel) : betweenSessions().flatMap(LastOn::model))
            .map(AcpBrainSession.Model::name);
    }

    @Override
    public Optional<String> currentModelValue() {
        Optional<String> pending = pendingModel;
        if (pending.isPresent()) {
            return pending;
        }
        Optional<AcpBrainSession.Conversation> open = liveConversation();
        return (open.isPresent() ? open.flatMap(AcpBrainSession.Conversation::currentModel) : betweenSessions().flatMap(LastOn::model))
            .map(AcpBrainSession.Model::value);
    }

    @Override
    public List<AcpBrainSession.Model> models() {
        Optional<AcpBrainSession.Conversation> open = liveConversation();
        if (open.isPresent()) {
            return open.get().models();
        }
        // row 28hb-254: between two sessions of one program the menu keeps the models that program offered
        return betweenSessions().flatMap(last -> AcpBrainSession.offeredBy(last.program())).orElse(List.of());
    }

    /**
     * Moves to {@code model} for the rest of the conversation and for the next one this principal opens. A session that is open is moved at once,
     * and keeps what was said; a brain that does not offer the model stays where it was and the answer is false.
     */
    @Override
    public boolean useModel(String model) {
        synchronized (starting) {
            Optional<AcpBrainSession.Conversation> open = liveConversation();
            if (open.isPresent() && turnRunning) {
                // The brain answers a change of its options only when its turn is over, so waiting for it here would wait for the whole turn
                // while holding what Stop needs (28h S19). The pick is kept, the row names it, and the brain moves to it before the next prompt.
                Optional<AcpBrainSession.Model> offered = model == null ? Optional.empty() : open.get().models().stream()
                    .filter(candidate -> candidate.value().equalsIgnoreCase(model.strip()) || candidate.name().equalsIgnoreCase(model.strip())).findFirst();
                if (offered.isEmpty()) {
                    return false;
                }
                pendingModel = Optional.of(offered.get().value());
                preferredModel = pendingModel;
                return true;
            }
            pendingModel = Optional.empty();
            boolean moved = open.isPresent() && open.get().selectModel(model);
            if (moved) {
                noteLastOn(open.get());
            }
            if (moved || open.isEmpty()) {
                modelFailure = "";
                preferredModel = Optional.ofNullable(model).filter(name -> !name.isBlank());
            }
            return moved || open.isEmpty();
        }
    }

    /**
     * The session that answers the next prompt: none while another brain has been picked and has not opened its own, because the session still
     * open then is the previous brain's, and its models and the one it is on are not the picked brain's (2026-11-16: the row read
     * "claude-code · claude-opus-5-5" over Cursor's model list while Claude answered on Fable).
     */
    private Optional<AcpBrainSession.Conversation> liveConversation() {
        AcpBrainSession.Conversation open = conversation; // read once: another thread may replace it
        return open != null && open.alive() && !brainChanged ? Optional.of(open) : Optional.empty();
    }

    @Override
    public boolean useBrain(String registry, String name) {
        Optional<AcpBrainSession.Program> next = AcpBrainSession.programFor(registry, name);
        if (next.isEmpty()) {
            return false;
        }
        synchronized (starting) {
            program = next;
            kind = org.jawata.mcp.execution.SeatHire.Brain.named(name);
            brainChanged = true;
            pendingModel = Optional.empty(); // a pick made during a turn belonged to the brain that is being replaced
            // A model chosen for the brain that was running is not a model of the one that takes over; the registry may name one for it.
            preferredModel = Hirer.brainIn(registry, name).map(Hirer.Brain::model).filter(model -> !model.isBlank());
        }
        return true;
    }

    @Override
    public void attachImages(List<JsonNode> pictures) {
        images = List.copyOf(pictures);
    }

    @Override
    public void cancel() {
        // No lock: Stop is the one request that must always get through, and the lock is held by whatever is slow (28h S19).
        AcpBrainSession.Conversation open = conversation;
        if (open != null) {
            open.cancel();
        }
    }

    /** A new conversation owes nothing to the last one: the brain that answered it goes, and what was said there is not carried over (D53 (g)). */
    private void forgetTheLastConversation() {
        synchronized (starting) {
            reopening = null;
            owedNote = "";
            if (resume.isEmpty()) {
                return;
            }
            if (conversation != null) {
                conversation.close();
                conversation = null;
            }
            resume = Optional.empty();
        }
    }

    @Override
    public void workIn(String folder) {
        if (folder == null || folder.isBlank()) {
            return; // a host that names no folder leaves the one this engine started in
        }
        synchronized (starting) {
            site = HireSite.in(Path.of(folder));
        }
    }

    /** Starts the brain beside the opening of the conversation, so the first message does not wait for it; a failure is reported by that message. */
    @Override
    public void prepare() {
        prepare(() -> { });
    }

    @Override
    public void prepare(Runnable whenReady) {
        if (program.isPresent()) {
            forgetTheLastConversation();
        }
        warm(whenReady);
    }

    /** Starts the conversation beside the caller, the one it already holds included, so a loaded chat is offered the brain's models (28h z82). */
    @Override
    public void warm(Runnable whenReady) {
        if (program.isEmpty()) {
            whenReady.run();
        } else {
            Thread starter = new Thread(() -> {
                try {
                    conversation();
                } catch (IOException | RuntimeException e) {
                    // the first prompt starts it again and tells the person what went wrong
                }
                whenReady.run();
            }, "jawata-principal-warm");
            starter.setDaemon(true);
            starter.start();
        }
    }

    @Override
    public void close() {
        synchronized (starting) {
            if (conversation != null) {
                conversation.close();
                conversation = null;
            }
            if (autonomyFile != null) {
                autonomyFile.close();
                autonomyFile = null;
            }
            if (heldFiles != null) {
                heldFiles.close();
                heldFiles = null;
            }
            org.jawata.mcp.execution.PrincipalGrant.remove(sessionKey);
            org.jawata.mcp.execution.ConsultAccess.unmark(sessionKey);
        }
    }

    /** The chat's mode as last told (28i 1.5 (d) D1a; team is what the autocontinue grant was, D57 (m)); written into {@link #autonomyFile} for the hook inside the brain's process. */
    private volatile org.jawata.mcp.execution.Mode mode = org.jawata.mcp.execution.Mode.SINGLE;

    /** The engine's line as last told (28i 1.5 (e) D2a-1), written under the state in {@link #autonomyFile}; empty until told, and then the file is one line. */
    private volatile String autonomyLine = "";

    /** Whether the switch moved since the conversation opened, so the next turn reopens it with the other tools (28h-bugfixes 1a M2). */
    private volatile boolean toolsChanged;

    /** The chat the open conversation's door was built under, null when the key had no chat tie yet (B1FIX2); read to see that the tie has moved since. */
    private String doorChat;

    /** Marks the open conversation to be closed and started again when the key speaks for another chat than its door was built under (B1FIX2); never from prepare or warm, which could cut a running turn. */
    private void closeWhenTheChatMoved() {
        synchronized (starting) {
            if (conversation != null && doorChat != null && !doorChat.equals(org.jawata.mcp.execution.HireRegistry.shared().rootOf(sessionKey))) {
                toolsChanged = true;
            }
        }
    }

    /** The file the brain's process is named in {@link AutonomyFile#VARIABLE}, made when the process is first started. */
    private AutonomyFile autonomyFile;

    /** The file the brain's process is named in {@link HeldFilesFile#VARIABLE}: what running hires hold, which main leaves alone (28hb-85). */
    private HeldFilesFile heldFiles;

    @Override
    public void autonomyChanged(org.jawata.mcp.execution.Mode mode, String line) {
        synchronized (starting) {
            toolsChanged = toolsChanged || this.mode != mode;
            this.mode = mode;
            this.autonomyLine = line == null ? "" : line;
            org.jawata.mcp.execution.PrincipalGrant.set(sessionKey, mode);
            if (autonomyFile != null) {
                autonomyFile.write(mode, autonomyLine);
            }
        }
    }

    /** The hire site with the autocontinue file named to the brain's process, the file made on first use and holding the state as last told. */
    private HireSite siteWithAutonomyFile() throws IOException {
        if (autonomyFile == null) {
            autonomyFile = AutonomyFile.create();
            autonomyFile.write(mode, autonomyLine);
        }
        if (heldFiles == null) {
            heldFiles = HeldFilesFile.following(org.jawata.mcp.execution.HireRegistry.shared());
        }
        Map<String, String> environment = new java.util.LinkedHashMap<>(site.environment());
        environment.put(AutonomyFile.VARIABLE, autonomyFile.path().toString());
        // 28hb-85: the hook inside the brain refuses its own editor a file a running hire holds, and reads which from this file
        environment.put(HeldFilesFile.VARIABLE, heldFiles.path().toString());
        // 28h-bugfixes D3: where this conversation compacts, set for its own process only, on a program that takes a size
        kind.ifPresent(program -> environment.putAll(program.compactionAt(compactAt)));
        return new HireSite(site.workingDirectory(), environment, site.cleanEnvironment());
    }

    /** The hire records of the prompts answered so far, oldest first. */
    public List<HireRecord> records() {
        synchronized (records) {
            return List.copyOf(records);
        }
    }

    HiredBrain.Ceilings ceilings() {
        return this.ceilings;
    }
}
