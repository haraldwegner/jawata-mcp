package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, step 1.5 (c), C1a: the chat's select option {@code mode} (team or single) is offered beside {@code autonomy}, is set only from
 * the person's channel, holds the session's {@link Mode}, keeps the autonomy flag in step until the flag is removed, and starts no turn.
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
        final List<Boolean> told = new CopyOnWriteArrayList<>();

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            chunks.accept("ok");
        }

        @Override
        public void autonomyChanged(boolean on) {
            told.add(on);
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
            StepLedger oneStepOpen = who -> List.of(new StepLedger.Pending("plan-mode", 0, "compile_workspace"));
            server = new AcpServer(brain, List::of, message -> sent.add(JSON.valueToTree(message)),
                new TurnBoundary(oneStepOpen, new AttemptLedger()), AgentRecorder.off(), null);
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
    @DisplayName("setting mode to team from the person: the mode is team, the flag is on, the brain is told on, no turn starts")
    void teamFromThePersonKeepsTheFlagInStepAndStartsNoTurn() {
        Connection connection = new Connection();

        JsonNode answer = connection.setOption("mode", "team", Channel.HOST);
        pause(400);

        assertAll(
            () -> assertFalse(answer.has("error"), "refused: " + answer),
            () -> assertEquals(Mode.TEAM, connection.principal().mode()),
            () -> assertTrue(connection.principal().autonomy(), "the autonomy flag was not kept in step"),
            () -> assertEquals(List.of(true), connection.brain.told),
            () -> assertEquals(List.of(), connection.brain.prompts, "a turn was started by the switch"),
            () -> assertEquals("team", optionOf(answer, "mode").path("currentValue").asText()));
    }

    @Test
    @DisplayName("setting mode back to single: the mode is single, the flag is off, the brain is told off")
    void singleFromThePersonEndsTheFlagAndTellsTheBrain() {
        Connection connection = new Connection();
        connection.setOption("mode", "team", Channel.HOST);

        JsonNode answer = connection.setOption("mode", "single", Channel.HOST);
        pause(200);

        assertAll(
            () -> assertFalse(answer.has("error"), "refused: " + answer),
            () -> assertEquals(Mode.SINGLE, connection.principal().mode()),
            () -> assertFalse(connection.principal().autonomy(), "the autonomy flag was left on"),
            () -> assertEquals(List.of(true, false), connection.brain.told),
            () -> assertEquals(List.of(), connection.brain.prompts),
            () -> assertEquals("single", optionOf(answer, "mode").path("currentValue").asText()));
    }

    @Test
    @DisplayName("a hired agent's channel cannot set mode: it is refused and the mode, the flag and the told list stay")
    void aBrainChannelCannotSetTheMode() {
        Connection connection = new Connection();
        connection.setOption("mode", "team", Channel.HOST);

        JsonNode refused = connection.setOption("mode", "single", Channel.BRAIN);

        assertAll(
            () -> assertTrue(refused.has("error"), "a hired agent changed the mode: " + refused),
            () -> assertEquals(Mode.TEAM, connection.principal().mode()),
            () -> assertTrue(connection.principal().autonomy()),
            () -> assertEquals(List.of(true), connection.brain.told));
    }

    @Test
    @DisplayName("a hired agent's channel cannot switch a session in single to team either")
    void aBrainChannelCannotSwitchToTeam() {
        Connection connection = new Connection();

        JsonNode refused = connection.setOption("mode", "team", Channel.BRAIN);

        assertAll(
            () -> assertTrue(refused.has("error"), "a hired agent changed the mode: " + refused),
            () -> assertEquals(Mode.SINGLE, connection.principal().mode()),
            () -> assertFalse(connection.principal().autonomy()),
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
            () -> assertTrue(connection.principal().autonomy()),
            () -> assertEquals(3, connection.brain.prompts.size(), "each typed message is one turn: " + connection.brain.prompts));
    }

    @Test
    @DisplayName("switching the option autonomy on sets the mode to team and switching it off sets single")
    void theAutonomyOptionKeepsTheModeInStep() {
        Connection connection = new Connection();

        JsonNode on = connection.setOption("autonomy", "on", Channel.HOST);
        Mode afterOn = connection.principal().mode();
        pause(400);
        JsonNode off = connection.setOption("autonomy", "off", Channel.HOST);
        Mode afterOff = connection.principal().mode();

        assertAll(
            () -> assertFalse(on.has("error"), "refused: " + on),
            () -> assertEquals(Mode.TEAM, afterOn),
            () -> assertEquals("team", optionOf(on, "mode").path("currentValue").asText()),
            () -> assertFalse(off.has("error"), "refused: " + off),
            () -> assertEquals(Mode.SINGLE, afterOff),
            () -> assertEquals("single", optionOf(off, "mode").path("currentValue").asText()));
    }

    @Test
    @DisplayName("the mode entry of the option list has the same keys as the autonomy entry, and so have their values")
    void theModeEntryHasTheShapeOfTheAutonomyEntry() {
        Connection connection = new Connection();

        JsonNode mode = optionOf(connection.created, "mode");
        JsonNode autonomy = optionOf(connection.created, "autonomy");

        assertNotNull(mode, "the option list has no mode: " + connection.created);
        assertNotNull(autonomy, "CONTROL: the option list lost autonomy: " + connection.created);
        assertAll(
            () -> assertEquals(keysOf(autonomy), keysOf(mode)),
            () -> assertEquals(keysOf(autonomy.path("options").get(0)), keysOf(mode.path("options").get(0))));
    }
}
