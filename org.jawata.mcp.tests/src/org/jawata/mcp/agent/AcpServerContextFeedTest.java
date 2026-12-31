package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * W4b A2: the server hands the shared completion door his message at the start of his turn, the agent's whole answer at its end, and
 * the last turn of a conversation loaded with session/load; never for a side prompt nor for a turn the engine starts by itself, and a
 * door that throws never breaks a turn or a load. What the door was given is read from the stand-in model: the ids it was fed.
 */
class AcpServerContextFeedTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The id the stand-in gives a word: one id per whitespace-separated word, its hash. */
    private static long idOf(String word) {
        return word.hashCode() & 0xffffffffL;
    }

    /** A stand-in next-token model that keeps every id it is fed, and can hold its first feed on a latch. */
    private static final class FeedSource implements LogitSource {
        private static final String[] WORDS = {"the", "actually", "this", "and"};
        final List<Long> fed = new CopyOnWriteArrayList<>();
        private final AtomicInteger seen = new AtomicInteger();
        private volatile int holdOn;
        volatile CountDownLatch entered = new CountDownLatch(1);
        private volatile CountDownLatch release = new CountDownLatch(1);

        @Override
        public long[] encode(String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return new long[0];
            }
            String[] words = trimmed.split("\\s+");
            long[] ids = new long[words.length];
            for (int i = 0; i < words.length; i++) {
                ids[i] = idOf(words[i]);
            }
            return ids;
        }

        @Override
        public long newlineId() {
            return -1L;
        }

        @Override
        public int vocabularySize() {
            return WORDS.length;
        }

        @Override
        public String word(int id) {
            return WORDS[id];
        }

        @Override
        public float[] feed(long[] ids, int start) {
            int k = seen.incrementAndGet();
            for (int i = start; i < ids.length; i++) {
                fed.add(ids[i]);
            }
            if (k == holdOn) {
                entered.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return new float[] {0.4f, 0.3f, 0.2f, 0.1f};
        }

        @Override
        public long forwardCalls() {
            return seen.get();
        }

        /** Holds the {@code n}-th feed from now on (1-based) until {@link #letGo()}. */
        void holdAt(int n) {
            entered = new CountDownLatch(1);
            release = new CountDownLatch(1);
            seen.set(0);
            holdOn = n;
        }

        void letGo() {
            release.countDown();
        }

        /** Forgets what was fed so far (the warm-up of the load) and holds nothing. */
        void clear() {
            fed.clear();
            seen.set(0);
            holdOn = 0;
        }

        boolean hasFed(String word) {
            return fed.contains(idOf(word));
        }

        /** Waits up to five seconds for the word to have been fed. */
        boolean awaitFed(String word) throws InterruptedException {
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!hasFed(word) && System.nanoTime() < until) {
                Thread.sleep(10);
            }
            return hasFed(word);
        }
    }

    /** What answers: it records each prompt, whether the door's feed of his message had begun when it was asked, and says one answer. */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();
        final FeedSource source;
        volatile boolean feedBegunWhenAsked;
        volatile boolean waitsForTheFeed = true;
        final AtomicInteger answered = new AtomicInteger();
        volatile String says = "ok";
        volatile Runnable afterAnswer = () -> { };

        Brain(FeedSource source) {
            this.source = source;
        }

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            try {
                feedBegunWhenAsked = waitsForTheFeed && source.entered.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            chunks.accept(says);
            afterAnswer.run();
            answered.incrementAndGet();
        }
    }

    /** The steps waiting for their gate, as the test sets them. */
    private static final class Plan implements StepLedger {
        volatile List<Pending> open = List.of();

        @Override
        public List<Pending> pending(PrincipalSession session) {
            return open;
        }

        @Override
        public boolean planKnown(PrincipalSession session) {
            return true;
        }
    }

    /** A lane that answers every recall with the given turns and stores what is appended. */
    private static ToolCalls aLaneHolding(List<Map<String, Object>> turns) {
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                if ("recall".equals(arguments.path("kind").asText())) {
                    return ToolResponse.success(Map.of("turns", List.copyOf(turns)));
                }
                return ToolResponse.success(Map.of("appended", "stored"));
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    private static Map<String, Object> turnOf(String his, String agent) {
        return Map.of("his", List.of(his), "agent", List.of(agent), "tools", List.of());
    }

    /** One connection: the server, what it sent, and the host's messages to it. */
    private final class Wire {
        final List<JsonNode> sent = new CopyOnWriteArrayList<>();
        final Plan plan = new Plan();
        final Brain brain = new Brain(source);
        final AcpServer server;
        private int ids = 100;

        Wire(AgentRecorder recorder) {
            server = new AcpServer(brain, List::of, message -> sent.add(JSON.valueToTree(message)),
                new TurnBoundary(plan, new AttemptLedger()), recorder, null);
            opened.add(server);
        }

        JsonNode send(String method, ObjectNode params) {
            int id = ++ids;
            server.receive(JsonRpcMessage.request(id, method, params));
            for (JsonNode message : sent) {
                if (message.path("id").asInt(-1) == id && (message.has("result") || message.has("error"))) {
                    return message;
                }
            }
            throw new AssertionError("no answer to " + method + " was sent");
        }

        String newSession(boolean side) {
            ObjectNode params = JSON.createObjectNode().put("cwd", "/workspace");
            if (side) {
                params.putObject("_meta").put("jawata/side", true);
            }
            String session = send("session/new", params).path("result").path("sessionId").asText();
            assertFalse(session.isEmpty(), "CONTROL: no session was opened");
            return session;
        }

        JsonNode type(String session, String text) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            return send("session/prompt", params);
        }

        JsonNode load(String session) {
            return send("session/load", JSON.createObjectNode().put("sessionId", session).put("cwd", "/workspace"));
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

    private final List<AcpServer> opened = new ArrayList<>();
    private final FeedSource source = new FeedSource();
    private CompletionDoor door;
    /** The stand-in connection whose chat the shared door holds open for a test. */
    private final Object connection = new Object();

    @BeforeEach
    void theSharedDoorHoldsTheStandIn() {
        door = CompletionDoor.shared();
        door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
        door.chatOpened(connection);
        door.flagsChanged(connection, true, true);
        door.contextResumed("", "");
        door.modelSlot().current();
        source.clear();
    }

    @AfterEach
    void putTheDoorBack() {
        source.letGo();
        opened.forEach(AcpServer::closed);
        door.contextResumed("", "");
        door.chatClosed(connection);
        door.modelSlot().install(null);
    }

    /** (a) His message reaches the door before the brain is asked: the stand-in model's feed of it has begun when the brain answers. */
    @Test
    void hisMessageReachesTheDoorBeforeTheBrainIsAsked() {
        Wire wire = new Wire(AgentRecorder.off());
        String session = wire.newSession(false);
        source.holdAt(1);

        wire.type(session, "zorbal zorbal");

        assertEquals(1, wire.brain.prompts.size(), "CONTROL: the brain was not asked once");
        assertTrue(wire.brain.feedBegunWhenAsked, "the door had not begun to feed his message when the brain was asked");
    }

    /** (b) The prompt call returns and the turn ends while the model's first feed is still held on the latch. */
    @Test
    void theTurnEndsWhileTheFirstFeedIsStillHeld() throws Exception {
        Wire wire = new Wire(AgentRecorder.off());
        String session = wire.newSession(false);
        source.holdAt(1);
        AtomicReference<JsonNode> answer = new AtomicReference<>();
        Thread typing = new Thread(() -> answer.set(wire.type(session, "zorbal zorbal")), "a2-typing");
        typing.setDaemon(true);

        typing.start();
        typing.join(5000);

        assertFalse(typing.isAlive(), "the turn was held by the door's feed");
        assertEquals("end_turn", answer.get().path("result").path("stopReason").asText());
        // The feed runs on the door's own thread, so it may begin after the turn has ended: wait for it, as the latch allows.
        assertTrue(source.entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "CONTROL: the first feed never began, so nothing was held");
    }

    /** (c) After the turn the door was given the agent's whole answer: the model is later fed its words. */
    @Test
    void afterTheTurnTheDoorWasGivenTheAgentsWholeAnswer() throws Exception {
        Wire wire = new Wire(AgentRecorder.off());
        String session = wire.newSession(false);
        wire.brain.says = "lanterns glow brightly";
        source.holdAt(1);

        wire.type(session, "zorbal zorbal");
        source.letGo();

        assertTrue(source.awaitFed("lanterns"), "the model was never fed the answer's first word");
        assertTrue(source.awaitFed("brightly"), "the model was never fed the answer's last word");
    }

    /** (d) session/load of a conversation with two recorded turns hands the last user text and the last agent text to the door. */
    @Test
    void aLoadedConversationHandsItsLastTurnToTheDoor() throws Exception {
        List<Map<String, Object>> turns = List.of(turnOf("oldquestion", "oldanswer"), turnOf("lastquestion", "lastanswer"));
        Wire wire = new Wire(new AgentRecorder(aLaneHolding(turns), AgentRecorder.Depth.ALL));

        JsonNode loaded = wire.load("loaded-1");

        assertTrue(loaded.has("result"), "CONTROL: the load was not answered: " + loaded);
        assertTrue(source.awaitFed("lastquestion"), "the last user text was never fed");
        assertTrue(source.awaitFed("lastanswer"), "the last agent text was never fed");
        assertFalse(source.hasFed("oldquestion") || source.hasFed("oldanswer"), "an earlier turn was fed: " + source.fed);
    }

    /** (e1) A side prompt hands nothing to the door. */
    @Test
    void aSidePromptHandsNothingToTheDoor() {
        Wire wire = new Wire(AgentRecorder.off());
        String side = wire.newSession(true);

        wire.type(side, "sidequestion sidequestion");
        pause(400);

        assertEquals(1, wire.brain.prompts.size(), "CONTROL: the side brain was not asked once");
        assertTrue(source.fed.isEmpty(), "the door was fed by a side prompt: " + source.fed);
    }

    /** (e2) A turn the engine starts by itself hands nothing to the door. */
    @Test
    void aTurnTheEngineStartsItselfHandsNothingToTheDoor(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        Wire wire = new Wire(AgentRecorder.off());
        String session = wire.newSession(false);
        Supplier<org.jawata.mcp.learn.ProjectRecord> record =
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        ServerRunFixture.offer(wire.server, record);
        wire.plan.open = List.of(new StepLedger.Pending("plan-a2-own", 0, "compile_workspace"));
        wire.brain.afterAnswer = () -> wire.plan.open = List.of();
        wire.brain.waitsForTheFeed = false;

        ServerRunFixture.runCommandOn(wire.server, session);
        boolean resumed = wire.waitFor(() -> wire.brain.answered.get() >= 1, 3_000);
        pause(400);

        assertTrue(resumed, "CONTROL: the command run started no turn by itself");
        assertTrue(source.fed.isEmpty(), "the door was fed by a turn of the engine's own: " + source.fed);
    }

    /** The door of a server whose every call to the door throws (the door itself is final, so the throw is in getting it). */
    private static CompletionDoor aDoorThatFallsOver() {
        throw new IllegalStateException("the door fell over");
    }

    /** (f1) A door whose calls throw leaves the turn answered normally. */
    @Test
    void aDoorThatThrowsLeavesTheTurnAnswered() {
        Wire wire = new Wire(AgentRecorder.off());
        wire.server.completionDoor = AcpServerContextFeedTest::aDoorThatFallsOver;
        String session = wire.newSession(false);
        wire.brain.says = "fine answer";

        JsonNode answer = wire.type(session, "zorbal zorbal");

        assertEquals("end_turn", answer.path("result").path("stopReason").asText(), "" + answer);
        assertEquals(1, wire.brain.prompts.size());
        assertTrue(wire.sent.stream().anyMatch(message -> message.toString().contains("fine answer")), "the answer never reached the host");
    }

    /** (f2) A door whose calls throw leaves the load answered normally. */
    @Test
    void aDoorThatThrowsLeavesTheLoadAnswered() {
        List<Map<String, Object>> turns = List.of(turnOf("lastquestion", "lastanswer"));
        Wire wire = new Wire(new AgentRecorder(aLaneHolding(turns), AgentRecorder.Depth.ALL));
        wire.server.completionDoor = AcpServerContextFeedTest::aDoorThatFallsOver;

        JsonNode loaded = wire.load("loaded-2");

        assertTrue(loaded.has("result") && !loaded.has("error"), "" + loaded);
    }
}
