package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.Run;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, step 1.5 part c-2 (C2a-2), D3: in Single a message the person types while the chat's run is going pauses the run once the brain has
 * answered it, so the loop does not send the brain on; the person's command {@code run} or his typed {@code go on} (the whole message) ends the
 * pause; in Team his message changes nothing in the run. Only his own message, on the host's channel, does either: a hired agent's message and the
 * turns the engine starts by itself neither pause nor resume. The server is built as the other server tests build it: a record with a marked stage
 * that has work, a boundary over a ledger with one waiting step, and the run started by the person's {@code run} command.
 */
class AcpServerRunPauseTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A folder of its own under {@code scratch}: a project record is kept in one file per folder, so each connection of a test needs its own. */
    private static Path folder(Path scratch, String name) {
        try {
            return Files.createDirectories(scratch.resolve(name));
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** One agent connection whose brain answers "ok" to every prompt and writes each prompt it was given to {@link #brainSaw}. */
    private static final class Wire {

        final List<JsonNode> said = new CopyOnWriteArrayList<>();
        final List<String> brainSaw = new CopyOnWriteArrayList<>();
        final ProjectRecord record;
        final AcpServer server;
        /** A boundary of the make the server holds, not yet used: it writes the report a chat's turn ends with, as the server stores it for the next prompt. */
        final Supplier<TurnBoundary> boundaryOfThisMake;
        /** What the brain does while it answers, for a test that must act in the middle of a turn. */
        volatile Runnable duringTheAnswer = () -> { };
        private final AtomicInteger ids = new AtomicInteger(100);

        Wire(Path scratch) {
            record = ResumableRunFixture.markedStageWithWork(scratch);
            Supplier<ProjectRecord> supplier = ResumableRunFixture.supplying(record);
            AgentBrain brain = (prompt, chunks) -> {
                brainSaw.add(prompt);
                if (brainSaw.size() > 40) {
                    throw new AssertionError("the loop did not stop: the brain has been prompted " + brainSaw.size() + " times");
                }
                duringTheAnswer.run();
                chunks.accept("ok");
            };
            StepLedger oneStepWaiting = session -> List.of(new StepLedger.Pending("plan", 0, "compile_workspace"));
            boundaryOfThisMake = () -> new TurnBoundary(oneStepWaiting, new AttemptLedger(), s -> false, s -> Optional.empty(), supplier);
            server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), boundaryOfThisMake.get(), AgentRecorder.off(), null);
            ServerRunFixture.offer(server, supplier);
        }

        /**
         * The report the boundary writes for {@code chat} as the chat stands now, from a boundary of the same make that has not reported yet: since
         * fix-turnline (a) the server keeps it as the note that main's next prompt in the chat starts with, and never sends it to the person.
         */
        String reportNow(String chat) {
            TurnBoundary reference = boundaryOfThisMake.get();
            PrincipalSession held = server.sessionById(chat);
            for (int tries = 0; tries < 6; tries++) {
                TurnBoundary.Verdict verdict = reference.atTurnEnd(held);
                if (verdict.kind() == TurnBoundary.Kind.REPORT) {
                    return verdict.text();
                }
            }
            throw new AssertionError("CONTROL: the boundary wrote no report for the chat as it stands");
        }

        /** Opens a chat and answers its id. */
        String chat() {
            int id = ids.incrementAndGet();
            server.receive(JsonRpcMessage.request(id, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            return answerTo(id).path("result").path("sessionId").asText();
        }

        /** Opens a chat and starts its run by the person's command {@code run}. */
        String chatWithARun() {
            String chat = chat();
            ServerRunFixture.runOn(server, chat);
            return chat;
        }

        Run runOf(String chat) {
            return server.sessionById(chat).run();
        }

        Mode modeOf(String chat) {
            return server.sessionById(chat).mode();
        }

        JsonNode prompt(String chat, String text, Channel from) {
            int id = ids.incrementAndGet();
            ObjectNode params = JSON.createObjectNode().put("sessionId", chat);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            server.receive(JsonRpcMessage.request(id, "session/prompt", params), from);
            return answerTo(id);
        }

        JsonNode prompt(String chat, String text) {
            return prompt(chat, text, Channel.HOST);
        }

        /** The person's option {@code mode} (team or single) on the host's channel. */
        void setMode(String chat, String value) {
            int id = ids.incrementAndGet();
            server.receive(JsonRpcMessage.request(id, "session/set_config_option",
                JSON.createObjectNode().put("sessionId", chat).put("configId", "mode").put("value", value)), Channel.HOST);
        }

        private JsonNode answerTo(int id) {
            return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow();
        }
    }

    @Test
    @DisplayName("Single: the person's message during a run is answered, the brain is then not sent on, and the run is paused")
    void aMessageInSingleIsAnsweredAndThenPausesTheRun(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chatWithARun();
        assertEquals(Mode.SINGLE, wire.modeOf(chat), "CONTROL: a new chat is in Single");
        assertFalse(wire.runOf(chat).paused(), "CONTROL: a started run is not paused");

        JsonNode result = wire.prompt(chat, "hello");

        assertEquals("end_turn", result.path("result").path("stopReason").asText());
        assertEquals(List.of("hello"), wire.brainSaw, "the brain was sent on after the answer, or did not get the message as typed");
        assertTrue(wire.runOf(chat).paused(), "the person's message did not pause the run");
    }

    @Test
    @DisplayName("the person's command run ends the pause, and the loop then goes on with the brain")
    void theRunCommandResumesAPausedRun(@TempDir Path scratch) throws Exception {
        Wire wire = new Wire(scratch);
        String chat = wire.chatWithARun();
        wire.prompt(chat, "hello");
        assertTrue(wire.runOf(chat).paused(), "CONTROL: the message did not pause the run");

        // 1.5 C2b: the command itself starts a turn by itself (one answer and two resumptions) once it has ended the pause
        ServerRunFixture.runCommandOn(wire.server, chat);
        long end = System.currentTimeMillis() + 10_000;
        while (wire.brainSaw.size() < 4 && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        Thread.sleep(300);

        assertFalse(wire.runOf(chat).paused(), "the command run did not end the pause");
        assertEquals(4, wire.brainSaw.size(), "the command did not start the turn that goes on with the brain: " + wire.brainSaw);
        wire.setMode(chat, "team");
        wire.prompt(chat, "next");
        assertEquals(7, wire.brainSaw.size(), "the brain was not prompted again, or the loop did not go on after the run: " + wire.brainSaw);
        assertFalse(wire.runOf(chat).paused());
    }

    @Test
    @DisplayName("the person's typed go on, the whole message, ends the pause in either mode; it reaches the brain as typed and the loop goes on")
    void aTypedGoOnResumesAPausedRun(@TempDir Path scratch) {
        for (String mode : List.of("single", "team")) {
            Wire wire = new Wire(folder(scratch, mode));
            String chat = wire.chatWithARun();
            wire.prompt(chat, "hello");
            assertTrue(wire.runOf(chat).paused(), "CONTROL (" + mode + "): the message did not pause the run");
            String note = wire.reportNow(chat);
            wire.setMode(chat, mode);

            wire.prompt(chat, "go on");

            assertFalse(wire.runOf(chat).paused(), "go on did not end the pause (" + mode + ")");
            assertEquals(note + "\n\ngo on", wire.brainSaw.get(1), "the message did not reach the brain as the report's note and then the message as typed (" + mode + ")");
            assertEquals(4, wire.brainSaw.size(), "the loop did not go on after go on (" + mode + "): " + wire.brainSaw);
            assertTrue(wire.brainSaw.get(2).startsWith("[jawata]"), "the second prompt is not the loop's own (" + mode + "): " + wire.brainSaw);
        }
    }

    @Test
    @DisplayName("a longer message that only contains go on is an ordinary message: it does not end a pause, and it pauses in Single as any message does")
    void aMessageContainingGoOnIsOrdinary(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chatWithARun();
        wire.prompt(chat, "hello");
        assertTrue(wire.runOf(chat).paused(), "CONTROL: the message did not pause the run");
        String note = wire.reportNow(chat);

        wire.prompt(chat, "please go on with it");

        assertTrue(wire.runOf(chat).paused(), "a message that only contains go on ended the pause");
        assertEquals(List.of("hello", note + "\n\nplease go on with it"), wire.brainSaw,
            "the brain was sent on after the message, or did not get the report's note and then the message as typed");

        Wire fresh = new Wire(folder(scratch, "fresh"));
        String other = fresh.chatWithARun();
        fresh.prompt(other, "please go on with it");
        assertTrue(fresh.runOf(other).paused(), "a message containing go on was taken for the go-on and so did not pause");
    }

    @Test
    @DisplayName("Team: the person's message leaves the run unpaused and the loop goes on as before")
    void aMessageInTeamLeavesTheRunGoing(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chatWithARun();
        wire.setMode(chat, "team");

        wire.prompt(chat, "hello");

        assertFalse(wire.runOf(chat).paused(), "a message in Team paused the run");
        assertEquals(3, wire.brainSaw.size(), "the loop did not go on in Team: one answer and two resumptions are expected: " + wire.brainSaw);
    }

    @Test
    @DisplayName("the mode holds across messages: in Single three messages keep it Single and the run paused, in Team three messages never pause it")
    void theModeHoldsAcrossMessages(@TempDir Path scratch) {
        Wire single = new Wire(scratch);
        String chat = single.chatWithARun();
        String note = null;
        for (String text : List.of("one", "two", "three")) {
            single.prompt(chat, text);
            assertEquals(Mode.SINGLE, single.modeOf(chat), "the mode did not hold after '" + text + "'");
            assertTrue(single.runOf(chat).paused(), "the run was not paused after '" + text + "'");
            if (note == null) {
                note = single.reportNow(chat);
            }
        }
        assertEquals(List.of("one", note + "\n\ntwo", "three"), single.brainSaw,
            "the brain was sent on after a message in Single, or did not get the report's note once in front of the second message");

        Wire team = new Wire(folder(scratch, "team"));
        String teamChat = team.chatWithARun();
        team.setMode(teamChat, "team");
        for (String text : List.of("one", "two", "three")) {
            team.prompt(teamChat, text);
            assertEquals(Mode.TEAM, team.modeOf(teamChat), "the mode did not hold after '" + text + "'");
            assertFalse(team.runOf(teamChat).paused(), "the run was paused after '" + text + "' in Team");
        }
        assertEquals(9, team.brainSaw.size(), "the loop did not go on after each of three messages in Team: " + team.brainSaw);
    }

    @Test
    @DisplayName("a message from a channel other than the person's never pauses the run and never resumes it")
    void aMessageFromAnotherChannelNeitherPausesNorResumes(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chatWithARun();

        wire.prompt(chat, "from the brain", Channel.BRAIN);

        assertFalse(wire.runOf(chat).paused(), "a message from a hired agent paused the run");
        assertEquals(3, wire.brainSaw.size(), "the loop did not go on after a message that is not the person's: " + wire.brainSaw);

        wire.prompt(chat, "hello");
        assertTrue(wire.runOf(chat).paused(), "CONTROL: the person's message did not pause the run");

        wire.prompt(chat, "go on", Channel.BRAIN);

        assertTrue(wire.runOf(chat).paused(), "a go on from a hired agent ended the pause");
    }

    @Test
    @DisplayName("Stop in Team ends the turn as it did, and changes neither the run nor the marks of the record")
    void stopLeavesTheRunAndTheMarksAlone(@TempDir Path scratch) throws Exception {
        Wire wire = new Wire(scratch);
        String chat = wire.chatWithARun();
        wire.setMode(chat, "team");
        ProjectRecord.ToDo marksBefore = wire.record.sprint("28j").orElseThrow().stage("1").orElseThrow().toDo();
        CountDownLatch inBrain = new CountDownLatch(1);
        wire.duringTheAnswer = () -> {
            inBrain.countDown();
            try {
                Thread.sleep(30_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        ObjectNode params = JSON.createObjectNode().put("sessionId", chat);
        params.putArray("prompt").addObject().put("type", "text").put("text", "work");
        Thread running = new Thread(() -> wire.server.receive(JsonRpcMessage.request(7, "session/prompt", params), Channel.HOST));
        running.start();
        assertTrue(inBrain.await(10, TimeUnit.SECONDS), "the brain never started");

        wire.server.receive(JsonRpcMessage.notification("session/cancel", JSON.createObjectNode().put("sessionId", chat)));
        running.join(10_000);

        assertFalse(running.isAlive(), "the prompt kept running after the person pressed Stop");
        assertEquals("cancelled", wire.said.stream().filter(m -> m.has("id") && m.get("id").asInt() == 7).findFirst().orElseThrow()
            .path("result").path("stopReason").asText());
        assertFalse(wire.runOf(chat).paused(), "Stop in Team paused the run");
        assertEquals(marksBefore, wire.record.sprint("28j").orElseThrow().stage("1").orElseThrow().toDo(), "Stop changed the marks of the record");
        assertTrue(wire.record.whyTheRunStops(wire.runOf(chat)).isEmpty(), "Stop ended the run: the record no longer finds work for it");
    }

    @Test
    @DisplayName("one chat's pause never touches another chat's run, and one chat's go on never resumes another chat's pause")
    void aPauseInOneChatLeavesTheOtherChatsRunAlone(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String one = wire.chatWithARun();
        String two = wire.chatWithARun();

        wire.prompt(one, "hello");

        assertTrue(wire.runOf(one).paused(), "CONTROL: the message did not pause the first chat's run");
        assertFalse(wire.runOf(two).paused(), "a pause in one chat paused the other chat's run");

        wire.prompt(two, "go on");

        assertTrue(wire.runOf(one).paused(), "a go on in the second chat ended the first chat's pause");
        assertFalse(wire.runOf(two).paused());
    }

    @Test
    @DisplayName("the pause comes after main's answer: while the brain answers the person's message the run is not yet paused, once the turn has ended it is")
    void thePauseComesAfterMainsAnswer(@TempDir Path scratch) {
        Wire wire = new Wire(scratch);
        String chat = wire.chatWithARun();
        assertEquals(Mode.SINGLE, wire.modeOf(chat), "CONTROL: a new chat is in Single");
        List<Boolean> pausedWhileAnswering = new CopyOnWriteArrayList<>();
        wire.duringTheAnswer = () -> pausedWhileAnswering.add(wire.runOf(chat).paused());

        wire.prompt(chat, "hello");

        assertEquals(List.of(false), pausedWhileAnswering, "the run was already paused while main answered the message, or main did not answer exactly once");
        assertTrue(wire.runOf(chat).paused(), "the run was not paused once the turn had ended");
        assertEquals(List.of("hello"), wire.brainSaw, "the brain was prompted again after the answer: the run was resumed or the loop went on");
    }

    @Test
    @DisplayName("a turn the engine starts by itself never pauses the run, whatever the mode is when it ends")
    void aTurnTheEngineStartsItselfNeverPauses(@TempDir Path scratch) throws Exception {
        Wire wire = new Wire(scratch);
        String chat = wire.chatWithARun();
        AtomicInteger answers = new AtomicInteger();
        wire.duringTheAnswer = () -> {
            if (answers.incrementAndGet() == 1) {
                // the person's option in the middle of the engine's own turn: the turn then ends in Single
                wire.setMode(chat, "single");
            }
        };

        ServerRunFixture.runCommandOn(wire.server, chat);
        long end = System.currentTimeMillis() + 10_000;
        while (wire.brainSaw.size() < 3 && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        Thread.sleep(300);

        assertEquals(Mode.SINGLE, wire.modeOf(chat), "CONTROL: the mode was not Single when the engine's turn ended");
        assertEquals(3, wire.brainSaw.size(), "the engine's own turn did not run its loop: " + wire.brainSaw);
        assertFalse(wire.runOf(chat).paused(), "a turn the engine started paused the run");
    }
}
