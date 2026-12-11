package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, step 1.5 (c), C1a: the chat's select option {@code mode} (team or single) is set only from the person's channel, holds the
 * session's {@link Mode}, keeps the autonomy flag in step until the flag is removed, and starts no turn; since 1.5 (d), D1b-2c, the option
 * {@code autonomy} is no longer offered and a request for it is an unknown option.
 *
 * <p>The server is built through its six-argument constructor over a recording brain and a step ledger that always has one step open, so a
 * switch that started a turn by itself would show as a prompt to the brain.</p>
 */
class AcpServerModeOptionTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<Connection> opened = new ArrayList<>();

    @AfterEach
    void closeTheServers() {
        opened.forEach(connection -> connection.server.closed());
    }

    /** What answers: it records each prompt and each time it was told the grant changed. */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();
        final List<Mode> told = new CopyOnWriteArrayList<>();
        /** The line told beside each told Mode, in the same order (D2a-2): the recording is by Mode and by line now. */
        final List<String> toldLines = new CopyOnWriteArrayList<>();

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            chunks.accept("ok");
        }

        @Override
        public void autonomyChanged(Mode mode, String line) {
            told.add(mode);
            toldLines.add(line);
        }
    }

    /** One connection: the server over a brain and a ledger with one open step, what it sent, and the messages to it. */
    private final class Connection {
        final List<JsonNode> sent = new CopyOnWriteArrayList<>();
        final Brain brain = new Brain();
        final AcpServer server;
        final String session;
        final JsonNode created;
        private final AtomicInteger ids = new AtomicInteger(100);

        Connection() {
            this(null);
        }

        /** A connection that holds the project record of {@code scratch}: a marked stage with work, offered to the server and to its boundary. */
        Connection(Path scratch) {
            StepLedger oneStepOpen = who -> List.of(new StepLedger.Pending("plan-mode", 0, "compile_workspace"));
            if (scratch == null) {
                server = new AcpServer(brain, List::of, message -> sent.add(JSON.valueToTree(message)),
                    new TurnBoundary(oneStepOpen, new AttemptLedger()), AgentRecorder.off(), null);
            } else {
                Supplier<ProjectRecord> supplier = ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
                server = new AcpServer(brain, List::of, message -> sent.add(JSON.valueToTree(message)),
                    new TurnBoundary(oneStepOpen, new AttemptLedger(), s -> false, s -> Optional.empty(), supplier), AgentRecorder.off(), null);
                ServerRunFixture.offer(server, supplier);
            }
            opened.add(this);
            created = send("session/new", JSON.createObjectNode().put("cwd", "/workspace"), Channel.HOST);
            session = created.path("result").path("sessionId").asText();
            assertFalse(session.isEmpty(), "CONTROL: no session was opened: " + created);
            // Opening a session tells the brain the grant it starts with; only what is told after that is a change.
            brain.told.clear();
        }

        JsonNode send(String method, ObjectNode params, Channel from) {
            int id = ids.incrementAndGet();
            server.receive(JsonRpcMessage.request(id, method, params), from);
            for (JsonNode message : sent) {
                if (message.path("id").asInt(-1) == id && (message.has("result") || message.has("error"))) {
                    return message;
                }
            }
            throw new AssertionError("no answer to " + method + " was sent");
        }

        JsonNode setOption(String configId, String value, Channel from) {
            return send("session/set_config_option",
                JSON.createObjectNode().put("sessionId", session).put("configId", configId).put("value", value), from);
        }

        void typeIn(String text) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            send("session/prompt", params, Channel.HOST);
        }

        PrincipalSession principal() {
            return server.sessionById(session);
        }
    }

    /** The option with {@code id} among the options an answer carries, or null. */
    private static JsonNode optionOf(JsonNode answer, String id) {
        for (JsonNode option : answer.path("result").path("configOptions")) {
            if (id.equals(option.path("id").asText())) {
                return option;
            }
        }
        return null;
    }

    private static List<String> valuesOf(JsonNode option) {
        List<String> values = new ArrayList<>();
        option.path("options").forEach(value -> values.add(value.path("value").asText()));
        return values;
    }

    private static List<String> keysOf(JsonNode node) {
        List<String> keys = new ArrayList<>();
        node.fieldNames().forEachRemaining(keys::add);
        return new ArrayList<>(new TreeSet<>(keys));
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @DisplayName("the option list of a new session offers mode as a select of team and single, reading single")
    void aNewSessionOffersModeReadingSingle() {
        Connection connection = new Connection();

        JsonNode mode = optionOf(connection.created, "mode");

        assertNotNull(mode, "the option list has no mode: " + connection.created);
        assertAll(
            () -> assertEquals("select", mode.path("type").asText()),
            () -> assertEquals(List.of("team", "single"), valuesOf(mode)),
            () -> assertEquals("single", mode.path("currentValue").asText()),
            () -> assertEquals(Mode.SINGLE, connection.principal().mode()));
    }

    @Test
    @DisplayName("setting mode to team from the person: the mode is team, the brain is told team, no turn starts")
    void teamFromThePersonTellsTheBrainAndStartsNoTurn() {
        Connection connection = new Connection();

        JsonNode answer = connection.setOption("mode", "team", Channel.HOST);
        pause(400);

        assertAll(
            () -> assertFalse(answer.has("error"), "refused: " + answer),
            () -> assertEquals(Mode.TEAM, connection.principal().mode()),
            () -> assertEquals(List.of(Mode.TEAM), connection.brain.told),
            () -> assertEquals(List.of(), connection.brain.prompts, "a turn was started by the switch"),
            () -> assertEquals("team", optionOf(answer, "mode").path("currentValue").asText()));
    }

    @Test
    @DisplayName("setting mode back to single: the mode is single, the brain is told single")
    void singleFromThePersonTellsTheBrain() {
        Connection connection = new Connection();
        connection.setOption("mode", "team", Channel.HOST);

        JsonNode answer = connection.setOption("mode", "single", Channel.HOST);
        pause(200);

        assertAll(
            () -> assertFalse(answer.has("error"), "refused: " + answer),
            () -> assertEquals(Mode.SINGLE, connection.principal().mode()),
            () -> assertEquals(List.of(Mode.TEAM, Mode.SINGLE), connection.brain.told),
            () -> assertEquals(List.of(), connection.brain.prompts),
            () -> assertEquals("single", optionOf(answer, "mode").path("currentValue").asText()));
    }

    @Test
    @DisplayName("a hired agent's channel cannot set mode: it is refused and the mode and the told list stay")
    void aBrainChannelCannotSetTheMode() {
        Connection connection = new Connection();
        connection.setOption("mode", "team", Channel.HOST);

        JsonNode refused = connection.setOption("mode", "single", Channel.BRAIN);

        assertAll(
            () -> assertTrue(refused.has("error"), "a hired agent changed the mode: " + refused),
            () -> assertEquals(Mode.TEAM, connection.principal().mode()),
            () -> assertEquals(List.of(Mode.TEAM), connection.brain.told));
    }

    @Test
    @DisplayName("a hired agent's channel cannot switch a session in single to team either")
    void aBrainChannelCannotSwitchToTeam() {
        Connection connection = new Connection();

        JsonNode refused = connection.setOption("mode", "team", Channel.BRAIN);

        assertAll(
            () -> assertTrue(refused.has("error"), "a hired agent changed the mode: " + refused),
            () -> assertEquals(Mode.SINGLE, connection.principal().mode()),
            () -> assertEquals(List.of(), connection.brain.told));
    }

    @Test
    @DisplayName("the mode holds across three messages the person types")
    void theModeHoldsAcrossThreePrompts() {
        Connection connection = new Connection();
        connection.setOption("mode", "team", Channel.HOST);

        connection.typeIn("first");
        connection.typeIn("second");
        connection.typeIn("third");

        assertAll(
            () -> assertEquals(Mode.TEAM, connection.principal().mode()),
            () -> assertEquals(3, connection.brain.prompts.size(), "each typed message is one turn: " + connection.brain.prompts));
    }

    @Test
    @DisplayName("a session whose mode was set to team directly, then a prompt: the turn start tells the brain team")
    void theTurnStartTellsTheBrainTheModeTeam() {
        Connection connection = new Connection();
        connection.principal().setMode(Channel.HOST, Mode.TEAM);

        connection.typeIn("first");

        assertAll(
            () -> assertEquals(List.of(Mode.TEAM), connection.brain.told));
    }

    @Test
    @DisplayName("the same session after a second prompt: the brain was told team once and is not told again")
    void theBrainIsNotToldTheModeAgainWhenNothingChanged() {
        Connection connection = new Connection();
        connection.principal().setMode(Channel.HOST, Mode.TEAM);

        connection.typeIn("first");
        connection.typeIn("second");

        assertEquals(List.of(Mode.TEAM), connection.brain.told);
    }

    @Test
    @DisplayName("a session left in the default mode single, then a prompt: the brain is told single once")
    void aSessionInTheDefaultModeIsToldSingleOnce() {
        Connection connection = new Connection();

        connection.typeIn("first");

        assertAll(
            () -> assertEquals(Mode.SINGLE, connection.principal().mode()),
            () -> assertEquals(List.of(Mode.SINGLE), connection.brain.told));
    }

    /** Sprint 28i, 1.5 (d), D1b-2c: the option {@code autonomy} is gone, so a request for it is an unknown option and does nothing. */
    private static void assertUnknownAutonomyOption(Connection connection, Channel from) {
        JsonNode answer = connection.setOption("autonomy", "on", from);
        pause(400);

        assertAll(
            () -> assertTrue(answer.has("error"), "the option autonomy was accepted: " + answer),
            () -> assertEquals(-32602, answer.path("error").path("code").asInt()),
            () -> assertEquals("Unknown config option: autonomy", answer.path("error").path("message").asText()),
            () -> assertEquals(Mode.SINGLE, connection.principal().mode(), "the request changed the mode"),
            () -> assertEquals(List.of(), connection.brain.told, "the request told the brain"),
            () -> assertEquals(List.of(), connection.brain.prompts, "the request started a turn"));
    }

    @Test
    @DisplayName("a set_config_option for autonomy from the host is answered Unknown config option: autonomy, leaves the mode and starts no turn")
    void autonomyFromTheHostIsAnUnknownOption() {
        assertUnknownAutonomyOption(new Connection(), Channel.HOST);
    }

    @Test
    @DisplayName("a set_config_option for autonomy from a hired agent's channel is answered Unknown config option: autonomy, leaves the mode and starts no turn")
    void autonomyFromAHiredAgentIsAnUnknownOption() {
        assertUnknownAutonomyOption(new Connection(), Channel.BRAIN);
    }

    @Test
    @DisplayName("the option list of session/new and of an answer holds mode and no entry whose id is autonomy")
    void theOptionListHoldsModeAndNoAutonomy() {
        Connection connection = new Connection();

        JsonNode answer = connection.setOption("mode", "team", Channel.HOST);

        assertAll(
            () -> assertNotNull(optionOf(connection.created, "mode"), "session/new offers no mode: " + connection.created),
            () -> assertTrue(optionOf(connection.created, "autonomy") == null, "session/new still offers autonomy: " + connection.created),
            () -> assertNotNull(optionOf(answer, "mode"), "the answer offers no mode: " + answer),
            () -> assertTrue(optionOf(answer, "autonomy") == null, "the answer still offers autonomy: " + answer));
    }

    @Test
    @DisplayName("PIN, green before the change: the description of the option mode says only the person changes it and the messages he types do not")
    void theDescriptionOfModeSaysWhoChangesIt() {
        Connection connection = new Connection();

        String description = optionOf(connection.created, "mode").path("description").asText();

        assertAll(
            () -> assertTrue(description.contains("Only you change it"), description),
            () -> assertTrue(description.contains("Messages you type do not change it"), description));
    }

    @Test
    @DisplayName("the mode entry of the option list has the keys id, name, description, type, currentValue and options, and each value has name and value")
    void theModeEntryHasItsKeys() {
        Connection connection = new Connection();

        JsonNode mode = optionOf(connection.created, "mode");

        assertNotNull(mode, "the option list has no mode: " + connection.created);
        assertAll(
            () -> assertEquals(List.of("currentValue", "description", "id", "name", "options", "type"), keysOf(mode)),
            () -> assertEquals(List.of("name", "value"), keysOf(mode.path("options").get(0))),
            () -> assertEquals(List.of("name", "value"), keysOf(mode.path("options").get(1))));
    }

    /** Waits until {@code condition} holds, at most ten seconds, then lets the turn that is still running settle. */
    private static void waitFor(BooleanSupplier condition) {
        long end = System.currentTimeMillis() + 10_000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            pause(20);
        }
        pause(400);
    }

    @Test
    @DisplayName("D2a-2: the mode option set to team on a session with no run tells the brain TEAM and the line Team, no run")
    void teamWithNoRunTellsTheBrainTheLineTeamNoRun() {
        Connection connection = new Connection();

        connection.setOption("mode", "team", Channel.HOST);

        assertAll(
            () -> assertEquals(List.of(Mode.TEAM), connection.brain.told),
            () -> assertEquals(List.of("Team, no run"), connection.brain.toldLines));
    }

    @Test
    @DisplayName("D2a-2: with a run on a marked stage with work, the first turn start after the run command tells Run: stage 1 of 1, Team")
    void theRunCommandTellsTheActiveLineAtTheFirstTurnStart(@TempDir Path scratch) {
        Connection connection = new Connection(scratch);
        connection.setOption("mode", "team", Channel.HOST);

        ServerRunFixture.runCommandOn(connection.server, connection.session);
        waitFor(() -> connection.brain.toldLines.size() >= 2);

        assertEquals(List.of("Team, no run", "Run: stage 1 of 1, Team"), connection.brain.toldLines,
            "the fixture's one marked stage is stage 1 of 1");
    }

    @Test
    @DisplayName("D2a-2: the person's message in Single pauses the run and the next turn start tells the paused line; go on tells the active line again")
    void thePauseAndGoOnChangeTheLineBetweenTurns(@TempDir Path scratch) {
        Connection connection = new Connection(scratch);
        connection.setOption("mode", "team", Channel.HOST);
        ServerRunFixture.runCommandOn(connection.server, connection.session);
        waitFor(() -> connection.brain.toldLines.size() >= 2);
        connection.setOption("mode", "single", Channel.HOST);
        assertEquals("Run: stage 1 of 1, Single", connection.brain.toldLines.get(connection.brain.toldLines.size() - 1),
            "CONTROL: the switch to single did not tell the run's line");
        int toldBefore = connection.brain.toldLines.size();

        connection.typeIn("hello");
        assertEquals(toldBefore, connection.brain.toldLines.size(),
            "the first message changed no line at its start: the run was not yet paused, so the brain is not told again");
        assertTrue(connection.principal().run().paused(), "CONTROL: the message did not pause the run");

        connection.typeIn("again");
        assertEquals("Run: stage 1 of 1, Single, paused, waits for Run or go on",
            connection.brain.toldLines.get(connection.brain.toldLines.size() - 1), "the paused line was not told at the next turn start");
        assertEquals(toldBefore + 1, connection.brain.toldLines.size());

        connection.typeIn("go on");
        assertEquals("Run: stage 1 of 1, Single", connection.brain.toldLines.get(connection.brain.toldLines.size() - 1),
            "go on did not tell the active line again");
        assertEquals(toldBefore + 2, connection.brain.toldLines.size());
    }

    @Test
    @DisplayName("D2a-2: two turns with an unchanged line tell the brain once, not twice")
    void twoTurnsWithAnUnchangedLineTellTheBrainOnce(@TempDir Path scratch) {
        Connection connection = new Connection(scratch);
        connection.setOption("mode", "team", Channel.HOST);
        ServerRunFixture.runCommandOn(connection.server, connection.session);
        waitFor(() -> connection.brain.toldLines.size() >= 2);
        int toldBefore = connection.brain.toldLines.size();

        connection.typeIn("first");
        connection.typeIn("second");

        assertEquals(toldBefore, connection.brain.toldLines.size(), "an unchanged line was told again: " + connection.brain.toldLines);
    }
}
