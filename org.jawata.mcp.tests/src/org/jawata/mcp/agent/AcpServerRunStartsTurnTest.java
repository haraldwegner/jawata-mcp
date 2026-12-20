package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jawata.mcp.execution.HireNames;
import org.jawata.mcp.execution.HireRegistry;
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
 * Sprint 28i, step 1.5 part c-3 (C2b), D3 "Starting": after the person's command {@code run} the record accepted, a turn starts by itself, with no
 * message of the person's, the way switching autonomy on starts one: the brain is told to take the next open step. It is the engine's own turn, so
 * in Single it does not pause the run (only a later message of the person does, after the answer). When no step is open, no plan is known or a hire
 * is working on the open step, the chat is told so, no turn starts and the run stays. A command the record refused starts nothing, and a command
 * for one chat starts nothing in another. The arrangement of a run that must start no turn is {@link ServerRunFixture#runOn}; the command is sent by
 * {@link ServerRunFixture#runCommandOn}.
 */
class AcpServerRunStartsTurnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<AcpServer> opened = new ArrayList<>();

    @AfterEach
    void closeTheServers() {
        opened.forEach(AcpServer::closed);
    }

    /** What answers: it records each prompt it was given. */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            if (prompts.size() > 40) {
                throw new AssertionError("the loop did not stop: the brain has been prompted " + prompts.size() + " times");
            }
            chunks.accept("ok");
        }
    }

    /** The steps waiting for their gate, as the test sets them. */
    private static final class Plan implements StepLedger {
        volatile List<Pending> open = List.of(new Pending("plan-c2b", 0, "compile_workspace"));
        volatile boolean known = true;

        @Override
        public List<Pending> pending(PrincipalSession session) {
            return open;
        }

        @Override
        public boolean planKnown(PrincipalSession session) {
            return known;
        }
    }

    /** One connection: the server over a record with a marked stage that has work, what it sent, and the person's messages to it. */
    private final class Wire {
        final List<JsonNode> said = new CopyOnWriteArrayList<>();
        final Brain brain = new Brain();
        final Plan plan = new Plan();
        final AcpServer server;
        /** A boundary of the make the server holds, not yet used: it writes the report a chat's turn ends with, as the server stores it for the next prompt. */
        final Supplier<TurnBoundary> boundaryOfThisMake;
        private int ids = 100;

        Wire(Path scratch) {
            ProjectRecord record = ResumableRunFixture.markedStageWithWork(scratch);
            Supplier<ProjectRecord> supplier = ResumableRunFixture.supplying(record);
            boundaryOfThisMake = () -> new TurnBoundary(plan, new AttemptLedger(), s -> false, s -> Optional.empty(), supplier);
            server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), boundaryOfThisMake.get(), AgentRecorder.off(), null);
            opened.add(server);
            ServerRunFixture.offer(server, supplier);
        }

        /**
         * The report the boundary writes for {@code chat} as the chat stands now, from a boundary of the same make that has not reported yet: since
         * fix-turnline (a) the server keeps it as the note that main's next prompt in the chat starts with, and never sends it to the person.
         */
        String reportNow(String chat) {
            TurnBoundary reference = boundaryOfThisMake.get();
            PrincipalSession held = session(chat);
            for (int tries = 0; tries < 6; tries++) {
                TurnBoundary.Verdict verdict = reference.atTurnEnd(held);
                if (verdict.kind() == TurnBoundary.Kind.REPORT) {
                    return verdict.text();
                }
            }
            throw new AssertionError("CONTROL: the boundary wrote no report for the chat as it stands");
        }

        String chat() {
            int id = ++ids;
            server.receive(JsonRpcMessage.request(id, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            return answerTo(id).path("result").path("sessionId").asText();
        }

        PrincipalSession session(String chat) {
            return server.sessionById(chat);
        }

        /** The person types a message in the chat (the host's channel) and the answer to it. */
        JsonNode type(String chat, String text) {
            int id = ++ids;
            ObjectNode params = JSON.createObjectNode().put("sessionId", chat);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            server.receive(JsonRpcMessage.request(id, "session/prompt", params), Channel.HOST);
            return answerTo(id);
        }

        /** The command {@code run} for the chat, sent on {@code channel}, and the record's answer. */
        JsonNode runFrom(String chat, Channel channel) {
            int id = ++ids;
            server.receive(JsonRpcMessage.request(id, "_jawata/project/command", JSON.createObjectNode().put("name", "run").put("sessionId", chat)), channel);
            return answerTo(id).path("result");
        }

        boolean told(String fragment) {
            return said.stream().anyMatch(message -> message.toString().contains(fragment));
        }

        boolean toldIn(String chat, String fragment) {
            return said.stream().anyMatch(message -> chat.equals(message.path("params").path("sessionId").asText())
                && message.toString().contains(fragment));
        }

        boolean waitFor(BooleanSupplier condition, long millis) {
            long end = System.currentTimeMillis() + millis;
            while (System.currentTimeMillis() < end) {
                if (condition.getAsBoolean()) {
                    return true;
                }
                pause(25);
            }
            return condition.getAsBoolean();
        }

        /** The names of the next {@code count} hires of {@code chat}, each begun and ended before the next. */
        List<String> hire(String chat, int count) {
            List<String> names = new ArrayList<>();
            for (int hire = 0; hire < count; hire++) {
                try (HireRegistry.Registration registered = HireRegistry.shared().begin("pm", "run names brief " + chat + " " + names.size(),
                    "", chat, Optional.empty())) {
                    names.add(registered.name());
                }
            }
            return names;
        }

        private JsonNode answerTo(int id) {
            return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow();
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<String> sequenceOf(String chat, int count) {
        HireNames fresh = new HireNames();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            names.add(fresh.assign(chat));
        }
        return names;
    }

    @Test
    @DisplayName("1: the command run with an open step starts a turn with no message of the person's; the brain is asked for the next open step under the run's header")
    void theRunCommandStartsATurnWithNoMessage(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chat();

        ServerRunFixture.runCommandOn(wire.server, chat);

        assertTrue(wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 5_000), "the command run started no turn");
        String first = wire.brain.prompts.get(0);
        assertAll(
            () -> assertTrue(first.startsWith("[jawata] run: started"), "the prompt does not carry the run's header: " + first),
            () -> assertFalse(first.contains("autonomy"), "the run's prompt names autonomy: " + first),
            () -> assertTrue(first.contains("Take the next open step of the sprint plan: step 0 of plan plan-c2b"), "the prompt does not ask for the next open step: " + first),
            () -> assertTrue(first.contains("compile_workspace"), "the prompt does not name the gate: " + first),
            () -> assertNotNull(wire.session(chat).run(), "the chat holds no run"));
    }

    @Test
    @DisplayName("2: no step open: the chat is told so, no turn starts and the run stays")
    void noStepOpenTellsTheChatAndStartsNoTurn(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        wire.plan.open = List.of();
        String chat = wire.chat();

        ServerRunFixture.runCommandOn(wire.server, chat);

        assertTrue(wire.waitFor(() -> wire.told("The run is on, but no step is open"), 5_000), "the chat was not told that no step is open");
        pause(300);
        assertAll(
            () -> assertEquals(List.of(), wire.brain.prompts, "a turn started with no step open"),
            () -> assertNotNull(wire.session(chat).run(), "the run did not stay"),
            () -> assertFalse(wire.session(chat).run().paused(), "the run was paused"));
    }

    @Test
    @DisplayName("3: no plan known: the chat is told so, no turn starts and the run stays")
    void noPlanTellsTheChatAndStartsNoTurn(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        wire.plan.open = List.of();
        wire.plan.known = false;
        String chat = wire.chat();

        ServerRunFixture.runCommandOn(wire.server, chat);

        assertTrue(wire.waitFor(() -> wire.told("The run is on, but no plan is entered"), 5_000), "the chat was not told that no plan is entered");
        pause(300);
        assertAll(
            () -> assertEquals(List.of(), wire.brain.prompts, "a turn started with no plan"),
            () -> assertNotNull(wire.session(chat).run(), "the run did not stay"),
            () -> assertFalse(wire.session(chat).run().paused(), "the run was paused"));
    }

    @Test
    @DisplayName("4: the only open step has a hire working on it: the chat is told it is waiting for the hire, no turn starts and the run stays")
    void aHireWorkingOnTheStepIsWaitedFor(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        wire.plan.open = List.of(new StepLedger.Pending("plan-c2b-working", 0, "compile_workspace", true));
        String chat = wire.chat();

        ServerRunFixture.runCommandOn(wire.server, chat);

        assertTrue(wire.waitFor(() -> wire.told("The run is on: waiting for"), 5_000), "the chat was not told it waits for the hire");
        pause(300);
        assertAll(
            () -> assertTrue(wire.told("plan-c2b-working"), "the chat was not told which step it waits for"),
            () -> assertEquals(List.of(), wire.brain.prompts, "a turn started while a hire works on the step"),
            () -> assertNotNull(wire.session(chat).run(), "the run did not stay"),
            () -> assertFalse(wire.session(chat).run().paused(), "the run was paused"));
    }

    @Test
    @DisplayName("5: in Single the turn the run starts does not pause the run and the loop goes on; a later message of the person then pauses it after the answer")
    void inSingleTheRunsTurnDoesNotPauseButALaterMessageDoes(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chat();

        ServerRunFixture.runCommandOn(wire.server, chat);

        assertTrue(wire.waitFor(() -> wire.brain.prompts.size() >= 3, 5_000), "the loop did not go on after the run's turn: " + wire.brain.prompts);
        pause(300);
        assertAll(
            () -> assertEquals(org.jawata.mcp.execution.Mode.SINGLE, wire.session(chat).mode(), "CONTROL: the chat is not in Single"),
            () -> assertEquals(3, wire.brain.prompts.size(), "one answer and two resumptions are expected: " + wire.brain.prompts),
            () -> assertFalse(wire.session(chat).run().paused(), "the turn the run started paused the run in Single"));
        String note = wire.reportNow(chat);

        wire.type(chat, "next");

        assertAll(
            () -> assertEquals(4, wire.brain.prompts.size(), "the brain was sent on after the person's message in Single: " + wire.brain.prompts),
            () -> assertEquals(note + "\n\nnext", wire.brain.prompts.get(3), "the message did not reach the brain as the report's note and then the message as typed"),            () -> assertTrue(wire.session(chat).run().paused(), "the person's later message did not pause the run"));
    }

    @Test
    @DisplayName("6: the command run on a paused run clears the pause and starts the turn")
    void runOnAPausedRunClearsThePauseAndStartsTheTurn(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chat();
        ServerRunFixture.runOn(wire.server, chat);
        wire.type(chat, "hello");
        assertTrue(wire.session(chat).run().paused(), "CONTROL: the message did not pause the run");
        assertEquals(List.of("hello"), wire.brain.prompts, "CONTROL: the brain was sent on after the message");
        String note = wire.reportNow(chat);

        ServerRunFixture.runCommandOn(wire.server, chat);

        assertTrue(wire.waitFor(() -> wire.brain.prompts.size() >= 4, 5_000), "the command started no turn on the paused run: " + wire.brain.prompts);
        pause(300);
        assertAll(
            () -> assertFalse(wire.session(chat).run().paused(), "the command did not clear the pause, or the turn paused the run"),
            () -> assertTrue(wire.brain.prompts.get(1).startsWith(note + "\n\n[jawata] run: started"),
                "the turn is not the run's, or does not start with the report's note: " + wire.brain.prompts.get(1)),
            () -> assertEquals(4, wire.brain.prompts.size(), "one answer to hello, then the run's turn and its two resumptions: " + wire.brain.prompts));
    }

    @Test
    @DisplayName("7: a command run from a channel other than the person's is refused: no run and no turn")
    void aRefusedRunStartsNoTurn(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chat();

        JsonNode answer = wire.runFrom(chat, Channel.BRAIN);

        assertFalse(answer.path("ok").asBoolean(true), "CONTROL: the record accepted the command from a hired agent: " + answer);
        pause(500);
        assertAll(
            () -> assertNull(wire.session(chat).run(), "a refused command gave the chat a run"),
            () -> assertEquals(List.of(), wire.brain.prompts, "a refused command started a turn"));
    }

    @Test
    @DisplayName("8: the turn the run starts does not restart the chat's hire names, as no turn of the engine's own does")
    void theRunsTurnDoesNotRestartTheHireNames(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chat();
        List<String> before = wire.hire(chat, 3);

        ServerRunFixture.runCommandOn(wire.server, chat);
        boolean started = wire.waitFor(() -> wire.brain.prompts.size() >= 3, 5_000);
        pause(300);
        List<String> after = wire.hire(chat, 1);

        assertAll(
            () -> assertTrue(started, "CONTROL: the command started no turn"),
            () -> assertEquals(sequenceOf(chat, 3), before, "CONTROL: the first three hires do not follow the chat's sequence"),
            () -> assertEquals(sequenceOf(chat, 4).get(3), after.get(0), "the run's turn restarted the names: " + before + " then " + after));
    }

    @Test
    @DisplayName("9: the command run for one chat starts no turn in another chat")
    void aRunForOneChatStartsNoTurnInAnother(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chat();
        String other = wire.chat();

        ServerRunFixture.runCommandOn(wire.server, chat);

        assertTrue(wire.waitFor(() -> wire.brain.prompts.size() >= 3, 5_000), "CONTROL: the command started no turn in its own chat");
        pause(300);
        assertAll(
            () -> assertTrue(wire.toldIn(chat, "agent_message_chunk"), "CONTROL: the turn said nothing in its own chat"),
            () -> assertFalse(wire.toldIn(other, "agent_message_chunk"), "the other chat heard a turn that was not its own"),
            () -> assertNull(wire.session(other).run(), "the other chat got a run"));
    }
}
