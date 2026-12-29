package org.jawata.mcp.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.RunEffects;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.SeatHire;
import org.jawata.mcp.execution.TypedWords;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.tools.ShellJobs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The agent's side of one ACP connection (Sprint 28h, D1; contract Level 0): it answers {@code initialize}, {@code session/new},
 * {@code session/set_config_option} and {@code session/prompt}, streams the answer as {@code session/update} messages and ends the prompt
 * with its stop reason. Messages are the engine's own {@link JsonRpcMessage}: ACP is JSON-RPC, and one codec serves both protocols.
 *
 * <p>The turn boundary (S8): a brain ending its turn is not yet the end of the prompt. {@link TurnBoundary} is asked first, and a step
 * still waiting for its gate either has the brain prompted again (while the person has granted autonomy, as often as the loop may spend)
 * or is named in the answer. The grant of autonomy is the plain select config option {@code autonomy}, set by the person's channel only.</p>
 *
 * <p>What it does not do yet is named by the plan, stage by stage: history and the hire views (S9).</p>
 */
public final class AcpServer {

    static final int PROTOCOL_VERSION = 1;
    static final String AGENT_NAME = "jawata";
    static final String AGENT_VERSION = versionOfThisBundle();
    /** The id of the select config option that carries the chat's mode, team or single (sprint 28i, 1.5 (c), C1a). */
    static final String MODE = "mode";
    /** The id of the select config option that shows the principal's brain and changes it from the next message (D53 (i)). */
    static final String PRINCIPAL_BRAIN = "principal-brain";

    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS = -32602;
    private static final int NOT_PERMITTED = -32003;
    /** How many sessions {@code session/list} returns at a time, the most recently active first, until the setting says another number. */
    private static final int SESSIONS_LISTED = 10;
    static final ObjectMapper JSON = new ObjectMapper();

    private final AgentBrain brain;
    private final Supplier<List<AdvertisedCommand>> commands;
    private final Consumer<JsonRpcMessage> out;
    private final TurnBoundary boundary;
    private final AgentRecorder recorder;
    /** Supplies the brain a side thread is answered by; {@code null} answers it with {@link #brain}. */
    private final Supplier<AgentBrain> sideBrains;
    /** The brain of each side thread, made when its first question arrives and kept so the thread has a conversation of its own. */
    private final Map<String, AgentBrain> sideBrainOf = new ConcurrentHashMap<>();
    /**
     * Gives the completion door that is handed his message, the agent's answer and a resumed conversation's last turn; the shared
     * door, unless a test of this package puts another supplier in (W4b A2: a call to the door that throws must not break a turn).
     */
    Supplier<CompletionDoor> completionDoor = CompletionDoor::shared;
    /** The two switch flags of the chat's completion (the list, the model) as the host last told them; both on until it tells. */
    private record CompletionFlags(boolean useList, boolean useModel) {
    }

    /** The flags this connection holds; replaced by each {@code _jawata/complete/flags} request. */
    private volatile CompletionFlags completionFlags = new CompletionFlags(true, true);
    /** The seat whose agent answers the consult, picked in the consult's own panel (28h-bugfixes H11 (B)). */
    private static final String CONSULTANT_SEAT = "consultant";
    /** The hires the brain has made through this connection, read from its tool calls as they stream. */
    private final HireWatch hires = new HireWatch(System::currentTimeMillis, () -> this.brainRegistry.get());
    private final Map<String, PrincipalSession> sessions = new ConcurrentHashMap<>();
    /** Told the window of each chat session as it opens and that it is gone when the connection ends (28hb-292, step E2); nothing until the engine offers one. */
    private SessionWindows sessionWindows = SessionWindows.NONE;
    /** The thread running each session's prompt, so the person's cancel can interrupt the brain's work. */
    private final Map<String, Thread> running = new ConcurrentHashMap<>();
    /** Sessions whose running prompt the person cancelled; read at each turn end so a cancelled prompt is not resumed. */
    private final java.util.Set<String> cancelled = ConcurrentHashMap.newKeySet();
    /** Sessions already told that a turn of theirs was not saved, so one broken store is said once and not after every message. */
    private final java.util.Set<String> toldNotSaved = ConcurrentHashMap.newKeySet();
    /** Ends this connection's subscription to the registry's hire events, which it holds from its start to its close (Stage 24, M8). */
    private final Runnable endSubscription;
    /** Ends this connection's subscription to the ends of background commands (28h-bugfixes H30). */
    private final Runnable jobSubscription;

    AcpServer(AgentBrain brain, Supplier<List<AdvertisedCommand>> commands, Consumer<JsonRpcMessage> out) {
        this(brain, commands, out, TurnBoundary.open(), AgentRecorder.off(), null);
    }

    AcpServer(AgentBrain brain, Supplier<List<AdvertisedCommand>> commands, Consumer<JsonRpcMessage> out, TurnBoundary boundary, AgentRecorder recorder, Supplier<AgentBrain> sideBrains) {
        this.brain = brain;
        this.commands = commands;
        this.out = out;
        this.boundary = boundary;
        this.recorder = recorder;
        this.sideBrains = sideBrains;
        this.endSubscription = HireRegistry.shared().subscribe(this::registryEvent);
        this.jobSubscription = org.jawata.mcp.tools.ShellJobs.shared().whenAJobEnds(this::jobEnded);
        org.jawata.mcp.execution.SeatBrains.installed().ifPresent(store -> store.listen(this::tellSeatChoice));
        AcpBrainSession.askThePersonWith(toolAsker);
    }

    /** Takes one message from the host, on the person's channel. A request is answered through the sink; a notification needs no answer. */
    public void receive(JsonRpcMessage message) {
        receive(message, Channel.HOST);
    }

    /** Takes one message that arrived on {@code from}. The channel is a fact of how the message arrived, never of what it says. */
    public void receive(JsonRpcMessage message, Channel from) {
        if (!message.isRequest()) {
            if (from == Channel.HOST && "session/cancel".equals(message.getMethod())) {
                cancel(message);
            } else if (from == Channel.HOST && message.isResponse() && String.valueOf(message.getId()).startsWith("jawata-tool-")) {
                answerTool(message);
            } else if (from == Channel.HOST && message.isResponse()) {
                answerProposal(message);
            }
            return;
        }
        JsonRpcMessage response = answer(message, from);
        out.accept(response);
        if ("session/new".equals(message.getMethod()) && response.getError() == null && !isSide(message.getParams())) {
            String opened = ((ObjectNode) response.getResult()).get("sessionId").asText();
            advertiseCommands(opened);
            readModelsInTheBackground(sessions.get(opened));
        }
        // A chat opened again is told what finished while it was closed (Stage 24, M14, ND4), after its load has been answered.
        if ("session/load".equals(message.getMethod()) && response.getError() == null) {
            PrincipalSession loaded = sessions.get(textField(message.getParams(), "sessionId"));
            // 28h D57 (h): a chat opened again after a restart or from History holds the commands of its session like a new one, or its / list is empty.
            if (loaded != null && !loaded.side()) {
                advertiseCommands(loaded.id());
                // 28h z82: the running brain is started ahead, so its models are offered before anything is sent.
                brain.warm(() -> update(loaded.id(), configOptionUpdate(loaded)));
                readModelsInTheBackground(loaded);
            }
            if (loaded != null) {
                HireRegistry.shared().undeliveredFor(loaded.id()).forEach(late -> deliver(loaded, late,
                    "Note: this report arrived while the chat was closed, and is delivered now.\n"));
            }
        }
    }

    /** Set once the host's connection has ended: a turn that autonomy keeps resuming ends there, since no one is left to show it to. */
    private volatile boolean connectionClosed;

    /** The host's connection ended: what the brains hold for it, a running process among them, goes now. */
    public void closed() {
        connectionClosed = true;
        sessions.keySet().forEach(sessionWindows::forget);
        endSubscription.run();
        jobSubscription.run();
        projectNewsEnd.run();
        deliveries.shutdownNow();
        modelReads.shutdownNow();
        brain.close();
        sideBrainOf.values().forEach(AgentBrain::close);
        if (AcpBrainSession.installedAsker() == toolAsker) {
            AcpBrainSession.askThePersonWith(null);
        }
        toolAsks.values().forEach(pending -> pending.complete(null));
    }

    /** What a side thread sends is worked beside the main turn, because a person asks it while that turn is running (D53 (b)). */
    boolean worksBeside(JsonRpcMessage message) {
        if ("session/new".equals(message.getMethod())) {
            return isSide(message.getParams());
        }
        // it waits for main's turn, and Stop must reach that turn meanwhile
        if ("_jawata/consult/brief".equals(message.getMethod())) {
            return true;
        }
        if ("session/prompt".equals(message.getMethod())) {
            PrincipalSession session = sessionOf(message.getParams());
            return session != null && session.side();
        }
        return false;
    }

    private void cancel(JsonRpcMessage message) {
        String target = textField(message.getParams(), "sessionId");
        if (target != null) {
            cancelled.add(target);
            // 28h-bugfixes 1a M3: Stop and Esc end the turn only; the switch stays as the person set it.
            Thread working = running.get(target);
            if (working != null) {
                // The brain's answer is read from its process, which an interrupt cannot end: the brain itself is told, and its turn ends with its reply.
                PrincipalSession session = sessions.get(target);
                AgentBrain answering = session != null && session.side() ? sideBrainOf.get(target) : brain;
                if (answering != null) {
                    answering.cancel();
                }
                working.interrupt();
            }
        }
    }

    private JsonRpcMessage answer(JsonRpcMessage request, Channel from) {
        Object id = request.getId();
        JsonNode params = request.getParams();
        return switch (request.getMethod()) {
            case "initialize" -> JsonRpcMessage.successResponse(id, initializeResult());
            case "session/new" -> JsonRpcMessage.successResponse(id, newSession(params));
            case "session/set_config_option" -> setConfigOption(id, params, from);
            case "session/list" -> listSessions(id, params);
            case "session/load" -> loadSession(id, params);
            case "_jawata/session/older" -> olderPage(id, params);
            case "_jawata/session/runs" -> sessionRuns(id, params);
            case "session/prompt" -> prompt(id, params, from);
            case "_jawata/brains" -> JsonRpcMessage.successResponse(id, brainsResult());
            case "_jawata/hire/transcript" -> hireTranscript(id, params);
            case "_jawata/hire/figures" -> JsonRpcMessage.successResponse(id, figuresResult());
            case "_jawata/hire/team" -> JsonRpcMessage.successResponse(id, teamResult(params));
            case "_jawata/hire/brain" -> hireBrain(id, params);
            case "_jawata/hire/stop" -> hireStop(id, params);
            case "_jawata/hire/stopAll" -> hireStopAll(id, params);
            case "_jawata/consult/brief" -> consultBrief(id, params);
            case "_jawata/project/snapshot" -> projectSnapshot(id);
            case "_jawata/project/command" -> projectCommand(id, params, from);
            case "_jawata/complete" -> CompletionDoor.shared().answer(id, params, from, out);
            case "_jawata/complete/flags" -> setCompletionFlags(id, params, from);
            default ->JsonRpcMessage.errorResponse(id, METHOD_NOT_FOUND, "Method not found: " + request.getMethod(), null);
        };
    }

    /**
     * The per-role figures of the measures (D10), read from the hires this agent has seen, one row per role, so the Agent Control panel can show
     * how each role is doing. What is not measured is said and not counted as zero: a zero would read as good news.
     */
    private ObjectNode figuresResult() {
        ObjectNode result = JSON.createObjectNode();
        ArrayNode roles = result.putArray("roles");
        for (RoleFigures figures : hires.figures()) {
            ObjectNode row = roles.addObject();
            row.put("seat", figures.seat());
            row.put("hires", figures.hires());
            row.put("tokens", figures.tokens());
            row.put("toolSteps", figures.toolSteps());
            row.put("countedAgainst", figures.countedAgainst());
        }
        result.putArray("notMeasured").add("chief-engineer: edit orders given where a tool existed. An instruction names a tool and does not "
            + "label an edit order, so none is counted against the chief engineer and its row reads 0 for want of a reading, not as a good result.");
        return result;
    }

    /**
     * The hires running under this chat session, as the engine's registry holds them (28h-bugfixes 1b H5): the Agent Control panel asks on
     * every refresh and reconnect and while agents work, and draws a card for each, so no running hire is missing from it.
     */
    private ObjectNode teamResult(JsonNode params) {
        ObjectNode result = JSON.createObjectNode();
        result.set("running", JSON.valueToTree(HireRegistry.shared().teamOf(textField(params, "sessionId"))));
        // C1b R4: the hires that ended lately, with how, so a card whose end event the panel missed is ended too
        result.set("ended", JSON.valueToTree(HireRegistry.shared().endedOf(textField(params, "sessionId"))));
        return result;
    }

    /** Where the registry of brains is read from, each time it is asked for; none offered reads as no brains. */
    private volatile Supplier<String> brainRegistry = () -> "";

    /** What lists the models a brain offers, asked for each brain of the brains answer; none offered lists none. */
    private volatile java.util.function.Function<String, List<String>> modelsOf = brain -> List.of();

    /** Installs what lists a brain's models (application wiring), so the Agent Control menu can offer each one. */
    void offerModels(java.util.function.Function<String, List<String>> models) {
        this.modelsOf = models == null ? brain -> List.of() : models;
    }

    /** The most rows of the principal's brain option that stay a flat list; more than this the option carries {@value #GROUP_BY_FIELD}. */
    static final int LONG_MENU_ROWS = 12;

    /** The field of every row of the principal's brain option that holds the registry name of the agent the row belongs to. */
    static final String AGENT_FIELD = "agent";

    /** The field of the principal's brain option, present only on a long list, that names the row field the chat groups by. */
    static final String GROUP_BY_FIELD = "groupBy";

    /**
     * What lists the models of an agent that is not running; none offered lists none. It may open that agent's session and wait for it, so it is
     * asked only by the background read of {@link #readModelsInTheBackground}, never while the menu is built.
     */
    private volatile java.util.function.Function<String, List<AcpBrainSession.Model>> modelChoicesOf = brain -> List.of();

    /** The last answer the background read held for each agent that is not running: what the next menu build shows for it. */
    private final Map<String, List<AcpBrainSession.Model>> modelsHeld = new ConcurrentHashMap<>();

    /** The threads that read the models of the agents that are not running, one task per agent for each time the menu is opened; they end with the connection. */
    private final java.util.concurrent.ExecutorService modelReads = java.util.concurrent.Executors.newCachedThreadPool(job -> {
        Thread thread = new Thread(job, "jawata-models");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * Installs what lists the models an agent that is not running offers, read from that agent's own session (application wiring). It is asked
     * in the background, on a thread of its own, once per agent each time a chat opens its menu; the menu build never asks it and never waits for it.
     */
    void offerModelChoices(java.util.function.Function<String, List<AcpBrainSession.Model>> models) {
        this.modelChoicesOf = models == null ? brain -> List.of() : models;
    }

    /** Installs the source of the seat brains the Seats page stores, which a running hire's card shows above its seat file's own (application wiring). */
    void offerSeatBrains(Supplier<String> stored) {
        hires.useSeatBrains(stored);
    }

    /** What keeps each seat of the working chain from being hired, by seat; empty text when nothing does (28hb-135). */
    private volatile Supplier<java.util.Map<String, String>> chainReadiness = java.util.Map::of;

    /** Installs what says which seats of the working chain cannot be hired and why, asked when autocontinue goes on or main hires a pm (application wiring). */
    void offerChainReadiness(Supplier<java.util.Map<String, String>> readiness) {
        this.chainReadiness = readiness == null ? java.util.Map::of : readiness;
    }

    /**
     * Tells the chat of the session, seat by seat, which seats of the working chain cannot be hired and why (28hb-135): the notice its status line
     * and Agent Control show, and an empty one for a seat that can be hired again. It warns and stops nothing. Asked on a thread of its own, since
     * reading whether each program is installed and logged in starts a short program per brain.
     */
    private void tellTheChainsReadiness(PrincipalSession session) {
        Thread asking = new Thread(() -> {
            java.util.Map<String, String> readiness;
            try {
                readiness = chainReadiness.get();
            } catch (RuntimeException unread) {
                java.util.logging.Logger.getLogger(AcpServer.class.getName()).log(java.util.logging.Level.WARNING,
                    "the seats of the working chain could not be read", unread);
                return;
            }
            readiness.forEach((seat, gap) -> tellLoadFailure(session.id(), seat, gap.isBlank() ? ""
                : seat + ": " + gap + ". A hire of it will be refused. " + org.jawata.mcp.execution.SeatBrains.WHERE));
        }, "jawata-chain-readiness");
        asking.setDaemon(true);
        asking.start();
    }

    /** Installs the source of the model registry that {@code _jawata/brains} serves (application wiring). */
    void offerBrains(Supplier<String> registry) {
        this.brainRegistry = registry == null ? () -> "" : registry;
    }

    /**
     * The brains the studio offers with their models, for the Agent Control panel's brain control (S9; his ruling 2026-10-31). The method name is
     * provisional until the chat's recording R12 carries it. A registry that is not readable offers none, which is an empty list and not an error.
     */
    private ObjectNode brainsResult() {
        ObjectNode result = JSON.createObjectNode();
        ArrayNode brains = result.putArray("brains");
        Hirer.brainsIn(brainRegistry.get()).forEach((name, brain) -> {
            // 28h Stage 27 (z14) rule 3: each model the brain offers is its own row, so the menu offers them; a brain whose models cannot be
            // listed keeps the registry's one row
            List<String> offered;
            try {
                offered = modelsOf.apply(name);
            } catch (RuntimeException cannotList) {
                offered = List.of();
            }
            if (offered.isEmpty()) {
                brains.addObject().put("brain", name).put("vendor", brain.vendor()).put("model", brain.model());
            }
            offered.forEach(model -> brains.addObject().put("brain", name).put("vendor", brain.vendor()).put("model", model));
        });
        return result;
    }

    /**
     * What was said in one hire, for unfolding an agent in the Agent Control panel (S9): the brief its issuer gave and, once it has finished, the
     * answer it gave. The method name is provisional until the chat's recording R12 carries it. A hire the agent never saw, or a request with no
     * plan id, is a bad request and not an empty transcript.
     */
    private JsonRpcMessage hireTranscript(Object id, JsonNode params) {
        String planId = textField(params, "planId");
        java.util.Optional<List<HireWatch.Said>> said = planId == null ? java.util.Optional.empty() : hires.transcript(planId);
        if (said.isEmpty()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "no hire " + planId + " was seen by this agent", null);
        }
        ObjectNode result = JSON.createObjectNode();
        result.put("planId", planId);
        ArrayNode turns = result.putArray("turns");
        said.get().forEach(turn -> {
            ObjectNode written = turns.addObject().put("role", turn.role()).put("from", turn.from()).put("text", turn.text());
            // 28h-C26-25: a call's status, diff and output, each only when its updates carried it.
            turn.detail().ifPresent(detail -> {
                detail.status().ifPresent(status -> written.put("status", status));
                detail.diff().ifPresent(diff -> {
                    ObjectNode change = written.putObject("diff").put("path", diff.path());
                    if (diff.oldText() == null) {
                        change.putNull("oldText");
                    } else {
                        change.put("oldText", diff.oldText());
                    }
                    change.put("newText", diff.newText());
                });
                detail.output().ifPresent(output -> written.put("output", output));
            });
        });
        return JsonRpcMessage.successResponse(id, result);
    }

    /**
     * The Agent Control panel's brain control: stores the brain and model for the next hire of this seat. The hire on the card is not stopped
     * and its card keeps the brain it was started with. The answer is the choice that was stored, and it says that it applies from the next hire.
     * A hire the agent never saw, a brain this product has no dialect for, and the script brain are bad requests. A brain or model the registry
     * does not offer is refused and not stored.
     */
    private JsonRpcMessage hireBrain(Object id, JsonNode params) {
        String planId = textField(params, "planId");
        // 28h-bugfixes H11 (B): the consult's panel names its seat, since its agent is no hire on a card
        String named = textField(params, "seat");
        java.util.Optional<HireEntry> entry = planId == null ? java.util.Optional.empty() : hires.entry(planId);
        if (entry.isEmpty() && !(planId == null && CONSULTANT_SEAT.equals(named))) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "no hire " + planId + " was seen by this agent", null);
        }
        String seat = entry.isPresent() ? entry.get().seat() : CONSULTANT_SEAT;
        java.util.Optional<SeatHire.Brain> brain = SeatHire.Brain.named(textField(params, "brain"));
        if (brain.isEmpty() || brain.get() == SeatHire.Brain.SCRIPT) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS,
                "brain must be one of " + SeatHire.Brain.programs().stream().map(SeatHire.Brain::label).collect(java.util.stream.Collectors.joining(", "))
                    + "; the script brain needs a program of its own and cannot be picked", null);
        }
        String model = textField(params, "model");
        // C1b-2 audit: the consultant is held to the consult's rule here too, so an open consult is never moved onto a brain a new one refuses
        java.util.Optional<String> broken = CONSULTANT_SEAT.equals(seat) ? consultRule.apply(brain.get().label()) : java.util.Optional.empty();
        if (broken.isPresent()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "The consultant does not run on " + brain.get().label() + ": " + broken.get(), null);
        }
        org.jawata.mcp.execution.SeatBrains.Store store = org.jawata.mcp.execution.SeatBrains.installed().orElse(null);
        if (store == null) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "no seat-choice store is open. " + org.jawata.mcp.execution.SeatBrains.WHERE, null);
        }
        org.jawata.mcp.execution.SeatBrains.Notice notice;
        try {
            notice = store.save(seat, brain.get().label(), model == null ? "" : model.strip(), brainRegistry.get());
        } catch (IllegalArgumentException refused) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, refused.getMessage(), null);
        }
        tellSeatChoice(notice);
        boolean consultant = CONSULTANT_SEAT.equals(notice.seat());
        if (consultant) {
            // an open consult goes on with the picked agent and model from its next question, the discussion kept (D53 (i))
            for (PrincipalSession open : sessions.values()) {
                AgentBrain answering = open.consult() ? sideBrainOf.get(open.id()) : null;
                if (answering != null && answering.useBrain(brainRegistry.get(), notice.brain()) && !notice.model().isEmpty()) {
                    answering.useModel(notice.model());
                }
            }
        }
        ObjectNode result = JSON.createObjectNode();
        result.put("seat", notice.seat());
        result.put("brain", notice.brain());
        result.put("model", notice.model());
        if (planId != null) {
            result.put("planId", planId);
        }
        result.put("applies", consultant && planId == null ? "applies from the consult's next question" : "applies from the next hire of this seat");
        return JsonRpcMessage.successResponse(id, result);
    }

    /**
     * The Agent Control panel's stop for one agent (S9; his ruling 2026-10-31): ends that one hire while the principal's turn goes on and
     * receives a failed-hire answer. The method name is provisional until the chat's recording R12 carries it. A hire the agent never saw, one
     * that has already finished, and one this engine is not running are bad requests, each said in its own words, and nothing is stopped.
     */
    private JsonRpcMessage hireStop(Object id, JsonNode params) {
        String planId = textField(params, "planId");
        java.util.Optional<HireEntry> entry = planId == null ? java.util.Optional.empty() : hires.entry(planId);
        if (entry.isEmpty()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "no hire " + planId + " was seen by this agent", null);
        }
        // 28h-bugfixes H9 (F21, his words: "The single stop button doesn't work either"): a stalled or a compacting hire is still running, and
        // its card's Stop must end it; only a hire that has ended has nothing to stop
        if (!List.of(HireEntry.RUNNING, HireEntry.STALLED, HireEntry.COMPACTING).contains(entry.get().state())) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "hire " + planId + " has already ended (" + entry.get().state()
                + "); there is nothing to stop", null);
        }
        // A hire the engine knows by plan id is stopped with every hire below it, and the answer names them (Stage 24, M14, ND3); one it does not
        // know by plan id is found by its seat and brief as before.
        List<String> byPlan = entry.get().enginePlan().map(plan -> HireRegistry.shared().stopTree(plan, null)).orElse(List.of());
        List<String> names = byPlan.isEmpty() ? HireRegistry.shared().stopNaming(entry.get().seat(), entry.get().task()) : byPlan;
        int stopped = names.size();
        if (stopped == 0) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS,
                "this engine is not running a hire of " + entry.get().seat() + " for that brief, so there is nothing here to stop", null);
        }
        ObjectNode result = JSON.createObjectNode();
        result.put("ok", true);
        result.put("planId", planId);
        result.put("stopped", stopped);
        ArrayNode who = result.putArray("stoppedNames");
        names.forEach(who::add);
        return JsonRpcMessage.successResponse(id, result);
    }

    /**
     * Stop all (28h-bugfixes 1a, M4): every hire under this chat, their hires included, and every process they started, detached ones too,
     * and since 28hb-139 the principal's own running turn. The answer names who was stopped and says whether a turn of the principal was.
     */
    private JsonRpcMessage hireStopAll(Object id, JsonNode params) {
        PrincipalSession session = sessionOf(params);
        if (session == null) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "no such session, so there is nothing to stop", null);
        }
        HireRegistry.StoppedAll stopped = HireRegistry.shared().stopAll(session.id());
        int processes = stopped.processes();
        // 28hb-139, his words 2026-12-08: "If you are working I could stop you there as well". The principal's running turn ends too, the
        // way the chat's Stop ends it; the switch of autocontinue stays as the person set it.
        boolean principal = running.get(session.id()) != null;
        if (principal) {
            cancel(JsonRpcMessage.notification("session/cancel", JSON.createObjectNode().put("sessionId", session.id())));
        }
        ObjectNode result = JSON.createObjectNode();
        result.put("ok", true);
        result.put("principal", principal);
        result.put("stopped", stopped.names().size());
        result.put("processes", processes);
        ArrayNode who = result.putArray("stoppedNames");
        stopped.names().forEach(who::add);
        return JsonRpcMessage.successResponse(id, result);
    }

    /** This bundle's own version, so the agent reports what is really running (D53 (s)); "dev" outside the framework. */
    private static String versionOfThisBundle() {
        org.osgi.framework.Bundle bundle = org.osgi.framework.FrameworkUtil.getBundle(AcpServer.class);
        if (bundle == null) {
            return "dev";
        }
        org.osgi.framework.Version version = bundle.getVersion();
        return version.getMajor() + "." + version.getMinor() + "." + version.getMicro();
    }

    private ObjectNode initializeResult() {
        ObjectNode result = JSON.createObjectNode();
        result.put("protocolVersion", PROTOCOL_VERSION);
        ObjectNode capabilities = result.putObject("agentCapabilities");
        capabilities.put("loadSession", true);
        capabilities.putObject("sessionCapabilities").putObject("list");
        ObjectNode prompt = capabilities.putObject("promptCapabilities");
        prompt.put("image", true); // whether the brain takes the picture is said at the moment of sending, because a brain can be changed live
        prompt.put("audio", false);
        prompt.put("embeddedContext", false);
        ObjectNode mcp = capabilities.putObject("mcpCapabilities");
        mcp.put("http", false);
        mcp.put("sse", false);
        ObjectNode info = result.putObject("agentInfo");
        info.put("name", AGENT_NAME);
        info.put("title", AGENT_NAME);
        info.put("version", AGENT_VERSION);
        result.putArray("authMethods");
        return result;
    }

    private ObjectNode newSession(JsonNode params) {
        String cwd = params != null && params.hasNonNull("cwd") ? params.get("cwd").asText() : "";
        PrincipalSession session = new PrincipalSession(UUID.randomUUID().toString(), cwd, isSide(params),
            isSide(params) && params.path("_meta").path("jawata/consult").asBoolean(false));
        sessions.put(session.id(), session);
        ObjectNode result = JSON.createObjectNode();
        result.put("sessionId", session.id());
        if (!session.side()) {
            sessionWindows.declare(session.id(), cwd, params);
            // B1FIX: the main brain's door is built when the brain is prepared, and reads its chat through this tie, so the tie is made first.
            brain.toolSessionKey().ifPresent(key -> HireRegistry.shared().speaksFor(key, session.id()));
            result.set("configOptions", configOptions(session));
            brain.workIn(cwd);
            // 28h-bugfixes H14: opening a conversation no longer tells the shared brain its grant; its first turn does (conductTurn), so a
            // conversation opened beside another does not switch the other's hook off.
            // The brain's own models and the one it is on are known only once its session is open: the host is told then (D54 (a)).
            brain.prepare(() -> update(session.id(), configOptionUpdate(session)));
        }
        return result;
    }

    /** Whether the host opened this session as a side thread ({@code _meta["jawata/side"]}): a question beside the main conversation. */
    private static boolean isSide(JsonNode params) {
        return params != null && params.path("_meta").path("jawata/side").asBoolean(false);
    }

    /**
     * A side thread's prompt (S9, contract R13): answered by the thread's own brain and by nothing else of the main conversation. The
     * step ledger is not asked, no try is spent, the grant of autonomy is neither read nor ended, and nothing is recorded or listed.
     */
    private JsonRpcMessage sidePrompt(Object id, JsonNode params, PrincipalSession session) {
        AgentBrain own = sideBrainOf.computeIfAbsent(session.id(), key -> {
            AgentBrain made = session.consult() ? consultBrains.get() : sideBrains == null ? brain : sideBrains.get();
            made.workIn(session.cwd());
            return made;
        });
        String messageId = "msg_" + UUID.randomUUID();
        cancelled.remove(session.id());
        running.put(session.id(), Thread.currentThread());
        String stopReason = "end_turn";
        try {
            own.answer(textOf(params.get("prompt")), chunk -> update(session.id(), ReplayPages.messageChunk("agent_message_chunk", chunk, messageId)));
            if (cancelled.contains(session.id())) {
                stopReason = "cancelled";
            }
            if (session.consult()) {
                // the panel shows the agent that answers (his words: "It should show the agent as well")
                update(session.id(), ownNews("jawata/consultAgent", JSON.createObjectNode()
                    .put("brain", own.currentBrain().map(org.jawata.mcp.execution.BrainRoster::labelOf).orElse(""))
                    .put("model", own.currentModel().orElse(""))));
            }
        } finally {
            running.remove(session.id());
            Thread.interrupted();
        }
        if (!session.side()) {
            // The brain may have opened its session during this turn, which is when its model becomes known (D54 (a)).
            update(session.id(), configOptionUpdate(session));
        }
        ObjectNode result = JSON.createObjectNode();
        result.put("stopReason", stopReason);
        return JsonRpcMessage.successResponse(id, result);
    }

    /**
     * The session's config options as ACP shows them: the select {@value #MODE} with the session's mode as its current value and, when the
     * principal runs in a brain the engine knows the name of, the select {@value #PRINCIPAL_BRAIN} (D53 (c), (i)).
     */
    private ArrayNode configOptions(PrincipalSession session) {
        ArrayNode options = JSON.createArrayNode();
        addMode(options, session);
        brain.currentBrain().ifPresent(current -> addPrincipalBrain(options, current));
        return options;
    }

    private void addPrincipalBrain(ArrayNode options, String current) {
        ObjectNode option = options.addObject();
        option.put("id", PRINCIPAL_BRAIN);
        option.put("name", "Brain of the principal");
        option.put("category", "model");
        option.put("description", "The brain the principal runs on, and the model. A change holds from the next message.");
        option.put("type", "select");
        // The brain that is running is named with the model it is on, which is what answers (D54 (a)); when it offers models each is a choice, so
        // the row shows them and a pick moves the session to one. The other brains are named with the model the registry says they would start with.
        java.util.Optional<String> running = brain.currentModel();
        java.util.List<AcpBrainSession.Model> models = brain.models();
        boolean choosable = !models.isEmpty() && brain.currentModelValue().isPresent();
        option.put("currentValue", choosable ? current + MODEL_SEPARATOR + brain.currentModelValue().get() : current);
        ArrayNode values = option.putArray("options");
        Map<String, Hirer.Brain> offered = Hirer.brainsIn(brainRegistry.get());
        if (!offered.containsKey(current)) {
            addChoices(values, current, running, models);
        }
        offered.forEach((name, offeredBrain) -> {
            if (name.equals(current)) {
                addChoices(values, name, running, models);
                return;
            }
            // 28h Stage 27 (z49): the agent that is not running shows what the background read last held for it and is never asked here, because
            // asking opens its session and waits; with nothing held it has its one row
            List<AcpBrainSession.Model> choices = modelsHeld.get(name);
            if (choices == null || choices.isEmpty()) {
                values.addObject().put("value", name).put("name", offeredBrain.model().isBlank() ? name : name + " · " + offeredBrain.model())
                    .put(AGENT_FIELD, name);
                return;
            }
            choices.forEach(choice -> addOfferedModel(values, name, choice));
        });
        if (values.size() > LONG_MENU_ROWS) {
            option.put(GROUP_BY_FIELD, AGENT_FIELD);
        }
    }

    /**
     * One row of an agent that is not running for a model it offers: {@code claude-code|sonnet[effort=high,fast=true]} named
     * {@code claude-code · Sonnet (effort=high, fast=true)}, so what the model's value says about fast, effort and context shows on the row.
     */
    private static void addOfferedModel(ArrayNode values, String agent, AcpBrainSession.Model model) {
        String value = model.value();
        int open = value.lastIndexOf('[');
        String name = agent + " · " + model.name();
        if (open >= 0 && value.endsWith("]") && open < value.length() - 2) {
            name += " (" + value.substring(open + 1, value.length() - 1).replace(",", ", ") + ")";
        }
        values.addObject().put("value", agent + MODEL_SEPARATOR + value).put("name", name).put(AGENT_FIELD, agent);
    }

    /** What separates a brain from a model in a choice of the principal's brain option: {@code cursor|grok-4.5[effort=high]}. */
    static final String MODEL_SEPARATOR = "|";

    /** The choices for the brain that is running: one per model it offers, or the brain alone, named with the model it is on when it has said. */
    private static void addChoices(ArrayNode values, String name, java.util.Optional<String> running, java.util.List<AcpBrainSession.Model> models) {
        if (models.isEmpty()) {
            values.addObject().put("value", name).put("name", running.map(model -> name + " · " + model).orElse(name)).put(AGENT_FIELD, name);
            return;
        }
        for (AcpBrainSession.Model model : models) {
            values.addObject().put("value", name + MODEL_SEPARATOR + model.value()).put("name", name + " · " + model.name()).put(AGENT_FIELD, name);
        }
    }

    /** The select {@code mode} as the host shows it: the session's mode is its current value. */
    private static void addMode(ArrayNode options, PrincipalSession session) {
        ObjectNode mode = options.addObject();
        mode.put("id", MODE);
        mode.put("name", "Mode");
        mode.put("description", "team: main leads and hires; single: main works with its own shell and editors. Only you change it, and it "
            + "holds until you do. Messages you type do not change it.");
        mode.put("type", "select");
        mode.put("currentValue", session.mode() == org.jawata.mcp.execution.Mode.TEAM ? "team" : "single");
        ArrayNode values = mode.putArray("options");
        values.addObject().put("value", "team").put("name", "Team");
        values.addObject().put("value", "single").put("name", "Single");
    }

    /**
     * Sets the session's mode from the option {@code mode} (sprint 28i, 1.5 (c), C1a). Only the person's channel may; the brain is told the mode
     * through {@link #grant}. It starts no turn and checks no plan: that is the run's job.
     */
    private JsonRpcMessage switchMode(Object id, PrincipalSession session, String value, Channel from) {
        if (!"team".equals(value) && !"single".equals(value)) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "Mode is team or single, not: " + value, null);
        }
        if (!applyMode(session, "team".equals(value), from)) {
            return JsonRpcMessage.errorResponse(id, NOT_PERMITTED,
                "Only the person sets the mode; a message from a hired agent does not change it.", null);
        }
        ObjectNode result = JSON.createObjectNode();
        result.set("configOptions", configOptions(session));
        return JsonRpcMessage.successResponse(id, result);
    }

    /**
     * Sets the session's mode, tells the brain through {@link #grant} and tells the project's watchers; the one place the mode option and the
     * typed autocontinue words both set it through. Only the person's channel may.
     *
     * @return whether the mode was set; false when the channel is not the person's
     */
    private boolean applyMode(PrincipalSession session, boolean team, Channel from) {
        if (!session.setMode(from, team ? org.jawata.mcp.execution.Mode.TEAM : org.jawata.mcp.execution.Mode.SINGLE)) {
            return false;
        }
        grant(session, team);
        tellProjectChanged();
        return true;
    }

    private JsonRpcMessage setConfigOption(Object id, JsonNode params, Channel from) {
        PrincipalSession session = sessionOf(params);
        if (session == null) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "Unknown session: " + textField(params, "sessionId"), null);
        }
        String configId = textField(params, "configId");
        if (PRINCIPAL_BRAIN.equals(configId)) {
            return setPrincipalBrain(id, session, textField(params, "value"), from, params.path("_meta").path("jawata/restore").asBoolean(false));
        }
        if (MODE.equals(configId)) {
            return switchMode(id, session, textField(params, "value"), from);
        }
        return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "Unknown config option: " + configId, null);
    }

    /**
     * The person's choice of the principal's brain (D53 (i)): a brain the registry offers, from the next message. The answer carries the options
     * as they now stand, because a host that sets an option is answered in its own response.
     * @param restoring set when a window reopens its last conversation (28h z79): the session goes onto that conversation's agent, and the
     *                  person's stored default, which they did not change, is left alone
     */
    private JsonRpcMessage setPrincipalBrain(Object id, PrincipalSession session, String value, Channel from, boolean restoring) {
        if (from != Channel.HOST) {
            return JsonRpcMessage.errorResponse(id, NOT_PERMITTED,
                "Only the person chooses the principal's brain; a message from a hired agent does not change it.", null);
        }
        Map<String, Hirer.Brain> offered = Hirer.brainsIn(brainRegistry.get());
        // A pick is a brain, or a brain and one of the models it offers: `cursor|<model value>` (D54 (a)).
        int separator = value == null ? -1 : value.indexOf(MODEL_SEPARATOR);
        String picked = separator < 0 ? value : value.substring(0, separator);
        String model = separator < 0 ? "" : value.substring(separator + MODEL_SEPARATOR.length());
        boolean running = picked != null && brain.currentBrain().filter(picked::equals).isPresent();
        if (picked == null || !offered.containsKey(picked) || (!(running && !model.isEmpty()) && !brain.useBrain(brainRegistry.get(), picked))) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS,
                "A brain the registry offers, not: " + value + " (offered: " + String.join(", ", offered.keySet()) + ")", null);
        }
        if (!model.isEmpty() && !brain.useModel(model)) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, picked + " does not offer the model " + model, null);
        }
        if (!running) {
            // 28h-bugfixes 2a_2 P2: another program takes the conversation over the same way as a reopen: its own kept session of it, or its most
            // recent turns; the turns are the lane's when it holds any, else the finished turns this server holds of the conversation whatever
            // the recording setting (28hb-74 (a)); a conversation with neither hands nothing over, because the brain keeps no copy of its own
            List<AgentRecorder.Turn> said = recorder.turns(session.id());
            if (!said.isEmpty()) {
                brain.reopen(session.id(), said);
                brainsConversation = session.id();
            }
        }
        org.jawata.mcp.execution.SeatBrains.installed().filter(store -> !restoring).ifPresent(store -> {
            try {
                // 28h z78: a pick that names no model is kept too, or the next conversation starts the agent chosen before it.
                tellSeatChoice(model.isEmpty() ? store.keepPick("main", picked, brainRegistry.get()) : store.save("main", picked, model, brainRegistry.get()));
            } catch (RuntimeException failed) {
                java.util.logging.Logger.getLogger(AcpServer.class.getName()).log(java.util.logging.Level.WARNING,
                    "the principal's pick was not stored for the next hire of main", failed);
            }
        });
        advertiseCommands(session.id());
        ObjectNode result = JSON.createObjectNode();
        result.set("configOptions", configOptions(session));
        return JsonRpcMessage.successResponse(id, result);
    }

    /** A proposal put to the person and not yet answered: the session it was put in, and the hire it is about. */
    private record Asked(PrincipalSession session, String planId, String seat, HireWatch.Proposal proposal) {
    }

    /** The proposals put to the person and waiting for the answer, by the id of the request that carries each. */
    private final Map<String, Asked> proposals = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger proposalRequests = new java.util.concurrent.atomic.AtomicInteger();

    /** The tool calls put to the person and waiting for the answer, by the id of the request that carries each (FX-E4); the test reads it. */
    final ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<Boolean>> toolAsks = new ConcurrentHashMap<>();
    /** Numbers the requests that put a tool call to the person, so each id is {@code jawata-tool-N}. */
    private final java.util.concurrent.atomic.AtomicInteger toolRequests = new java.util.concurrent.atomic.AtomicInteger();
    /** How long a tool call waits for the person's answer, in {@link #toolAnswerUnit}; a test shortens it and puts it back, and it is never zero. */
    static long TOOL_ANSWER_MINUTES = 10;
    /** The unit of {@link #TOOL_ANSWER_MINUTES}: minutes, until a test shortens the wait to milliseconds and puts it back. */
    static java.util.concurrent.TimeUnit toolAnswerUnit = java.util.concurrent.TimeUnit.MINUTES;
    /** The asker this connection installs in the brain sessions; kept so {@link #closed()} removes it only while it is still this connection's. */
    private final AcpBrainSession.ToolAsker toolAsker = this::askAboutTool;

    /**
     * Puts a call of the resident's shell to the person, as {@code session/request_permission} on this connection's chat, and waits for the answer
     * (FX-E4). The thread that waits is the brain's wire thread, inside the turn or the hire that is running; the person's response is read by the
     * connection's own thread, because {@code AgentFace.runsAtOnce} lets a response (it has no method) act at once beside a running prompt, so the
     * waiting thread is never the one that completes the wait. The wait ends at {@link #TOOL_ANSWER_MINUTES}, and a connection that closes ends it too.
     *
     * @param toolCall the {@code toolCall} object of the brain's permission request
     * @return yes for the accept option, no for the reject option; empty when the connection has no chat, the wait ran out, the person's outcome
     *         was cancelled, the response was an error or the thread was interrupted
     */
    private Optional<Boolean> askAboutTool(JsonNode toolCall) {
        PrincipalSession chat = chatOfTheConnection();
        if (chat == null) {
            return Optional.empty();
        }
        String requestId = "jawata-tool-" + toolRequests.incrementAndGet();
        String command = toolCall.path("rawInput").path("command").asText("");
        boolean noCommand = command.isBlank();
        String tool = noCommand ? toolNameOfCall(toolCall) : "shell";
        String target = noCommand ? targetOfCall(toolCall.path("rawInput")) : "";
        String cardTitle = noCommand ? (target.isEmpty() ? tool : tool + " " + target) : "Run the command: " + command;
        ObjectNode params = JSON.createObjectNode();
        params.put("sessionId", chat.id());
        ObjectNode call = params.putObject("toolCall");
        call.put("toolCallId", toolCall.path("toolCallId").asText(requestId));
        call.put("title", cardTitle);
        if (toolCall.path("rawInput").isObject()) {
            call.set("rawInput", toolCall.path("rawInput").deepCopy());
        }
        call.put("status", "pending");
        call.put("kind", "execute");
        call.putArray("content").addObject().put("type", "content").putObject("content").put("type", "text").put("text", noCommand ? cardTitle : command);
        ArrayNode options = params.putArray("options");
        options.addObject().put("optionId", "accept").put("name", "Run the command").put("kind", "allow_once");
        options.addObject().put("optionId", "reject").put("name", "Do not run it").put("kind", "reject_once");
        ObjectNode marker = params.putObject("_meta").putObject("jawata/toolRequest").put("tool", tool).put("command", noCommand ? "" : command);
        if (noCommand) {
            marker.put("target", target);
        }
        java.util.concurrent.CompletableFuture<Boolean> answer = new java.util.concurrent.CompletableFuture<>();
        toolAsks.put(requestId, answer);
        try {
            out.accept(JsonRpcMessage.request(requestId, "session/request_permission", params));
            return Optional.ofNullable(answer.get(TOOL_ANSWER_MINUTES, toolAnswerUnit));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | java.util.concurrent.CancellationException e) {
            return Optional.empty();
        } finally {
            toolAsks.remove(requestId);
        }
    }

    /** The tool a call of the brain names, for the card of a call without a command: the resident's name in its title or its raw input, else the title's bare name. */
    private static String toolNameOfCall(JsonNode toolCall) {
        String title = toolCall.path("title").asText("");
        if (title.isBlank()) {
            return "shell";
        }
        String name = AcpBrainSession.residentToolIn(title);
        if (name == null) {
            name = AcpBrainSession.residentToolOf(toolCall.path("rawInput"));
        }
        return name != null ? name : RunEffects.bareName(title);
    }

    /** The first non-blank of the raw input's path, file_path, folder and pattern, or empty: the target the card and the marker name. */
    private static String targetOfCall(JsonNode rawInput) {
        for (String key : new String[] {"path", "file_path", "folder", "pattern"}) {
            String text = rawInput.path(key).asText("");
            if (!text.isBlank()) {
                return text;
            }
        }
        return "";
    }

    /**
     * The person's response to a tool question: the accept option answers yes and the reject option no; a cancelled outcome, another option and an
     * error response answer nothing. A response to a request that is no longer pending (it timed out, or the connection closed) is ignored.
     */
    private void answerTool(JsonRpcMessage response) {
        java.util.concurrent.CompletableFuture<Boolean> pending = toolAsks.get(String.valueOf(response.getId()));
        if (pending == null) {
            return;
        }
        if (response.getError() != null || response.getResult() == null) {
            pending.complete(null);
            return;
        }
        JsonNode outcome = JSON.valueToTree(response.getResult()).path("outcome");
        String chosen = "selected".equals(outcome.path("outcome").asText()) ? outcome.path("optionId").asText("") : "";
        pending.complete("accept".equals(chosen) ? Boolean.TRUE : "reject".equals(chosen) ? Boolean.FALSE : null);
    }

    /**
     * A seat's proposal, put to the person as {@code session/request_permission} (R7): when a hire has ended well and changed files, the host is
     * asked once whether to accept it, with the files in the request. The turn is not held for the answer; the answer is recorded when it comes
     * and shown on the hire's entry. The request lists the files and, when the hire's answer carried it, the change as text after them.
     */
    private void askAboutProposal(PrincipalSession session, HireEntry entry) {
        hires.proposalToAsk(entry.planId()).ifPresent(proposal -> {
            List<String> files = proposal.files();
            String requestId = "jawata-proposal-" + proposalRequests.incrementAndGet();
            proposals.put(requestId, new Asked(session, entry.planId(), entry.seat(), proposal));
            ObjectNode params = JSON.createObjectNode();
            params.put("sessionId", session.id());
            ObjectNode call = params.putObject("toolCall");
            call.put("toolCallId", entry.planId());
            call.put("title", "Proposal of " + entry.seat() + ": " + files.size() + (files.size() == 1 ? " file" : " files") + " changed");
            call.put("status", "completed");
            ArrayNode content = call.putArray("content");
            // A chat shows a permission request to the person only when it carries diff blocks (a request without any is answered "allow once"
            // at once), so each file the hire's answer could show is a diff block: its path, its old text (null for a new file), its new text
            // (empty for a file that is gone). Every other changed file, whether too large to carry or not shown for another reason, is named
            // as text, so no changed file goes unnamed.
            java.util.Set<String> drawn = new java.util.LinkedHashSet<>();
            proposal.changes().forEach(change -> {
                ObjectNode block = content.addObject();
                block.put("type", "diff");
                block.put("path", change.path());
                if (change.oldText() == null) {
                    block.putNull("oldText");
                } else {
                    block.put("oldText", change.oldText());
                }
                block.put("newText", change.newText() == null ? "" : change.newText());
                drawn.add(change.path());
            });
            files.stream().filter(file -> !drawn.contains(file))
                .forEach(file -> content.addObject().put("type", "content").putObject("content").put("type", "text").put("text", file));
            ArrayNode options = params.putArray("options");
            options.addObject().put("optionId", "accept").put("name", "Accept the proposal").put("kind", "allow_once");
            options.addObject().put("optionId", "reject").put("name", "Reject the proposal").put("kind", "reject_once");
            ObjectNode meta = params.putObject("_meta");
            meta.set("jawata/hire", entry.toMeta());
            // 28i C14-3: the marker that tells the chat this request is a hire's proposal, and which seat asks
            meta.putObject("jawata/proposal").put("planId", entry.planId()).put("seat", entry.seat());
            out.accept(JsonRpcMessage.request(requestId, "session/request_permission", params));
        });
    }

    /**
     * The person's answer to a proposal put to them: it is kept on the hire's entry, shown to the host as an update of the hire's tool call,
     * and recorded in the transcript lane as the person's verdict. A response to anything else is ignored, and so is an answer that chose
     * nothing (the host cancelled the question): no choice is no verdict, and none is invented. Neither answer changes a file (28h D58 (h)): a
     * no is given to the session's brain as a turn of its own, "not this, fix it".
     */
    private void answerProposal(JsonRpcMessage response) {
        Asked asked = proposals.remove(String.valueOf(response.getId()));
        if (asked == null || response.getError() != null || response.getResult() == null) {
            return;
        }
        JsonNode outcome = JSON.valueToTree(response.getResult()).path("outcome");
        String chosen = "selected".equals(outcome.path("outcome").asText()) ? outcome.path("optionId").asText("") : "";
        String verdict = "accept".equals(chosen) ? HireEntry.ACCEPTED : "reject".equals(chosen) ? HireEntry.REJECTED : null;
        if (verdict == null) {
            return;
        }
        // FX-E1d: the person's word is kept in the engine's registry under the hire's engine plan id (the card's own id when it has none yet)
        HireRegistry.shared().judge(hires.judgementKeyOf(asked.planId()),
            new org.jawata.mcp.execution.Judgement(org.jawata.mcp.execution.Judgement.By.PERSON, verdict, java.util.Optional.empty(), java.util.Optional.empty()));
        java.util.Optional<HireEntry> answered = hires.answered(asked.planId());
        // 28h D58 (h): a no changes no file. It goes to the lead as "not this, fix it", which keeps what is useful and throws away the rest.
        String tookBack = HireEntry.REJECTED.equals(verdict) ? "Not accepted. Nothing was put back; your agent is asked to fix it." : "";
        answered.ifPresent(entry -> {
            ObjectNode shown = JSON.createObjectNode();
            shown.put("sessionUpdate", "tool_call_update");
            shown.put("toolCallId", asked.planId());
            shown.putObject("_meta").set("jawata/hire", entry.toMeta());
            if (!tookBack.isEmpty()) {
                shown.putArray("content").addObject().put("type", "content").putObject("content").put("type", "text").put("text", tookBack);
            }
            update(asked.session().id(), shown);
        });
        // The card with the verdict goes into the same turn, so a session loaded later shows the answer on the hire's card.
        recorder.record(AgentRecorder.Level.HIRED, asked.session(), "verdict_" + asked.planId(),
            "",
            "The person's answer to the proposal of " + asked.seat() + " (" + asked.planId() + "): " + verdict + (tookBack.isEmpty() ? "" : ". " + tookBack),
            answered.map(entry -> List.of(entry.cardLine())).orElse(List.of()));
        if (HireEntry.REJECTED.equals(verdict)) {
            aTurnOfItsOwn(asked.session(), "[you said no to the work of " + asked.seat() + "]", () -> "The person said no to the proposal of "
                + asked.seat() + " (" + asked.planId() + "): not this, fix it. Nothing was put back. Files it changed: "
                + String.join(", ", asked.proposal().files()) + ". Have the lead of this work check them: keep what passes its checks, throw away"
                + " only the broken files, and hire a new worker for what is left. The task stays open until its checks pass.", () -> { });
        }
    }

    /**
     * A hire started or finished, as the engine's registry says (Stage 24, M8): its card is made or changed on the connection whose conversation
     * the hire traces back to, whatever depth it is at. A hire of another connection's conversation is not this connection's to show.
     */
    /** The plans whose end this connection has recorded in a session's record. */
    private final java.util.Set<String> endedRecorded = ConcurrentHashMap.newKeySet();

    private void registryEvent(HireRegistry.Event event) {
        PrincipalSession session = sessions.get(HireRegistry.shared().rootOf(event.leadId()));
        if (session == null) {
            return;
        }
        hires.engineEvent(event).ifPresent(seen -> {
            showHire(session, seen);
            // A hire the engine ends after the turn that started it has ended is kept in the session's record in the state it ended in: the
            // turn's own line holds the card as that turn last saw it, which a session loaded later replays as failed (28h-C27-7).
            HireEntry ended = seen.entry();
            // Once per plan: a report held for a lead that ended is told again then, and its hire ended once (28h-C27-18).
            if (!HireEntry.RUNNING.equals(ended.state()) && !HireEntry.COMPACTING.equals(ended.state()) && !HireEntry.STALLED.equals(ended.state())
                && endedRecorded.add(ended.planId())) {
                // Nobody said anything: the line is the card alone, so a session loaded later shows no words as the person's or the agent's.
                recorder.record(AgentRecorder.Level.HIRED, session, "ended_" + ended.planId(), "", "", List.of(ended.cardLine()));
            }
        });
        // FX-E1d: a lead's fix was just judged on a hire of this chat: its card is shown changed and the change is kept in the lane, as it was when the
        // fix's own call was seen; the person's own accept or reject is not handed on (it is shown by answerProposal)
        if ("judged".equals(event.kind())) {
            hires.takeFixed().ifPresent(fixed -> showFixed(session, fixed));
        }
        if ("finished".equals(event.kind())) {
            tellHireLoad(session.id(), event);
        }
        // 28hb-135: main hired a pm, which hires the chain below it: a seat of it whose hire cannot start is said now
        if ("started".equals(event.kind()) && "pm".equals(event.seat())
            && (session.id().equals(event.leadId()) || HireRegistry.shared().isRoot(event.leadId()))) {
            tellTheChainsReadiness(session);
        }
        // A hire the session's own brain started in the background reports back to that brain as a new turn. A hire of a lead that is still running
        // is that lead's to receive; a hire of a lead that has ended has nobody above it to read its report but the chat, so it comes to the
        // principal, with a line saying whose hire it was (Stage 24, M14).
        if (("finished".equals(event.kind()) || "stalled".equals(event.kind()) || "returned".equals(event.kind())) && event.background()) {
            boolean own = session.id().equals(event.leadId()) || HireRegistry.shared().isRoot(event.leadId());
            // A finished report whose lead has ended is taken by the nearest lead above that still runs (D55); the chat gets it only when none does.
            boolean aLeadTakesIt = "finished".equals(event.kind()) ? HireRegistry.shared().runningLeadAtOrAbove(event.leadId()).isPresent()
                : HireRegistry.shared().isRunningPlan(event.leadId());
            if (own || !aLeadTakesIt) {
                deliver(session, event, own ? ""
                    : "Note: this hire was started by " + HireRegistry.shared().labelOf(event.leadId()) + ", which has ended, so its report comes to you.\n");
            }
        }
    }

    /**
     * One turn at a time per session: the person's message and the report of a finished hire both go to the same brain, and a brain takes one
     * prompt at a time (measured: a second prompt while one is in flight cancels the first on two of the three brains). Whichever comes second waits.
     */
    private final Map<String, java.util.concurrent.locks.ReentrantLock> turnLocks = new ConcurrentHashMap<>();

    /** fix-turnline (a): the one note per session that a REPORT verdict left for main's agent; it goes in front of the session's next prompt and is then removed. */
    private final Map<String, String> pendingNotes = new ConcurrentHashMap<>();

    /**
     * How many messages of the person wait for a session's turn. A report that is only queued gives way to them: the person is answered after the
     * turn that is running, not after every report in line (Stage 24, D55). A turn already running is not cut short.
     */
    private final Map<String, java.util.concurrent.atomic.AtomicInteger> personsWaiting = new ConcurrentHashMap<>();

    /** The threads that carry the reports of finished hires to the brains, one task per report; they end with the connection. */
    private final java.util.concurrent.ExecutorService deliveries = java.util.concurrent.Executors.newCachedThreadPool(job -> {
        Thread thread = new Thread(job, "jawata-report");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * A hire this session's brain started in the background has finished: its report becomes a new turn of that brain (Stage 24, M10), so the
     * principal answers it, and the person sees it, without anyone having asked. It waits for a turn that is running, and the person's next
     * message waits for it.
     */
    private void deliver(PrincipalSession session, HireRegistry.Event event, String note) {
        // This connection has taken the report, so the registry no longer keeps it for a connection opened later; a hire that has only gone
        // quiet has no report yet and keeps nothing (28h Stage 27, z28).
        boolean quiet = "stalled".equals(event.kind());
        // 28hb-13 (K11): a pm sent back to one step of its plan for the second time has no report yet either; main hears of it as a turn
        boolean returned = "returned".equals(event.kind());
        String who = event.label();
        // 2b_0, the architect's C2b finding 2: marked delivered once the turn that carries it has been given, not before, so a turn that
        // could not be given leaves the report kept for this chat's next connection instead of lost
        aTurnOfItsOwn(session,
            quiet ? "[" + who + " has gone quiet]" : returned ? "[" + who + " is at the same step a second time]" : "[report of " + who + "]",
            () -> note + (quiet ? quietNotice(event) : returned ? returnedNotice(event) : reportOf(session, event)),
            quiet || returned ? () -> { } : () -> HireRegistry.shared().markDelivered(event));
    }

    /**
     * What the brain is told when a lead it hired was sent back to one step of the plan it entered for the second time without passing it
     * (28hb-13): who, where the plan stands, that the lead still runs, and what can be done. Information from the engine, not an instruction.
     */
    private String returnedNotice(HireRegistry.Event event) {
        return "A lead you hired has come back to the same step a second time: " + event.label() + " ended a turn with "
            + "that step of its plan still open and was sent back to it by the engine, for the second time with no step passed in between. "
            + org.jawata.mcp.execution.HireReport.standingLine(event.answer()) + "\nIt is still running, and this is information from the engine, "
            + "not an instruction. Tell the person; you can ask the lead what blocks it (hire with action ask), stop it, or leave it.";
    }

    /**
     * A command this session's brain started in the background has ended (28h-bugfixes H30, his requirement of 2026-12-05): its end becomes a
     * new turn of that brain, as a hire's report does, so the brain is woken and nobody waits in {@code shell_wait}. A job of another caller is
     * not this session's.
     */
    private void jobEnded(String owner, org.jawata.mcp.tools.ShellJobs.Status ended) {
        PrincipalSession session = owner == null ? null : sessions.get(owner);
        // 28hb-198: the principal's brain calls the engine under a key of its own, not under the session id; a job owned by that key is its chat's
        if (session == null && owner != null && HireRegistry.shared().isRoot(owner)) {
            session = sessions.get(HireRegistry.shared().rootOf(owner));
        }
        if (session == null) {
            return;
        }
        aTurnOfItsOwn(session, "[background command " + ended.jobId() + " " + ended.state() + "]", () -> ShellJobs.jobEndText(ended), () -> { });
    }

    /**
     * What waits for a session's turn: the line the person sees, the text the brain is given, read when the turn starts, and what is done
     * once the turn that carried it has been given (a report is marked delivered then, 2b_0 C2b finding 2).
     */
    record WaitingTurn(String shown, java.util.function.Supplier<String> text, Runnable given) {
    }

    /**
     * The turns of its own that wait for each session, in the order they came (28h-bugfixes 2b_0 S3, candidate (iii) of open list #18). Each
     * report was a turn of its own, and the waiting ones took the turn in whatever order their threads polled the lock: when the person stopped
     * all hires, main got twelve turns, the pm's report after her hires'.
     */
    private final Map<String, java.util.concurrent.ConcurrentLinkedQueue<WaitingTurn>> waitingTurns = new ConcurrentHashMap<>();

    /**
     * A turn the engine gives the session's brain, not typed by the person: it waits for a running turn, and the person's messages go first.
     * Whatever waits when the turn is free is given as ONE turn, in the order it came, so reports that arrive together are answered once.
     */
    private void aTurnOfItsOwn(PrincipalSession session, String shown, java.util.function.Supplier<String> text, Runnable given) {
        java.util.concurrent.ConcurrentLinkedQueue<WaitingTurn> waiting = waitingTurns.computeIfAbsent(session.id(),
            key -> new java.util.concurrent.ConcurrentLinkedQueue<>());
        waiting.add(new WaitingTurn(shown, text, given));
        deliveries.execute(() -> {
            java.util.concurrent.locks.ReentrantLock turn = turnLocks.computeIfAbsent(session.id(), key -> new java.util.concurrent.locks.ReentrantLock());
            if (!takeTheTurnAfterThePersons(turn, session.id())) {
                return;
            }
            List<WaitingTurn> taken = new ArrayList<>();
            try {
                for (WaitingTurn next = waiting.poll(); next != null; next = waiting.poll()) {
                    taken.add(next);
                }
                // empty when an earlier delivery took this one into its turn
                if (!taken.isEmpty()) {
                    conductTurn(JSON.createObjectNode(), session, "msg_" + UUID.randomUUID(), String.join(" ", taken.stream().map(WaitingTurn::shown).toList()),
                        textOf(taken), false, false);
                    taken.forEach(one -> one.given().run());
                }
            } catch (RuntimeException failed) {
                java.util.logging.Logger.getLogger(AcpServer.class.getName()).log(java.util.logging.Level.WARNING,
                    "the turn \"" + taken.stream().map(WaitingTurn::shown).toList() + "\" could not be given", failed);
            } finally {
                turn.unlock();
            }
        });
    }

    /**
     * The text of one turn that carries what waited: one text as it is, several in the order they came, said to be answered together. A text
     * that cannot be read is named with why, in its place, and the others still come (2b_0, the architect's C2b finding 2).
     */
    static String textOf(List<WaitingTurn> taken) {
        if (taken.size() == 1) {
            return readable(taken.get(0));
        }
        StringBuilder text = new StringBuilder(taken.size() + " messages from the engine came while you were busy, in the order they came. Answer them "
            + "together, in one reply.");
        for (WaitingTurn one : taken) {
            text.append("\n\n---\n").append(one.shown()).append("\n").append(readable(one));
        }
        return text.toString();
    }

    /** The text of one waiting turn, or the sentence that it could not be read and why. */
    private static String readable(WaitingTurn one) {
        try {
            return one.text().get();
        } catch (RuntimeException failed) {
            java.util.logging.Logger.getLogger(AcpServer.class.getName()).log(java.util.logging.Level.WARNING, "the text of " + one.shown() + " could not be read", failed);
            return "The engine could not read this message (" + failed + "); ask for it again if you need it.";
        }
    }

    /**
     * Takes the session's turn for a report, but only while no message of the person waits for it: a report in line gives way to the person's
     * message, which then waits only for the turn that is already running. Returns false when the connection ended while it waited.
     */
    private boolean takeTheTurnAfterThePersons(java.util.concurrent.locks.ReentrantLock turn, String sessionId) {
        java.util.concurrent.atomic.AtomicInteger waiting = personsWaiting.computeIfAbsent(sessionId, key -> new java.util.concurrent.atomic.AtomicInteger());
        try {
            while (waiting.get() > 0 || !turn.tryLock()) {
                Thread.sleep(50);
            }
            return true;
        } catch (InterruptedException ended) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * The one place that tells the brain the mode the person set, and, when it is team, warns of the seats that cannot be hired. The channel
     * was checked by {@code session.setMode} before this is reached.
     * @param team whether the mode is team; false is single
     */
    private void grant(PrincipalSession session, boolean team) {
        // D57 (m): the brain is told, so the jawata hook inside it obeys the button as well.
        tellTheBrain(team, engineLineOfTheChat());
        if (team) {
            // 28hb-135: nobody is at the keyboard from now, so a seat whose hire cannot start is said now, not when its hire is refused
            tellTheChainsReadiness(session);
        }
    }

    /**
     * The grant the one brain of this connection was last told, null before any (28h-bugfixes H14): the brain and its state file serve every
     * conversation of the connection, so it is told the grant of the conversation whose turn runs, and only when that differs.
     */
    private volatile BrainTold brainTold;

    /** What the brain was last told (28i 1.5 (e), D2a-2): the grant and the engine's line; the brain is told again when either differs. */
    private record BrainTold(boolean team, String line) {
    }

    /**
     * The conversation whose turn the one brain of this connection last answered, null before any (28h-bugfixes 2a_2 P2): a turn of another
     * conversation hands the brain that conversation first, so it reloads that conversation's own session or is given its turns, and a prompt is
     * never answered in another conversation's session.
     */
    private volatile String brainsConversation;

    /** Hands the brain the conversation whose turn starts, when it is not the one it last answered and there is something to hand over. */
    private void comeIntoTheConversationOf(PrincipalSession session) {
        if (session.id().equals(brainsConversation)) {
            return;
        }
        List<AgentRecorder.Turn> said = recorder.turns(session.id());
        if (!said.isEmpty() || brainsConversation != null) {
            brain.reopen(session.id(), said);
        }
        brainsConversation = session.id();
    }

    private void tellTheBrain(boolean on, String line) {
        brainTold = new BrainTold(on, line);
        brain.autonomyChanged(on ? org.jawata.mcp.execution.Mode.TEAM : org.jawata.mcp.execution.Mode.SINGLE, line);
    }

    /**
     * The person's command {@code run} has been accepted (1.5 C2b): a turn starts by itself, with no message of the person's, telling the brain to
     * take the next open step of the plan. It is built the way {@link #deliver} builds a report's turn. A turn that is already running starts no
     * second one: it carries on at its own end. The plan is read when the turn is taken, so a step that was cleared while the turn waited is not
     * asked for: with no step open or no plan entered the chat is told so and no turn starts, and the run stays, since it has no switch to end.
     *
     * @param session the chat whose turn starts
     */
    private void startATurnByItself(org.jawata.mcp.agent.PrincipalSession session) {
        inATurnTakenByItself(session, "the turn the run starts", messageId -> {
                TurnBoundary.Opening opening = boundary.openingOf(session);
                if (opening.standing() == TurnBoundary.Standing.ORDER) {
                    // 28i R1.1 E6: his order is handed on here, where the turn is taken, and main is told it in the order's own words
                    Optional<String> order = boundary.handOnTheNextOrder(session);
                    if (order.isPresent()) {
                        conductTurn(JSON.createObjectNode(), session, messageId, "[order: handed on]", order.get(), false, false);
                    }
                    return;
                }
                if (opening.standing() == TurnBoundary.Standing.NONE_OPEN) {
                    // the run has no switch to end: the chat is told, nothing is started, and the run stays
                    update(session.id(), ReplayPages.messageChunk("agent_message_chunk", "The run is on, but no step is open, so nothing was started.\n\n", messageId));
                    return;
                }
                if (opening.standing() == TurnBoundary.Standing.WORKING) {
                    // A hire is working on the step: the run stays on and no turn starts. The hire's report arrives as a turn, and its end
                    // resumes the plan through TurnBoundary#atTurnEnd.
                    StepLedger.Pending step = opening.step();
                    Optional<HireEntry> hire = hires.entry(step.planId());
                    String who = hire.flatMap(HireEntry::name).orElseGet(() -> hire.map(HireEntry::seat).orElse(step.planId()));
                    update(session.id(), ReplayPages.messageChunk("agent_message_chunk",
                        "The run is on: waiting for " + who + " to finish step " + step.index() + " of plan " + step.planId() + ".\n\n", messageId));
                    return;
                }
                if (opening.standing() == TurnBoundary.Standing.YOURS) {
                    update(session.id(), ReplayPages.messageChunk("agent_message_chunk", "The run is on: the next step is yours: "
                        + boundary.personStep(session).orElse("a step of yours") + ".\n\n", messageId));
                    return;
                }
                if (opening.standing() == TurnBoundary.Standing.NO_PLAN) {
                    // No plan is entered (28h Stage 28 (i), M5): nothing is started, no brain is asked, and the run stays on.
                    update(session.id(), ReplayPages.messageChunk("agent_message_chunk",
                        "The run is on, but no plan is entered, so nothing was started.\n\n", messageId));
                    return;
                }
                String text = "[jawata] run: started\nTake the next open step of the sprint plan: step " + opening.step().index() + " of plan "
                    + opening.step().planId() + " (its gate is " + opening.step().gateTool() + "). Carry on until it passes, and run "
                    + opening.step().gateTool() + " to show that it has.";
                conductTurn(JSON.createObjectNode(), session, messageId, "[run: started]", text, false, false);
        });
    }

    /**
     * His command {@code give_order} has been accepted (28i R1.1 E6; ledger row 28i-R11pm-7): an idle chat is handed the order at once, in a
     * turn that starts by itself. Nothing but the hand-on happens here. When no order is owed by the time the turn is taken, because he
     * withdrew it or an earlier turn's end handed it on, no turn starts and the chat is told nothing; the run and its standings are not asked.
     *
     * @param session the chat that is handed the order
     */
    private void handOnAnOrderByItself(PrincipalSession session) {
        inATurnTakenByItself(session, "the turn that hands an order on", messageId -> boundary.handOnTheNextOrder(session)
            .ifPresent(order -> conductTurn(JSON.createObjectNode(), session, messageId, "[order: handed on]", order, false, false)));
    }

    /**
     * Takes the chat's turn for something the engine starts by itself and runs it: after the person's messages, never beside a turn that
     * is already running (that turn carries on at its own end), and with the turn given back whatever happens in it.
     *
     * @param session the chat whose turn is taken
     * @param what    the turn in words, for the log when it could not be conducted
     * @param turnOf  what the turn is, given the id of its message
     */
    private void inATurnTakenByItself(PrincipalSession session, String what, Consumer<String> turnOf) {
        java.util.concurrent.locks.ReentrantLock turn = turnLocks.computeIfAbsent(session.id(), key -> new java.util.concurrent.locks.ReentrantLock());
        if (turn.isLocked()) {
            return;
        }
        deliveries.execute(() -> {
            if (!takeTheTurnAfterThePersons(turn, session.id())) {
                return;
            }
            try {
                turnOf.accept("msg_" + UUID.randomUUID());
            } catch (RuntimeException failed) {
                java.util.logging.Logger.getLogger(AcpServer.class.getName()).log(java.util.logging.Level.WARNING, what + " could not be conducted", failed);
            } finally {
                turn.unlock();
            }
        });
    }

    /** What the brain is told when a hire it started has gone quiet: who, for how long, that it still runs, and what can be done (28h Stage 27, z28). */
    private String quietNotice(HireRegistry.Event event) {
        return "A hire you started has gone quiet: " + event.label() + " has shown no sign of life for "
            + HireRegistry.shared().quietCeiling() + " seconds. It is still running, and this is information from the engine, not an instruction. "
            + "The engine stops it if it stays quiet much longer, and its report then comes to you as usual; you can also stop it yourself from the "
            + "Agent Control panel, or leave it.";
    }

    /**
     * What the brain is told when a hire it started has ended: who, how it ended and what it answered, framed as information from an agent that
     * works for it and never as an instruction, and what is still out. The changes themselves are not in it: they are in the hire's record.
     */
    private String reportOf(PrincipalSession session, HireRegistry.Event event) {
        return org.jawata.mcp.execution.HireReport.of(event, HireRegistry.shared().runningNamesFor(session.id()));
    }

    /** Sends the host a hire's card: the first time as a tool call of its own, afterwards as an update of it. */
    private void showHire(PrincipalSession session, HireWatch.Seen seen) {
        HireEntry entry = seen.entry();
        ObjectNode shown = JSON.createObjectNode();
        shown.put("sessionUpdate", seen.created() ? "tool_call" : "tool_call_update");
        shown.put("toolCallId", entry.planId());
        // A client with no jawata view still shows each running agent as one tool-call line with its status (contract E3); the title is
        // told with every change of the card, so the line reads the state the hire is in and not the one it began in (28h-C27-6).
        shown.put("title", entry.title());
        if (seen.created()) {
            shown.put("kind", "execute");
        }
        shown.put("status", entry.acpStatus());
        shown.putObject("_meta").set("jawata/hire", entry.toMeta());
        update(session.id(), shown);
    }

    /** Shows the host a hire's card as it now stands, as an update of the hire's own tool call. */
    private void showCardUpdate(String sessionId, HireEntry entry) {
        ObjectNode shown = JSON.createObjectNode();
        shown.put("sessionUpdate", "tool_call_update");
        shown.put("toolCallId", entry.planId());
        shown.putObject("_meta").set("jawata/hire", entry.toMeta());
        update(sessionId, shown);
    }

    /**
     * An earlier hire has just been marked accepted-with-fix by a later hire that names it in {@code fixes}: the host sees its card change at
     * once, and the change is kept in the lane under its own key so a session loaded later shows it.
     */
    private void showFixed(PrincipalSession session, HireEntry fixed) {
        showCardUpdate(session.id(), fixed);
        recorder.record(AgentRecorder.Level.HIRED, session, "fixed_" + fixed.planId(),
            "",
            "A fix was sent for the result of " + fixed.seat() + " (" + fixed.planId() + "): " + HireEntry.ACCEPTED_WITH_FIX, List.of(fixed.cardLine()));
    }

    /**
     * Gives the project record his release order for the release word he typed on the host's channel, for the tag the word names or none ({@code ""}).
     * The record refuses a second order while one is open, and a stage whose checkpoint audit is locked; that refusal is not a failure of the prompt,
     * which goes on as before. Answers the record's refusal sentence whole, or {@code ""} when the order was given or the chat has no record.
     */
    private String openTheReleaseOrder(String typedWord) {
        org.jawata.mcp.learn.ProjectRecord record = projectRecord.get();
        if (record != null) {
            org.jawata.mcp.learn.ProjectRecord.Answer answer = record.openReleaseOrder(Channel.HOST,
                org.jawata.mcp.execution.PersonsWords.tagIn(typedWord).orElse(""),
                org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now());
            return answer.applied() ? "" : answer.reason();
        }
        return "";
    }

    /**
     * His typed {@code /override <sprint> <step>} gives the chat's project record his override command, with his message verbatim as the words and
     * TYPED_WORD as how. The line that tells the brain what the record answered, or {@code ""} when the message is not that word or the chat has no record.
     */
    private String overrideTyped(String typed) {
        org.jawata.mcp.learn.ProjectRecord record = projectRecord.get();
        java.util.Optional<org.jawata.mcp.execution.PersonsWords.OverrideWord> word = org.jawata.mcp.execution.PersonsWords.overrideIn(typed);
        if (record == null || word.isEmpty()) {
            return "";
        }
        ObjectNode arguments = JSON.createObjectNode().put("sprint", word.get().sprint()).put("step", word.get().step());
        if (!word.get().stage().isEmpty()) {
            arguments.put("stage", word.get().stage());
        }
        if (!word.get().phase().isEmpty()) {
            arguments.put("phase", word.get().phase());
        }
        arguments.put("words", typed).put("how", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD.name());
        ObjectNode answer = record.command(Channel.HOST, "override", arguments);
        return "The record's answer to your /override: " + (answer.path("ok").asBoolean() ? "applied." : "refused: " + answer.path("refused").asText());
    }

    private JsonRpcMessage prompt(Object id, JsonNode params, Channel from) {
        PrincipalSession session = sessionOf(params);
        if (session == null) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "Unknown session: " + textField(params, "sessionId"), null);
        }
        if (session.side()) {
            return sidePrompt(id, params, session);
        }
        String messageId = "msg_" + UUID.randomUUID();
        String typed = textOf(params.get("prompt"));
        org.jawata.mcp.execution.TypedWords table = typedWords.get();
        List<org.jawata.mcp.execution.TypedWord> words = table.read(typed, programWordsOf());
        String text = table.order(words, typed);
        boolean pausesTheRun = false;
        if (from == Channel.HOST) {
            // Only the person's message is the person's word: it restarts the tries. The same call from a hired agent does not.
            boundary.personSpoke(session);
            // W4b A2: his message goes to the completion door at the start of his turn, so the model is fed it while the brain answers
            handToTheDoor("his message", door -> door.hisMessageArrived(typed));
            // 28hb-227: his message begins the chat's hire names again; a turn the engine starts by itself never comes through here
            HireRegistry.shared().messageBegins(session.id());
            // 28h D57 (j): his message is what a release is checked against; only this path, the host's, writes it.
            brain.toolSessionKey().ifPresent(key -> org.jawata.mcp.execution.PersonsWords.said(key, typed, table.hiredSeats(words)));
            // S2 W5: a word that needs input and has none is answered with its question; the brain is not called and the turn ends
            java.util.Optional<String> missing = table.missingInput(words, typed);
            if (missing.isPresent()) {
                return askForInput(id, session, messageId, typed, missing.get());
            }
            // S2 W5: the typed autocontinue words set the mode through the setter of the mode option; the turn then goes on to main with the ordered text
            words.stream().findFirst().filter(first -> first.atStart() && "command".equals(first.kind())
                && ("autocontinue".equals(first.word()) || "autocontinue-off".equals(first.word())))
                .ifPresent(first -> applyMode(session, "autocontinue".equals(first.word()), from));
            // 28i 1.9 (a) I4a2: the same typed release word, matched by the pattern PersonsWords applies, also gives the chat's project record his
            // order, whether or not the brain presents a tool-session key
            if (org.jawata.mcp.execution.PersonsWords.isReleaseWord(typed)) {
                String releaseAnswer = openTheReleaseOrder(typed);
                if (!releaseAnswer.isEmpty()) {
                    text = releaseAnswer + "\n" + text;
                    // 28i R1.1 pre-J S10: the sentence also goes to the person's chat, whole and once, as a message of its own, before the brain's turn
                    update(session.id(), ReplayPages.messageChunk("agent_message_chunk", releaseAnswer, "msg_" + UUID.randomUUID()));
                }
            }
            // 28i R1.1 R-A3(b): his typed /override <sprint> <step> lets the refused step through; the record's answer goes before his message for main
            String overrideAnswer = overrideTyped(typed);
            if (!overrideAnswer.isEmpty()) {
                text = overrideAnswer + "\n" + text;
            }
            // 1.5 C2a-2 (D3): his go on ends the pause of the chat's run before the turn runs; any other message of his pauses the run, in Single, once
            // the brain has answered it. Decided here, at his message and by the mode it finds; the engine's own turns never come through here.
            boolean wasPaused = session.run() != null && session.run().paused();
            resumeOnGoOn(session, typed);
            if (wasPaused && !session.run().paused()) {
                tellProjectChanged();
            }
            pausesTheRun = messagePausesTheRun(session, typed);
            // S2 W5 (this reverses 1.5 C1b, finding F10 of the design): a typed /autocontinue and /autocontinue-off are typed commands that act through
            // the setter of the option mode (his channel only), above; where the commands folder has no file for them they stay ordinary text.
        }
        java.util.concurrent.locks.ReentrantLock turn = turnLocks.computeIfAbsent(session.id(), key -> new java.util.concurrent.locks.ReentrantLock());
        String stopReason;
        java.util.concurrent.atomic.AtomicInteger waiting = personsWaiting.computeIfAbsent(session.id(), key -> new java.util.concurrent.atomic.AtomicInteger());
        boolean person = from == Channel.HOST;
        if (person) {
            waiting.incrementAndGet();
        }
        try {
            turn.lock();
        } finally {
            if (person) {
                waiting.decrementAndGet();
            }
        }
        try {
            stopReason = conductTurn(params, session, messageId, typed, text, pausesTheRun, person);
        } finally {
            turn.unlock();
        }
        ObjectNode result = JSON.createObjectNode();
        result.put("stopReason", stopReason);
        return JsonRpcMessage.successResponse(id, result);
    }

    private String conductTurn(JsonNode params, PrincipalSession session, String messageId, String typed, String text, boolean pausesTheRun, boolean hisTurn) {
        StringBuilder said = new StringBuilder();
        // The main seat's text reaches the person as the brain writes it. The review before sending (S11, D25) was removed by D56 (a): it
        // doubled every turn's time and rewrote plain answers into decisions; a lead puts its hires' results into the reader's terms instead.
        Consumer<String> chunks = chunk -> {
            said.append(chunk);
            update(session.id(), ReplayPages.messageChunk("agent_message_chunk", chunk, messageId));
        };
        Map<String, ObjectNode> toolState = new java.util.LinkedHashMap<>();
        Consumer<JsonNode> toolCalls = call -> {
            ObjectNode forwarded = ((ObjectNode) call).deepCopy();
            java.util.Optional<HireEntry> seen = hires.observe(call);
            seen.ifPresent(entry -> {
                ObjectNode meta = forwarded.path("_meta").isObject() ? (ObjectNode) forwarded.get("_meta") : forwarded.putObject("_meta");
                meta.set("jawata/hire", entry.toMeta());
                // A client with no jawata view still shows each running agent as one tool-call line with its status (contract E3).
                forwarded.put("kind", "execute");
                forwarded.put("title", entry.title());
                if (HireEntry.FAILED.equals(entry.state())) {
                    // The wire's call status has only pending, in_progress, completed and failed: a refused hire is not a failed brain, so it
                    // stays completed (the title and the card's state and refusal say it was refused), and an unchanged in_progress would spin.
                    // FX-E5 b: a card that ended with an outcome tells the status of that outcome: failed only for a hire that left nothing.
                    forwarded.put("status", entry.acpStatus());
                }
            });
            update(session.id(), forwarded);
            // D57 (l): a hire this chat's own brain started belongs to this chat, whatever caller id the engine saw its call under; a hire that
            // already ended before the chat learned it is shown and reported now.
            seen.flatMap(HireEntry::enginePlan).flatMap(plan -> HireRegistry.shared().startedFrom(plan, session.id()))
                .ifPresent(this::registryEvent);
            seen.ifPresent(entry -> askAboutProposal(session, entry));
            hires.takeFixed().ifPresent(fixed -> showFixed(session, fixed));
            ObjectNode state = toolState.computeIfAbsent(call.path("toolCallId").asText(), key -> JSON.createObjectNode());
            for (String field : List.of("title", "status")) {
                if (call.hasNonNull(field)) {
                    state.set(field, call.get(field));
                }
            }
        };
        String stopReason = "end_turn";
        cancelled.remove(session.id());
        running.put(session.id(), Thread.currentThread());
        try {
            // The brain presents a key of its own on its tool calls, not the chat's id: tell the registry whose chat it speaks for, so a hire
            // this brain starts is shown and reported on this connection.
            brain.toolSessionKey().ifPresent(key -> HireRegistry.shared().speaksFor(key, session.id()));
            // 28h-bugfixes H14 (root cause in 28h-bugfixes-evidence/1b-autocontinue-root-cause.md): the hook inside the one shared brain reads
            // the grant of the conversation whose turn this is, the person's turn and the engine's alike, and not that of the last one opened
            boolean team = session.mode() == org.jawata.mcp.execution.Mode.TEAM;
            // 28i 1.5 (e), D2a-2: the line changes between two turns (a run starts, pauses, goes on), so the pair is compared, not the grant alone
            String line = engineLineOfTheChat();
            if (!new BrainTold(team, line).equals(brainTold)) {
                tellTheBrain(team, line);
            }
            brain.attachImages(imagesOf(params.get("prompt")));
            comeIntoTheConversationOf(session);
            stopReason = answerUntilTheTurnEnds(session, text, chunks, toolCalls, stopReason, pausesTheRun);
            tellOptionsIfChanged(session);
            tellLoadFailure(session.id(), "main", brain.loadFailure().orElse(""));
        } finally {
            running.remove(session.id());
            Thread.interrupted(); // a cancel that arrived after the brain finished must not poison the connection's worker
            // A hire is kept as its card, so a session loaded later shows the hire's figures and state again; any other call as one finished line.
            List<String> toolLines = toolState.entrySet().stream()
                .map(call -> hires.entry(call.getKey()).map(HireEntry::cardLine).orElseGet(() -> toolLine(call.getValue()))).toList();
            recorder.record(AgentRecorder.Level.PRINCIPAL, session, messageId, typed, said.toString(), toolLines,
                why -> {
                    if (toldNotSaved.add(session.id())) {
                        update(session.id(), ReplayPages.messageChunk("agent_message_chunk", "\n\n[jawata] This conversation was not saved to History: " + why
                            + "\n\n", messageId));
                    }
                }, brain.sessionName().orElse(null));
            // W4b A2: the agent's whole answer goes to the completion door when his turn ends; the engine's own turns hand it nothing
            if (hisTurn && said.length() > 0) {
                String answer = said.toString();
                handToTheDoor("the agent's answer", door -> door.agentAnswerArrived(answer));
            }
            // 28h-bugfixes 2a_2 P1: which program answered this turn, and its session for the conversation, so a reopen can reload that session
            MainSessions.installed().ifPresent(kept -> brain.currentBrain().ifPresent(program -> brain.programSession()
                .ifPresent(programSession -> kept.answered(session.id(), messageId, program, programSession))));
            // Row 28hb-254: and the model that session was on when the turn ended, so the conversation opened again is put back on it
            MainSessions.installed().ifPresent(kept -> brain.currentBrain().ifPresent(program -> brain.currentModelValue()
                .ifPresent(model -> kept.ranOn(session.id(), program, model))));
        }
        return stopReason;
    }

    private String answerUntilTheTurnEnds(PrincipalSession session, String text, Consumer<String> chunks,
            Consumer<JsonNode> toolCalls, String stopReason, boolean pausesTheRun) {
        while (true) {
            // fix-turnline (a): the note a REPORT verdict left for main's agent goes in front of this prompt, once, and is cleared in the same step
            String note = pendingNotes.remove(session.id());
            if (note != null) {
                text = note + "\n\n" + text;
            }
            brain.answer(text, chunks, toolCalls, thought -> update(session.id(), ((ObjectNode) thought).deepCopy()));
            // 1.5 C2a-2 (D3): the person's message in Single pauses the run once the brain has answered it, whether the turn ended by the answer
            // or by Stop, and before the boundary asks whether the run goes on; the resumptions that follow are the engine's own, not his
            if (pausesTheRun) {
                pauseTheRunOf(session);
                tellProjectChanged();
                pausesTheRun = false;
            }
            // v4.6.28's release run: a step whose gate never passes resumed the turn without end after the connection had closed, until the
            // test JVM ran out of memory; a closed connection ends the turn as Stop does
            if (cancelled.contains(session.id()) || connectionClosed) {
                stopReason = "cancelled";
                break;
            }
            TurnBoundary.Verdict verdict = boundary.atTurnEnd(session);
            if (verdict.goesOn()) {
                // a step of the run is resumed, or one of his orders is handed on (28i R1.1 E6): the verdict owns what the brain is told
                chunks.accept("\n\n" + verdict.text() + "\n\n");
                text = verdict.prompt();
                continue;
            }
            if (verdict.kind() == TurnBoundary.Kind.REPORT) {
                // fix-turnline (a): the report is a note for main's agent, never a line in the person's chat; a newer note replaces the older
                pendingNotes.put(session.id(), verdict.text());
            }
            break;
        }
        return stopReason;
    }

    /** 1.5 C2a-2 (D3): his typed go on, the whole message and nothing else in it, ends the pause of the chat's run in either mode; the message still reaches the brain as typed. */
    private static void resumeOnGoOn(PrincipalSession session, String typed) {
        org.jawata.mcp.learn.Run run = session.run();
        if (run != null && org.jawata.mcp.execution.PersonsWords.saidGoOn(typed)) {
            run.resume();
        }
    }

    /** Whether the message he typed pauses the chat's run once the brain has answered it: a run is going, the mode is Single, and the message is not the go on. */
    private static boolean messagePausesTheRun(PrincipalSession session, String typed) {
        return session.run() != null && session.mode() == org.jawata.mcp.execution.Mode.SINGLE && !org.jawata.mcp.execution.PersonsWords.saidGoOn(typed);
    }

    /** Pauses the chat's run, when it has one: the turn boundary then does not send the brain on until his command run or his go on. */
    private static void pauseTheRunOf(PrincipalSession session) {
        org.jawata.mcp.learn.Run run = session.run();
        if (run != null) {
            run.pause();
        }
    }

    /** Where the words a person types are read from, a table over two empty folders until the engine offers one: every prompt then goes as typed. */
    private volatile Supplier<TypedWords> typedWords = () -> TypedWords.over(java.util.Optional::empty, java.util.Optional::empty);

    /** The brain a consult is answered by, one for each consult (application wiring). */
    private volatile java.util.function.Supplier<AgentBrain> consultBrains =
        () -> (prompt, chunks) -> chunks.accept("This agent has no consultant.");

    void offerConsultBrains(java.util.function.Supplier<AgentBrain> consultBrains) {
        this.consultBrains = consultBrains;
    }

    /** Why the consultant may not run on a brain of this name, or none (the consult's rule, C1b-2 audit); none is refused until the engine offers it. */
    private volatile java.util.function.Function<String, java.util.Optional<String>> consultRule = brainName -> java.util.Optional.empty();

    /** Installs the consult's rule, which a pick for the consultant is held to before it is stored (application wiring). */
    void offerConsultRule(java.util.function.Function<String, java.util.Optional<String>> rule) {
        this.consultRule = rule == null ? brainName -> java.util.Optional.empty() : rule;
    }

    /** What main is asked, when the person typed {@code /consult}: the prompt is main's, the review is not (28h-bugfixes 1a M7). */
    private static String briefRequest(String topic) {
        return "The person typed /consult " + topic + "\n\nWrite the prompt for a consultant who gives a second opinion on it: another "
            + "company's agent, with none of this conversation, that can read this project's files and use the jawata analysis tools and can "
            + "change nothing. Say what is asked and what to look at. Leave out your own view and your reasoning. Answer with the prompt alone, "
            + "and call no tool.";
    }

    /** Main writes the consultant's prompt, between two turns of its own; nothing of it shows in the conversation. */
    private JsonRpcMessage consultBrief(Object id, JsonNode params) {
        PrincipalSession session = sessionOf(params);
        String topic = textField(params, "topic");
        if (session == null || session.side() || topic == null || topic.isBlank()) {
            return JsonRpcMessage.errorResponse(id, JsonRpcMessage.JsonRpcError.INVALID_PARAMS, "a consult needs the conversation and a topic", null);
        }
        java.util.concurrent.locks.ReentrantLock turn = turnLocks.computeIfAbsent(session.id(), key -> new java.util.concurrent.locks.ReentrantLock());
        StringBuilder written = new StringBuilder();
        turn.lock();
        try {
            brain.answer(briefRequest(topic.strip()), written::append);
        } finally {
            turn.unlock();
        }
        String failed = brain.loadFailure().orElse("");
        if (!failed.isEmpty() || written.toString().isBlank()) {
            return JsonRpcMessage.errorResponse(id, JsonRpcMessage.JsonRpcError.INTERNAL_ERROR,
                "main could not write the consultant's prompt" + (failed.isEmpty() ? "" : ": " + failed), null);
        }
        return JsonRpcMessage.successResponse(id, JSON.createObjectNode().put("prompt", written.toString().strip()));
    }

    /** Installs the table of the words a person types, read again for each message (application wiring; S2 W5). */
    void offerTypedWords(Supplier<TypedWords> table) {
        this.typedWords = table;
    }

    /** The words of the message the brain's program answers to by itself, as the table reads them (they are the program's, not the engine's). */
    private List<String> programWordsOf() {
        return brain.ownCommands().stream().map(AdvertisedCommand::name).toList();
    }

    /**
     * His message carried a word that needs input and none follows it: the question goes to the person's chat as a message of its own, the
     * turn is kept in the conversation's history with that answer, and the brain is not called (S2 W5).
     */
    private JsonRpcMessage askForInput(Object id, PrincipalSession session, String messageId, String typed, String question) {
        update(session.id(), ReplayPages.messageChunk("agent_message_chunk", question, messageId));
        recorder.record(AgentRecorder.Level.PRINCIPAL, session, messageId, typed, question, List.of());
        return JsonRpcMessage.successResponse(id, JSON.createObjectNode().put("stopReason", "end_turn"));
    }

    /** The picture blocks of a prompt, as the host sent them. */
    private static List<JsonNode> imagesOf(JsonNode prompt) {
        List<JsonNode> images = new java.util.ArrayList<>();
        if (prompt != null) {
            prompt.forEach(block -> {
                if ("image".equals(block.path("type").asText())) {
                    images.add(block);
                }
            });
        }
        return images;
    }

    /**
     * One tool call as the recording keeps it, a single finished line: its title and how it ended. An update that carries no title or no
     * status (the brain streams both in pieces) leaves the missing half out rather than inventing it.
     */
    private static String toolLine(JsonNode call) {
        String title = call.path("title").asText("");
        String status = call.path("status").asText("");
        return title.isEmpty() ? status : status.isEmpty() ? title : title + " — " + status;
    }

    /** How many sessions a {@code session/list} answers at a time; the engine's setting, ten until it is read. */
    private volatile int historyPage = SESSIONS_LISTED;

    /** Sets the page size of {@code session/list} (his ruling 2026-11-18: ten at a time, a setting). */
    void pageOf(int size) {
        this.historyPage = Math.max(1, size);
    }

    /**
     * {@code session/list}: one page of the person's conversations from every client, most recently active first. {@code cursor} asks for the
     * page after the one that ended on it; the answer carries {@code nextCursor} when there are more. Each row names the client that wrote it
     * in {@code _meta}, so a host can badge it.
     */
    private JsonRpcMessage listSessions(Object id, JsonNode params) {
        ObjectNode result = JSON.createObjectNode();
        ArrayNode list = result.putArray("sessions");
        String cwd = textField(params, "cwd");
        AgentRecorder.Page page = recorder.sessions(historyPage, textField(params, "cursor"));
        for (AgentRecorder.SessionInfo s : page.sessions()) {
            ObjectNode row = list.addObject();
            row.put("sessionId", s.sessionId());
            row.put("cwd", cwd == null ? "" : cwd);
            row.put("title", s.title());
            row.put("updatedAt", s.updatedAt());
            row.putObject("_meta").put("jawata/client", s.client()).put("jawata/clientName", AgentRecorder.nameOf(s.client()));
        }
        if (page.nextCursor() != null) {
            result.put("nextCursor", page.nextCursor());
        }
        return JsonRpcMessage.successResponse(id, result);
    }

    /**
     * {@code session/load}: replays what the recording holds of a session to the host as it was said (what was typed, the tool calls
     * as one finished line each, what the agent answered), then answers, and the session takes prompts again under its old id.
     */
    private JsonRpcMessage loadSession(Object id, JsonNode params) {
        String sessionId = textField(params, "sessionId");
        List<AgentRecorder.Turn> turns = sessionId == null ? List.of() : recorder.turns(sessionId);
        if (turns.isEmpty()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "No recorded session: " + sessionId, null);
        }
        String cwd = textField(params, "cwd");
        PrincipalSession session = sessions.computeIfAbsent(sessionId, key -> new PrincipalSession(key, cwd == null ? "" : cwd, false));
        brain.workIn(session.cwd());
        sessionWindows.declare(sessionId, cwd == null ? session.cwd() : cwd, params);
        // Row 28hb-254: a conversation opened again goes back onto the agent and the model its last turn was answered on (28h z79). The engine
        // keeps both itself: the chat remembers only the last conversation of a window, and an agent's own answer to a load does not name
        // what ran last (measured 2026-12-14). Main's stored choice is left as it is. An agent the registry no longer offers cannot be gone
        // back to, and the conversation then stays on the agent main is on, as before.
        MainSessions.installed().ifPresent(kept -> {
            List<MainSessions.Answered> answered = kept.turns(sessionId);
            if (answered.isEmpty()) {
                return;
            }
            String program = answered.get(answered.size() - 1).program();
            boolean on = brain.currentBrain().filter(program::equals).isPresent();
            if (on || Hirer.brainsIn(brainRegistry.get()).containsKey(program) && brain.useBrain(brainRegistry.get(), program)) {
                kept.modelOf(sessionId, program).ifPresent(brain::useModel);
            }
        });
        // 28h-bugfixes 2a_2 P2: the brain comes into this conversation at its first turn (comeIntoTheConversationOf), where it reloads its
        // program's own session of it or is given its most recent turns; the window is shown the turns here, as before
        // 28h-bugfixes H14: loading a conversation no longer tells the shared brain its grant; its next turn does (conductTurn)
        // 28i R1.2 8c: only the last page of the conversation is shown here; the turns before it are asked for with _jawata/session/older
        ReplayPages.Window page = ReplayPages.lastPage(turns.size());
        java.util.Set<String> replayedCards = new java.util.HashSet<>();
        for (int turnNo = page.first(); turnNo <= page.last(); turnNo++) {
            for (ObjectNode entry : ReplayPages.entries(turnNo, turns.get(turnNo - 1), replayedCards)) {
                update(sessionId, entry);
            }
        }
        // W4b A2: the last message of his and the last answer of the agent in the loaded turns go to the completion door
        String lastUser = "";
        String lastAgent = "";
        for (AgentRecorder.Turn turn : turns) {
            for (String typed : turn.his()) {
                lastUser = typed;
            }
            for (String said : turn.agent()) {
                lastAgent = said;
            }
        }
        String resumedUser = lastUser;
        String resumedAgent = lastAgent;
        handToTheDoor("the resumed conversation", door -> door.contextResumed(resumedUser, resumedAgent));
        ObjectNode result = JSON.createObjectNode();
        result.put("sessionId", session.id());
        result.set("configOptions", configOptions(session));
        result.putObject("_meta").set("jawata/replay", ReplayPages.replayMeta(page));
        return JsonRpcMessage.successResponse(id, result);
    }

    /**
     * Hands the completion door one piece of the conversation. The door's methods return at once and feed the model on a thread of
     * the door's own ({@code jawata-completion-feed}), so this never holds the turn's thread nor the load's. A RuntimeException from
     * the call, or from getting the door, is logged and the turn or the load goes on.
     *
     * @param what what is handed, for the log line
     * @param call the call on the door
     */
    private void handToTheDoor(String what, Consumer<CompletionDoor> call) {
        try {
            call.accept(completionDoor.get());
        } catch (RuntimeException failed) {
            java.util.logging.Logger.getLogger(AcpServer.class.getName()).log(java.util.logging.Level.WARNING,
                "the completion door could not be handed " + what, failed);
        }
    }

    /**
     * {@code _jawata/complete/flags}: the host tells this connection's two switch flags of the completion, {@code useList} and
     * {@code useModel}, at the opening of a conversation and at each flip. Both are required booleans (an optional {@code sessionId} is
     * ignored); a missing or non-boolean one is refused as invalid parameters naming the field, and a request from any channel but the
     * host's is answered as for a method that does not exist. The model flag goes to the door, which loads or releases the model.
     */
    private JsonRpcMessage setCompletionFlags(Object id, JsonNode params, Channel from) {
        if (from != Channel.HOST) {
            return JsonRpcMessage.errorResponse(id, METHOD_NOT_FOUND, "Method not found: _jawata/complete/flags", null);
        }
        for (String field : List.of("useList", "useModel")) {
            if (params == null || !params.path(field).isBoolean()) {
                return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "Invalid params: " + field + " must be a boolean", null);
            }
        }
        boolean useModel = params.path("useModel").asBoolean();
        completionFlags = new CompletionFlags(params.path("useList").asBoolean(), useModel);
        handToTheDoor("the completion flags", door -> door.flagsChanged(this, useModel));
        return JsonRpcMessage.successResponse(id, JSON.createObjectNode());
    }

    /**
     * {@code _jawata/session/older} (28i R1.2 step 8c): answers the page of turns just before the cursor the host holds, oldest turn first, each with the
     * entries a replay would have sent for it, and says whether more turns come before. Nothing is sent as {@code session/update}: the entries are in the
     * result. A session nobody recorded, and a {@code before} that is not a turn number from 2 to the total, are refused as invalid parameters.
     */
    private JsonRpcMessage olderPage(Object id, JsonNode params) {
        String sessionId = textField(params, "sessionId");
        List<AgentRecorder.Turn> turns = sessionId == null ? List.of() : recorder.turns(sessionId);
        if (turns.isEmpty()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "No recorded session: " + sessionId, null);
        }
        String before = textField(params, "before");
        java.util.OptionalInt cursor = ReplayPages.cursor(before, turns.size());
        if (cursor.isEmpty()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "Not a cursor: " + before, null);
        }
        ReplayPages.Window window = ReplayPages.before(turns.size(), cursor.getAsInt(), ReplayPages.sizeOf(params.get("size")));
        return JsonRpcMessage.successResponse(id, ReplayPages.olderResult(turns, window));
    }

    /**
     * {@code _jawata/session/runs} (28i R1.2 step 8c): the hires of the whole recording of a session, one row per hire in the order each first appears, so
     * Agent Control lists the earlier runs of a conversation without walking it page by page. The recording is read here and no chat entry is sent. A session
     * nobody recorded is refused as invalid parameters.
     */
    private JsonRpcMessage sessionRuns(Object id, JsonNode params) {
        String sessionId = textField(params, "sessionId");
        List<AgentRecorder.Turn> turns = sessionId == null ? List.of() : recorder.turns(sessionId);
        if (turns.isEmpty()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "No recorded session: " + sessionId, null);
        }
        return JsonRpcMessage.successResponse(id, ReplayPages.runsResult(turns));
    }

    private PrincipalSession sessionOf(JsonNode params) {
        String sessionId = textField(params, "sessionId");
        return sessionId == null ? null : sessions.get(sessionId);
    }

    /** The session of this connection with that id, or null when it holds none; here for the tests of the routes to see what a request did to a chat. */
    PrincipalSession sessionById(String sessionId) {
        return sessions.get(sessionId);
    }

    private static String textField(JsonNode params, String name) {
        return params != null && params.hasNonNull(name) ? params.get(name).asText() : null;
    }

    /**
     * Reads, in the background, the models of every agent of the registry that is not running (28h Stage 27, z49): one task per agent, on a
     * thread that is not the connection's worker, because asking opens that agent's session and waits for it. An answer that differs from the
     * one held is held for the next build and sent to the chat as the config-option update; a read that throws or answers nothing changes
     * nothing and sends nothing, so that agent keeps its one row.
     */
    private void readModelsInTheBackground(PrincipalSession session) {
        String running = brain.currentBrain().orElse(null);
        for (String name : Hirer.brainsIn(brainRegistry.get()).keySet()) {
            if (name.equals(running)) {
                continue;
            }
            try {
                modelReads.execute(() -> {
                    try {
                        List<AcpBrainSession.Model> answer = modelChoicesOf.apply(name);
                        if (answer == null || answer.isEmpty() || List.copyOf(answer).equals(modelsHeld.put(name, List.copyOf(answer)))) {
                            return;
                        }
                        update(session.id(), configOptionUpdate(session));
                    } catch (RuntimeException failed) {
                        java.util.logging.Logger.getLogger(AcpServer.class.getName()).log(java.util.logging.Level.WARNING,
                            "the models of " + name + " could not be read or sent", failed);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException closed) {
                java.util.logging.Logger.getLogger(AcpServer.class.getName()).log(java.util.logging.Level.FINE,
                    "the models of " + name + " are not read: the server is closed", closed);
                return;
            }
        }
    }

    private void advertiseCommands(String sessionId) {
        ObjectNode update = JSON.createObjectNode();
        update.put("sessionUpdate", "available_commands_update");
        ArrayNode list = update.putArray("availableCommands");
        for (AdvertisedCommand command : java.util.stream.Stream.concat(commands.get().stream(), brain.ownCommands().stream()).toList()) {
            ObjectNode entry = list.addObject();
            entry.put("name", command.name());
            entry.put("description", command.description());
            if (!command.hint().isBlank()) {
                entry.putObject("input").put("hint", command.hint());
            }
            entry.putObject("_meta").put("jawata/group", command.group());
        }
        update(sessionId, update);
    }

    /** The principal's brain option each session's host was last sent in an update, so a turn tells it only when that row changed. */
    private final Map<String, String> brainRowTold = new java.util.concurrent.ConcurrentHashMap<>();

    private ObjectNode configOptionUpdate(PrincipalSession session) {
        ObjectNode update = JSON.createObjectNode();
        update.put("sessionUpdate", "config_option_update");
        ArrayNode options = configOptions(session);
        update.set("configOptions", options);
        brainRowTold.put(session.id(), brainOptionOf(options));
        return update;
    }

    /** The principal's brain option among {@code options}, as text; empty when there is none. */
    private static String brainOptionOf(ArrayNode options) {
        for (JsonNode option : options) {
            if (PRINCIPAL_BRAIN.equals(option.path("id").asText())) {
                return option.toString();
            }
        }
        return "";
    }

    /**
     * Tells the host the options when the principal's brain row differs from what it was last told: a brain picked by the person opens its
     * session in the turn that follows, and only then are its models and the one it is on known (2026-11-16: the row kept the previous
     * brain's models). Only that row is compared, so a turn changes nothing else the host shows, the autonomy switch least of all.
     */
    private void tellOptionsIfChanged(PrincipalSession session) {
        if (!brainOptionOf(configOptions(session)).equals(brainRowTold.get(session.id()))) {
            update(session.id(), configOptionUpdate(session));
        }
    }

    /**
     * News of jawata's own for the host (28h-bugfixes 1a M6, M7): carried in {@code _meta} of a session info update, because the host's protocol
     * library refuses a kind of update the protocol does not know.
     */
    private static ObjectNode ownNews(String name, ObjectNode news) {
        ObjectNode update = JSON.createObjectNode().put("sessionUpdate", "session_info_update");
        update.putObject("_meta").set(name, news);
        return update;
    }

    /** The agents of each session the host was last told could not be loaded, so it is told once when they load again. */
    private final java.util.Set<String> toldNotLoaded = ConcurrentHashMap.newKeySet();

    /** A hired agent that could not be loaded is told to the host with its name; one of its seat that ran clean takes that away (28h-bugfixes M6). */
    private void tellHireLoad(String sessionId, HireRegistry.Event event) {
        JsonNode answer = event.answer();
        if (answer == null) {
            return;
        }
        String why = answer.path("stoppedBy").asText("");
        if (!why.contains(org.jawata.mcp.execution.AcpBrainSession.NOT_LOADED)) {
            why = answer.path("error").asText("");
        }
        if (why.contains(org.jawata.mcp.execution.AcpBrainSession.NOT_LOADED)) {
            String hint = org.jawata.mcp.execution.AcpBrainSession.asksForLogin(why) ? "." + PrincipalBrain.CONNECT_HINT : "";
            tellLoadFailure(sessionId, event.seat(), event.label() + ": " + why + hint);
        } else if (answer.path("cleanExit").asBoolean(false)) {
            tellLoadFailure(sessionId, event.seat(), "");
        }
    }

    /** Tells the host why this agent could not be loaded; an empty reason says it loads again, and is sent only after a reason was. */
    private void tellLoadFailure(String sessionId, String agent, String why) {
        String key = sessionId + "/" + agent;
        if (why.isEmpty()) {
            if (!toldNotLoaded.remove(key)) {
                return;
            }
        } else {
            toldNotLoaded.add(key);
        }
        update(sessionId, ownNews("jawata/loadError", JSON.createObjectNode().put("agent", agent).put("why", why)));
    }

    /** Tells every open chat the choice that was stored, so a menu shows it without the person asking again. */
    private void tellSeatChoice(org.jawata.mcp.execution.SeatBrains.Notice notice) {
        ObjectNode news = JSON.createObjectNode();
        news.put("seat", notice.seat());
        news.put("brain", notice.brain());
        news.put("model", notice.model());
        news.put("applies", "applies from the next hire of this seat");
        ObjectNode update = ownNews("jawata/seatChoice", news);
        for (PrincipalSession session : sessions.values()) {
            if (!session.side()) {
                this.update(session.id(), update);
            }
        }
    }

    private void update(String sessionId, ObjectNode update) {
        ObjectNode params = JSON.createObjectNode();
        params.put("sessionId", sessionId);
        params.set("update", update);
        out.accept(JsonRpcMessage.notification("session/update", params));
    }

    private static String textOf(JsonNode blocks) {
        StringBuilder text = new StringBuilder();
        if (blocks != null && blocks.isArray()) {
            for (JsonNode block : blocks) {
                if ("text".equals(block.path("type").asText())) {
                    text.append(block.path("text").asText());
                }
            }
        }
        return text.toString();
    }

    /** What says "no project record" to the host: the refusal of both project requests when none was offered. */
    private static final String NO_PROJECT_RECORD = "the engine has no project record";

    /** Where the engine's project record is read from, each time it is asked for; none offered, or a source that gives none, reads as no record. */
    private volatile Supplier<org.jawata.mcp.learn.ProjectRecord> projectRecord = () -> null;

    /** Installs how the engine is told the window of each chat session (application wiring, 28hb-292 step E2). */
    void offerSessionWindows(SessionWindows windows) {
        this.sessionWindows = windows == null ? SessionWindows.NONE : windows;
    }

    /**
     * Installs the source of the engine's project record (application wiring), which the connection-level requests {@code _jawata/project/snapshot}
     * and {@code _jawata/project/command} read. The server only routes to the record: every rule, and the refusal of a command that is not the
     * person's, stays in the record.
     */
    void offerProjectRecord(Supplier<org.jawata.mcp.learn.ProjectRecord> record) {
        this.projectRecord = record == null ? () -> null : record;
        // the record's changes are told to the host from the moment the record is offered until the connection ends; an earlier offer is let go first
        projectNewsEnd.run();
        org.jawata.mcp.learn.ProjectRecord offered = this.projectRecord.get();
        if (offered == null) {
            projectNewsEnd = () -> { };
            return;
        }
        Runnable news = offered.onChanged(this::tellProjectChanged);
        // 28i R1.1 E7: for the same time the record can ask this connection for its chat's run, which it does before his command moves it to another plans folder
        Runnable runs = offered.runHeldBy(() -> {
            PrincipalSession chat = chatOfTheConnection();
            return chat == null ? null : chat.run();
        });
        projectNewsEnd = () -> {
            news.run();
            runs.run();
        };
    }

    /**
     * Ends this connection's listening to the project record's changes, and its answering the record for its chat's run; it does nothing while
     * no record was offered.
     */
    private volatile Runnable projectNewsEnd = () -> { };

    /**
     * Tells every session of the connection that the project record changed, as news of jawata's own in {@code _meta} of a session info update.
     * It only notes the change and returns: the record may tell it on the plan ledger's lock.
     */
    private void tellProjectChanged() {
        if (connectionClosed) {
            return;
        }
        for (PrincipalSession session : sessions.values()) {
            ObjectNode news = JSON.createObjectNode().put("changed", true);
            org.jawata.mcp.learn.ProjectSnapshot.RunBlock block = runBlockOfTheChat();
            ObjectNode run = news.putObject("run");
            if (block.chat() == null) {
                run.putNull("chat");
            } else {
                run.put("chat", block.chat());
            }
            run.put("paused", block.paused()).put("mode", block.mode());
            update(session.id(), ownNews("jawata/project", news));
        }
    }

    /**
     * The run block of this connection's chat, for the snapshot and the news. The chat is the non-side session that holds a run, else the first
     * non-side session by id (the sessions are held unordered, so the ids are sorted for a stable choice), else none. {@code chat} names the
     * session only when it holds a run; a connection with no session answers chat null, paused false, mode single.
     */
    private org.jawata.mcp.learn.ProjectSnapshot.RunBlock runBlockOfTheChat() {
        PrincipalSession chat = chatOfTheConnection();
        if (chat == null) {
            return new org.jawata.mcp.learn.ProjectSnapshot.RunBlock(null, false, "single");
        }
        org.jawata.mcp.learn.Run run = chat.run();
        // a turn runs while the chat's turn lock is held, the fact inATurnTakenByItself reads; get, not computeIfAbsent: the snapshot adds no state
        java.util.concurrent.locks.ReentrantLock turn = turnLocks.get(chat.id());
        return new org.jawata.mcp.learn.ProjectSnapshot.RunBlock(run == null ? null : chat.id(), run != null && run.paused(),
            chat.mode() == org.jawata.mcp.execution.Mode.TEAM ? "team" : "single", turn != null && turn.isLocked(), true);
    }

    private PrincipalSession chatOfTheConnection() {
        List<PrincipalSession> chats = sessions.values().stream().filter(session -> !session.side())
            .sorted(java.util.Comparator.comparing(PrincipalSession::id)).toList();
        PrincipalSession chat = chats.stream().filter(session -> session.run() != null).findFirst()
            .orElse(chats.isEmpty() ? null : chats.get(0));
        return chat;
    }

    /**
     * The line the brain's hook relays (28i 1.5 (e), D2a-2), built from the chat's mode and run and the held project record. The run's current
     * stage is the first marked stage, in the record's order, that is not finished; finished is the snapshot's own {@code closed} list (every plan
     * under the stage has passed). A chat with no run, no record, no marked stage or none left open answers {@code M, no run}.
     */
    private String engineLineOfTheChat() {
        PrincipalSession chat = chatOfTheConnection();
        org.jawata.mcp.execution.Mode mode = chat == null ? org.jawata.mcp.execution.Mode.SINGLE : chat.mode();
        org.jawata.mcp.learn.Run run = chat == null ? null : chat.run();
        org.jawata.mcp.learn.ProjectRecord held = projectRecord.get();
        int marked = 0;
        int current = 0;
        if (run != null && held != null) {
            JsonNode snapshot = org.jawata.mcp.learn.ProjectSnapshot.of(held);
            java.util.Set<String> closed = new java.util.HashSet<>();
            for (JsonNode row : snapshot.path("closed")) {
                closed.add(row.path("sprint").asText() + "\u0000" + row.path("stage").asText());
            }
            for (JsonNode sprint : snapshot.path("sprints")) {
                for (JsonNode stage : sprint.path("stages")) {
                    if (!stage.path("mark").asBoolean()) {
                        continue;
                    }
                    marked++;
                    if (current == 0 && !closed.contains(sprint.path("name").asText() + "\u0000" + stage.path("id").asText())) {
                        current = marked;
                    }
                }
            }
        }
        return EngineLine.of(mode, run != null, run != null && run.paused(), current, marked);
    }

    /**
     * The whole snapshot of the project record, {@code "format": 2} ({@link org.jawata.mcp.learn.ProjectSnapshot#FORMAT}), with the run block of this
     * connection's chat. The additions of each sprint are the count the record holds, not recounted here: only found and the REFRESH order count them.
     * A connection with no record is refused, saying so.
     */
    private JsonRpcMessage projectSnapshot(Object id) {
        org.jawata.mcp.learn.ProjectRecord held = projectRecord.get();
        if (held == null) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, NO_PROJECT_RECORD, null);
        }
        return JsonRpcMessage.successResponse(id, org.jawata.mcp.learn.ProjectSnapshot.of(held, runBlockOfTheChat()));
    }

    /**
     * A command of the person for the project record, with the channel it arrived on: the record refuses any channel but the person's and any
     * name it does not know, and its small answer is the result. This method decides nothing itself.
     */
    private JsonRpcMessage projectCommand(Object id, JsonNode params, Channel from) {
        org.jawata.mcp.learn.ProjectRecord held = projectRecord.get();
        if (held == null) {
            return JsonRpcMessage.successResponse(id, JSON.createObjectNode().put("ok", false).put("refused", NO_PROJECT_RECORD));
        }
        String name = textField(params, "name");
        ObjectNode answer = held.command(from, name == null ? "" : name, params == null ? null : params.get("arguments"));
        if ("run".equals(name) && answer.path("ok").asBoolean()) {
            PrincipalSession session = sessionOf(params);
            startOrResumeTheRunOf(session);
            tellProjectChanged();
            if (session != null) {
                // 1.5 C2b: the command starts a turn by itself, as switching autonomy on does; it is the engine's own turn, so it never pauses the run
                startATurnByItself(session);
            }
        }
        if ("give_order".equals(name) && answer.path("ok").asBoolean()) {
            // 28i R1.1 E6: an idle chat is handed the order at once; a chat in a turn gets it at that turn's end, and with no chat open it waits
            // 28i R1.2-4: a command that names no session is for the chat of the connection, as the page's click names none
            PrincipalSession session = sessionOf(params);
            if (session == null) {
                session = chatOfTheConnection();
            }
            if (session != null) {
                handOnAnOrderByItself(session);
            }
        }
        return JsonRpcMessage.successResponse(id, answer);
    }

    /**
     * Gives the chat the run his command {@code run} asks for, after the record accepted it: a chat with no run gets a new one, a chat whose run is
     * paused has the pause ended on that same run, and a run that is going is left as it is. A command that named no chat of this connection
     * starts nothing.
     */
    private void startOrResumeTheRunOf(PrincipalSession session) {
        if (session == null) {
            return;
        }
        if (session.run() == null) {
            session.startRun();
        } else {
            session.run().resume();
        }
    }
}
