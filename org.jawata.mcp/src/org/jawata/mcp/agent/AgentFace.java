package org.jawata.mcp.agent;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.RoutedFace;
import org.jawata.mcp.execution.AcpBrainSession.Model;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.ScheduledHires;
import org.jawata.mcp.execution.SeatPrompts;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.protocol.MessageRoute;
import org.jawata.spi.host.EngineSettings;

import com.sun.net.httpserver.HttpHandler;

/**
 * jawata as an ACP agent (Sprint 28h, D1, D3): a second face of the engine beside MCP, plugged in through the engine's face slot and
 * registered as an OSGi service so the engine's whiteboard attaches it after the engine starts. It uses only what the face contract
 * allows (contract section 8) and touches no host, no provider and no Java model.
 *
 * <p>Each host connection gets its own {@link AcpServer}; the face holds the engine they all stand on.</p>
 */
public final class AgentFace implements RoutedFace {

    static final String NAME = "agent";

    /** The route the agent answers on; the host program's {@code --acp} posts to it and streams from {@code /acp/events}. */
    static final String PATH = "/acp";

    private static final long KEEPALIVE_SECONDS = 15;

    /** The engine setting naming the folder of the skills a person starts by typing their word (D53 (d)). */
    static final String SKILLS_SETTING = "jawata.agent.skillsDir";

    /** What a prompt is answered with until a brain is attached to the agent (plan S7a); it says so rather than staying silent. */
    static final String NO_BRAIN = "jawata's agent has no brain attached yet.";

    private final Supplier<List<AdvertisedCommand>> commands;
    private final Supplier<AgentBrain> brains;
    private volatile EngineApi engine;

    /** The face as the framework builds it: it advertises the seats the engine serves, one command each, read when a session opens. */
    public AgentFace() {
        this(null, null);
    }

    /** A face that advertises what {@code commands} supplies at the moment a session opens. */
    public AgentFace(Supplier<List<AdvertisedCommand>> commands) {
        this(commands, null);
    }

    /**
     * The brain a connection that asked for none is answered by (S7a): the principal seat in the brain the host setting names, once the
     * engine is attached, and the no-brain sentence before that or when anything about the brain cannot be set up.
     */
    private AgentBrain principal() {
        EngineApi attached = engine;
        if (attached == null) {
            return (prompt, chunks) -> chunks.accept(NO_BRAIN);
        }
        try {
            return PrincipalBrain.over(attached, java.nio.file.Path.of(System.getProperty("user.dir")));
        } catch (RuntimeException e) {
            return (prompt, chunks) -> chunks.accept(NO_BRAIN);
        }
    }

    /** A face whose every connection is answered by the brain {@code brains} supplies when the connection opens. */
    public AgentFace(Supplier<List<AdvertisedCommand>> commands, Supplier<AgentBrain> brains) {
        this.commands = commands;
        this.brains = brains;
    }

    /**
     * The seats the engine serves, as the commands a host lists (contract E1, group {@code seat}): the seat files of the folder the engine
     * setting {@link ScheduledHires#SEATS_SETTING} names, read when a session opens, each under the word a person types for it and with its
     * one-line purpose. No folder set, or no engine settings, advertises none.
     */
    private static List<AdvertisedCommand> servedSeats(EngineApi attached) {
        EngineSettings settings = attached.settings();
        if (settings == null) {
            return List.of();
        }
        List<AdvertisedCommand> served = new java.util.ArrayList<>();
        promptsIn(settings, ScheduledHires.SEATS_SETTING).typedByAPerson().forEach(seat -> served.add(new AdvertisedCommand(seat.name(), seat.description(), "seat")));
        promptsIn(settings, SKILLS_SETTING).typedByAPerson().forEach(skill -> served.add(new AdvertisedCommand(skill.name(), skill.description(), "skill")));
        return served;
    }

    private static SeatPrompts promptsIn(EngineSettings settings, String folderSetting) {
        return new SeatPrompts(() -> settings.get(folderSetting).filter(folder -> !folder.isBlank()).map(java.nio.file.Path::of));
    }

    /** The text a seat's or a skill's word stands for, when a person types it (D53 (d)). */
    private static java.util.Optional<String> commandText(EngineApi attached, String name) {
        EngineSettings settings = attached.settings();
        if (settings == null) {
            return java.util.Optional.empty();
        }
        return promptsIn(settings, ScheduledHires.SEATS_SETTING).text(name).or(() -> promptsIn(settings, SKILLS_SETTING).text(name));
    }

    @Override
    public String path() {
        return PATH;
    }

    @Override
    public HttpHandler handler() {
        return route(brains != null ? brains : this::principal, brains != null ? brains : this::sideBrain, KEEPALIVE_SECONDS);
    }

    /** The brain a side thread is answered by (D53 (b)): the one the side setting names, and the principal's where it names none. */
    private AgentBrain sideBrain() {
        EngineApi attached = engine;
        if (attached == null) {
            return (prompt, chunks) -> chunks.accept(NO_BRAIN);
        }
        try {
            return PrincipalBrain.forSide(attached, java.nio.file.Path.of(System.getProperty("user.dir")));
        } catch (RuntimeException e) {
            return (prompt, chunks) -> chunks.accept(NO_BRAIN);
        }
    }

    /** The brain a consult is answered by (28h-bugfixes 1a M7): the consultant's own program and model, reading only. */
    private AgentBrain consultBrain() {
        EngineApi attached = engine;
        if (attached == null) {
            return (prompt, chunks) -> chunks.accept(NO_BRAIN);
        }
        try {
            return PrincipalBrain.forConsult(attached, java.nio.file.Path.of(System.getProperty("user.dir")));
        } catch (RuntimeException e) {
            return (prompt, chunks) -> chunks.accept(NO_BRAIN);
        }
    }

    /** The agent's door on the listener: a connection per host program, each answered by a server over the brain {@code brains} supplies. */
    MessageRoute route(Supplier<AgentBrain> brains, long keepaliveSeconds) {
        return route(brains, brains, keepaliveSeconds);
    }

    private MessageRoute route(Supplier<AgentBrain> brains, Supplier<AgentBrain> sideBrains, long keepaliveSeconds) {
        return new MessageRoute(PATH, out -> {
            AcpServer server = open(brains.get(), out, sideBrains);
            CompletionDoor.shared().chatOpened();
            return new MessageRoute.Session() {
                @Override
                public void receive(JsonRpcMessage message) {
                    server.receive(message);
                }

                @Override
                public void closed() {
                    server.closed();
                    CompletionDoor.shared().chatClosed();
                }

                @Override
                public boolean worksBeside(JsonRpcMessage message) {
                    return server.worksBeside(message);
                }
            };
        }, AgentFace::runsAtOnce, keepaliveSeconds);
    }

    /**
     * What must act while a prompt is running, because queued behind it the message would arrive after the turn it was for: the person's
     * switch and cancel, the Agent Control panel's stop, brain pick, transcript and brains list (a hire runs INSIDE the principal's prompt, so a
     * stop queued behind the prompt would act only when the hire it was meant to end had ended), and the host's answer to a question the agent
     * asked, which has no method at all.
     */
    static boolean runsAtOnce(String method) {
        if (method == null) {
            return true;
        }
        return switch (method) {
            case "session/set_config_option", "session/cancel", "_jawata/hire/stop", "_jawata/hire/stopAll", "_jawata/hire/brain", "_jawata/hire/transcript", "_jawata/hire/figures", "_jawata/hire/team", "_jawata/brains", "_jawata/complete" -> true;
            default -> false;
        };
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void attach(EngineApi api) {
        this.engine = api;
    }

    @Override
    public void detach() {
        this.engine = null;
    }

    /**
     * Opens one ACP connection: messages from the host go to the returned server, whose messages come back through {@code out}.
     *
     * @param sideBrains supplies a fresh brain for each side thread the host opens (S9); {@code null} answers a side thread with {@code brain}
     * @throws IllegalStateException when the engine has not attached the face, or has detached it
     */
    public AcpServer open(AgentBrain brain, Consumer<JsonRpcMessage> out, Supplier<AgentBrain> sideBrains) {
        EngineApi attached = engine;
        if (attached == null) {
            throw new IllegalStateException("the agent face is not attached to an engine");
        }
        TurnBoundary boundary = new TurnBoundary(new ToolStepLedger(attached.tools(), brain.toolSessionKey()), new AttemptLedger(),
            session -> ownHireRuns(brain.toolSessionKey(), session),
            session -> org.jawata.mcp.execution.HireRegistry.shared().failedManager(session.id()),
            // 28i 1.5 (b2): a turn is resumed only while the project record, the one the server's project routes read, says the run goes on
            attached::projectRecord);
        String recording = attached.settings() == null ? null : attached.settings().get(AgentRecorder.SETTING).orElse(null);
        AgentRecorder recorder = new AgentRecorder(attached.tools(), AgentRecorder.Depth.of(recording));
        Supplier<List<AdvertisedCommand>> advertised = commands != null ? commands : () -> servedSeats(attached);
        // 28i 3.1b: one opened connection is one start of a host session, and the completion door reads his words and the project names afresh then
        CompletionDoor.shared().connectionOpened();
        AcpServer server = new AcpServer(brain, advertised, out, boundary, recorder, sideBrains);
        if (attached.settings() != null) {
            attached.settings().get("jawata.agent.historyPage").flatMap(AgentFace::positive).ifPresent(server::pageOf);
        }
        server.offerBrains(() -> attached.settings() == null ? "" : attached.settings().get(Hirer.BRAINS_SETTING).orElse(""));
        server.offerSeatBrains(() -> attached.settings() == null ? "" : attached.settings().get(org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name()).orElse(""));
        // 28hb-135: which seats of the working chain cannot be hired, read from the same seats door a hire uses
        server.offerChainReadiness(() -> attached.settings() == null ? java.util.Map.of()
            : org.jawata.mcp.execution.SeatSettingsService.sealed(attached.settings(), attached.tools()).chainReadiness());
        server.offerModels(offeredBrain -> attached.settings() == null ? java.util.List.of()
            : org.jawata.mcp.execution.SeatSettingsService.sealed(attached.settings(), attached.tools()).conversationModels(offeredBrain));
        server.offerModelChoices(brainName -> modelsOfferedBy(attached, brainName));
        server.offerCommandTexts(name -> commandText(attached, name));
        server.offerConsultBrains(this::consultBrain);
        // C1b-2 audit: a pick in the consult's panel is held to the consult's own rule, another company's agent than main's
        server.offerConsultRule(PrincipalBrain.consultRule(attached));
        // 28i 1.4c-2: the page of the sprints reads the engine's project record through the server's three routes; an API with none gives null
        server.offerProjectRecord(attached::projectRecord);
        // 28hb-292 (step E2): a chat declares the editor window it was opened from, and the engine allows that window and what its engine publishes
        server.offerSessionWindows(SessionWindows.over(attached));
        return server;
    }

    /**
     * Whether a hire of this session's own runs now. A hire the brain starts is first recorded under the brain's tool-session key and only later
     * bound to the chat session id, so both are asked.
     *
     * @param brainKey the key the brain's own tool calls carry, when it has one
     * @param session  the chat session
     * @return true when a hire runs under the session id or under the brain's key
     */
    static boolean ownHireRuns(java.util.Optional<String> brainKey, PrincipalSession session) {
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        return !hires.runningNamesFor(session.id()).isEmpty()
            || brainKey.map(key -> !hires.runningNamesFor(key).isEmpty()).orElse(false);
    }

    static List<Model> modelsOfferedBy(EngineApi attached, String brainName) {
        return attached.settings() == null ? java.util.List.of()
            : org.jawata.mcp.execution.AcpBrainSession.modelsOfferedIn(attached.settings().get(Hirer.BRAINS_SETTING).orElse(""), brainName);
    }

    /** A setting's text as a whole number above zero; empty for anything else, which leaves the default. */
    static java.util.Optional<Integer> positive(String text) {
        try {
            int number = Integer.parseInt(text.strip());
            return number > 0 ? java.util.Optional.of(number) : java.util.Optional.empty();
        } catch (NumberFormatException notANumber) {
            return java.util.Optional.empty();
        }
    }
}
