package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.jawata.mcp.learn.Order;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * His command {@code give_order} over the chat's connection (28i R1.1 B2 cut, step E6, D25): an idle chat is handed the order at once, in a
 * turn that starts by itself; a chat in which a turn runs gets it when that turn ends and never as a second turn beside it; with no chat
 * named the order keeps waiting and is handed on at the end of the next turn. "Release…" given as an order reaches main as the release word.
 * The brain is a stand-in that records what it was prompted with.
 */
class AcpServerOrderHandOnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<AcpServer> opened = new ArrayList<>();

    @AfterEach
    void closeTheServers() {
        opened.forEach(AcpServer::closed);
    }

    /** What answers: it records each prompt, and holds the turn of the prompt "hold" until it is let go. */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();
        final CountDownLatch holding = new CountDownLatch(1);
        final CountDownLatch letGo = new CountDownLatch(1);

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            if (prompts.size() > 20) {
                throw new AssertionError("the loop did not stop: the brain has been prompted " + prompts.size() + " times");
            }
            if ("hold".equals(prompt)) {
                holding.countDown();
                try {
                    letGo.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            chunks.accept("ok");
        }
    }

    /** One connection: the server over an empty record with no plan and no run, what it sent, and his commands and messages to it. */
    private final class Wire {
        final List<JsonNode> said = new CopyOnWriteArrayList<>();
        final Brain brain = new Brain();
        final ProjectRecord record = ProjectRecord.inMemory();
        final AcpServer server;
        private int ids = 100;

        Wire() {
            this(session -> List.of(), null);
        }

        /**
         * @param steps              the plan steps the turn boundary finds pending
         * @param seenByTheBoundary  the record the turn boundary reads; null for the connection's own record. Another, empty record stands for
         *                           the moment an order is no longer owed when the turn is taken: withdrawn, or handed on by an earlier turn's end
         */
        Wire(StepLedger steps, ProjectRecord seenByTheBoundary) {
            ProjectRecord read = seenByTheBoundary == null ? record : seenByTheBoundary;
            server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)),
                new TurnBoundary(steps, new AttemptLedger(), s -> false, s -> Optional.empty(), () -> read), AgentRecorder.off(), null);
            opened.add(server);
            ServerRunFixture.offer(server, () -> record);
        }

        String chat() {
            int id = ++ids;
            server.receive(JsonRpcMessage.request(id, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow().path("result").path("sessionId").asText();
        }

        /** He types a message in the chat; the call returns when the turn has ended. */
        void type(String chat, String text) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", chat);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            server.receive(JsonRpcMessage.request(++ids, "session/prompt", params), Channel.HOST);
        }

        /** His command give_order, for the chat when one is named, and the record's answer. */
        JsonNode giveOrder(String chat, String kind, String subject) {
            int id = ++ids;
            ObjectNode params = JSON.createObjectNode().put("name", "give_order");
            if (chat != null) {
                params.put("sessionId", chat);
            }
            params.putObject("arguments").put("kind", kind).put("subject", subject);
            server.receive(JsonRpcMessage.request(id, "_jawata/project/command", params), Channel.HOST);
            return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow().path("result");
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
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @DisplayName("an idle chat is handed the order at once: a turn starts by itself, main is told the order's number, words and the mode's sentence, once")
    void anIdleChatIsHandedTheOrderAtOnce() {
        Wire wire = new Wire();
        String chat = wire.chat();

        JsonNode answer = wire.giveOrder(chat, "IMPORT", "/plans");

        assertTrue(wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 5_000), "the order started no turn");
        pause(300);
        String told = wire.brain.prompts.get(0);
        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertTrue(told.startsWith("[jawata] order o1, given by him in the Jawata Sprint Dashboard:\nImport starts the record fresh: every sprint, plan and order in it is replaced"), told),
            () -> assertTrue(told.contains("Import the existing sprints of this project"), told),
            () -> assertTrue(told.endsWith("The mode is Single: work this yourself, and hire only reviewers."), told),
            () -> assertEquals(1, wire.brain.prompts.size(), "the order is told once: " + wire.brain.prompts),
            () -> assertEquals(Order.State.OPEN, wire.record.orders().get(0).state()));
    }

    @Test
    @DisplayName("while a turn runs the order starts no second turn and keeps waiting; when that turn ends it is handed on")
    void whileATurnRunsTheOrderWaitsForItsEnd() throws InterruptedException {
        Wire wire = new Wire();
        String chat = wire.chat();
        Thread his = new Thread(() -> wire.type(chat, "hold"));
        his.start();
        assertTrue(wire.brain.holding.await(5, TimeUnit.SECONDS), "the CONTROL: his turn is running");

        JsonNode answer = wire.giveOrder(chat, "STARTUP_DOCUMENT", "");
        pause(300);
        List<String> whileItRuns = List.copyOf(wire.brain.prompts);
        Order.State stateWhileItRuns = wire.record.orders().get(0).state();
        wire.brain.letGo.countDown();
        his.join(10_000);

        assertTrue(wire.waitFor(() -> wire.brain.prompts.size() >= 2, 5_000), "the order was not handed on when the turn ended: " + wire.brain.prompts);
        pause(300);
        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(List.of("hold"), whileItRuns, "no second turn beside the running one"),
            () -> assertEquals(Order.State.WAITING, stateWhileItRuns, "the order waits while the turn runs"),
            () -> assertTrue(wire.brain.prompts.get(1).startsWith("[jawata] order o1, given by him in the Jawata Sprint Dashboard:\nWrite a start-up document with me"),
                wire.brain.prompts.get(1)),
            () -> assertEquals(2, wire.brain.prompts.size(), "his message, then the order, once: " + wire.brain.prompts),
            () -> assertEquals(Order.State.OPEN, wire.record.orders().get(0).state()));
    }

    @Test
    @DisplayName("with no chat named the order keeps waiting and nobody is told; it is handed on at the end of the next turn of a chat")
    void withNoChatOpenTheOrderKeepsWaiting() {
        Wire wire = new Wire();

        JsonNode answer = wire.giveOrder(null, "IMPORT", "/plans");
        pause(300);
        List<String> withNoChat = List.copyOf(wire.brain.prompts);
        Order.State stateWithNoChat = wire.record.orders().get(0).state();
        String chat = wire.chat();
        wire.type(chat, "hello");

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(List.of(), withNoChat, "nobody was told"),
            () -> assertEquals(Order.State.WAITING, stateWithNoChat),
            () -> assertEquals(2, wire.brain.prompts.size(), "his message, then the order: " + wire.brain.prompts),
            () -> assertEquals("hello", wire.brain.prompts.get(0)),
            () -> assertTrue(wire.brain.prompts.get(1).startsWith("[jawata] order o1, given by him in the Jawata Sprint Dashboard:"), wire.brain.prompts.get(1)),
            () -> assertEquals(Order.State.OPEN, wire.record.orders().get(0).state()));
    }

    @Test
    @DisplayName("an order that is no longer owed when the turn is taken starts nothing: no turn of the run, and no word about a run nobody started (28i-R11pm-7)")
    void anOrderNoLongerOwedStartsNoRunTurn() {
        Wire wire = new Wire(session -> List.of(new StepLedger.Pending("plan-open", 0, "compile_workspace")), ProjectRecord.inMemory());
        String chat = wire.chat();

        JsonNode answer = wire.giveOrder(chat, "IMPORT", "/plans");
        pause(600);

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(List.of(), wire.brain.prompts, "a turn was started for an order that is not owed"),
            () -> assertTrue(wire.said.stream().noneMatch(message -> message.toString().contains("The run is on") || message.toString().contains("run: started")),
                "the chat was told of a run nobody started"),
            () -> assertTrue(wire.server.sessionById(chat).run() == null, "a run was started"));
    }

    @Test
    @DisplayName("an order for phases, handed on and worked in its turn, starts no run and marks nothing (PM1: asking for phases starts no implementation)")
    void anOrderForPhasesStartsNoRun() {
        Wire wire = new Wire();
        wire.record.addSprint("28h").addStage("W1", "", "a stage", "from the plan", "", false, "");
        String chat = wire.chat();

        JsonNode answer = wire.giveOrder(chat, "PHASES", "28h");

        assertTrue(wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 5_000), "the order started no turn");
        pause(300);
        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertTrue(wire.brain.prompts.get(0).contains("Cut sprint 28h into phases with me."), wire.brain.prompts.get(0)),
            () -> assertTrue(wire.server.sessionById(chat).run() == null, "the hand-on of an order for phases started a run"),
            () -> assertTrue(wire.record.sprint("28h").orElseThrow().stage("W1").orElseThrow().toDo().marked() == false, "a stage was marked"),
            () -> assertTrue(wire.record.history().stream().noneMatch(entry -> entry.name().equals("run")), "the command run is in the history"));
    }

    @Test
    @DisplayName("Release… given as an order opens his order to release and main is told the release word, as if he had typed it")
    void releaseGivenAsAnOrderReachesMainAsTheReleaseWord() {
        Wire wire = new Wire();
        String chat = wire.chat();

        JsonNode answer = wire.giveOrder(chat, "RELEASE", "v9.9.9");

        assertTrue(wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 5_000), "the order to release started no turn");
        pause(300);
        ReleaseOrder release = wire.record.releaseOrder().orElseThrow();
        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(List.of("[jawata] order o1, given by him with Release… in the Jawata Sprint Dashboard:\nrelease v9.9.9"), wire.brain.prompts),
            () -> assertEquals(ReleaseOrder.State.OPEN, release.state()),
            () -> assertEquals("v9.9.9", release.releaseStage()),
            () -> assertEquals(ReleaseOrder.How.VIEW, release.how()));
    }
}
