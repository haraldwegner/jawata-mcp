package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * W4b A1b instruction 1: the door feeds the model his message, the agent's answer or the resumed context in the background,
 * in slices of at most eight ids, and a request that arrives meanwhile goes first.
 */
class CompletionDoorContextFeedTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String FEED_THREAD = "jawata-completion-feed";

    /** One feed the stand-in saw: the thread that made it and the ids it was given, {@code ids.length - start}. */
    private record Feed(String thread, int ids) {
    }

    /**
     * A stand-in next-token model: one id per whitespace-separated word, four unspaced vocabulary words (so a candidate
     * request makes exactly one feed), every feed logged with its thread, and one feed that can be held on a latch.
     */
    private static final class ContextFeedSource implements LogitSource {
        private static final String[] WORDS = {"the", "actually", "this", "and"};
        final List<Feed> log = new CopyOnWriteArrayList<>();
        private final AtomicInteger seen = new AtomicInteger();
        private volatile int holdOn;
        volatile CountDownLatch entered = new CountDownLatch(1);
        private volatile CountDownLatch release = new CountDownLatch(1);
        private volatile int warmUpIds;

        @Override
        public long[] encode(String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return new long[0];
            }
            String[] words = trimmed.split("\\s+");
            long[] ids = new long[words.length];
            for (int i = 0; i < words.length; i++) {
                ids[i] = words[i].hashCode() & 0xffffffffL;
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
            log.add(new Feed(Thread.currentThread().getName(), ids.length - start));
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

        /** Forgets the feeds so far; what was fed up to now is kept as the warm-up count. */
        void clear() {
            warmUpIds = total();
            log.clear();
            seen.set(0);
            holdOn = 0;
        }

        int total() {
            return log.stream().mapToInt(Feed::ids).sum();
        }

        List<Integer> sizes() {
            return log.stream().map(Feed::ids).toList();
        }
    }

    private final List<CompletionDoor> doors = new ArrayList<>();
    private final List<ContextFeedSource> sources = new ArrayList<>();
    /** The stand-in connection the chats of these tests are opened and closed for. */
    private final Object connection = new Object();

    @AfterEach
    void letEverythingGo() {
        sources.forEach(ContextFeedSource::letGo);
        doors.forEach(door -> door.chatClosed(connection));
    }

    /** A door over the stand-in, its chat open, the model loaded and warmed, and the feed log empty. */
    private CompletionDoor doorOver(ContextFeedSource source, Supplier<TranscriptStore> store) {
        CompletionDoor door = new CompletionDoor(store, () -> List.of());
        sources.add(source);
        doors.add(door);
        door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
        door.chatOpened(connection);
        door.flagsChanged(connection, true, true);
        door.modelSlot().current();
        source.clear();
        return door;
    }

    private CompletionDoor doorOver(ContextFeedSource source) {
        return doorOver(source, () -> null);
    }

    private static String words(String letter, int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            text.append(i == 1 ? "" : " ").append(letter).append(i);
        }
        return text.toString();
    }

    /** Runs the call on its own thread and fails when it does not return within two seconds; a throw is passed on. */
    private static void returnsAtOnce(String what, Runnable call) throws Exception {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                call.run();
            } catch (Throwable t) {
                thrown.set(t);
            }
        }, "feed-test-caller");
        caller.setDaemon(true);
        caller.start();
        caller.join(2000);
        assertFalse(caller.isAlive(), what + " must return at once");
        if (thrown.get() != null) {
            throw new AssertionError(what + " threw " + thrown.get(), thrown.get());
        }
    }

    private static void awaitTotal(ContextFeedSource source, int ids) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (source.total() < ids && System.nanoTime() < until) {
            Thread.sleep(10);
        }
    }

    /** A candidate request with letters typed after {@code before}'s last word, carrying the given user context. */
    private static ObjectNode candidateParams(String before, String prefix, String user) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", before);
        params.put("prefix", prefix);
        ObjectNode context = params.putObject("context");
        context.put("user", user);
        return params;
    }

    /** (a) The message returns while the first slice is held; the slices are 8, 8 and 4 ids, fed on the feed thread. */
    @Test
    void hisMessageIsFedInSlicesOfEightOnTheFeedThreadAndTheCallReturnsAtOnce() throws Exception {
        ContextFeedSource source = new ContextFeedSource();
        CompletionDoor door = doorOver(source);
        source.holdAt(1);

        returnsAtOnce("hisMessageArrived", () -> door.hisMessageArrived(words("w", 20)));

        assertTrue(source.entered.await(5, TimeUnit.SECONDS), "the first slice must have started");
        assertEquals(1, source.log.size());
        source.letGo();
        awaitTotal(source, 20);
        Thread.sleep(200);
        assertEquals(List.of(8, 8, 4), source.sizes());
        assertTrue(source.log.stream().allMatch(f -> FEED_THREAD.equals(f.thread())), "" + source.log);
    }

    /** (b) A request that arrives while the first slice is held waits for it and feeds the rest; nothing is fed twice. */
    @Test
    void aRequestDuringTheFirstSliceWaitsForAtMostThatSliceAndFeedsTheRest() throws Exception {
        ContextFeedSource source = new ContextFeedSource();
        CompletionDoor door = doorOver(source);
        String user = words("w", 20);
        source.holdAt(1);
        door.hisMessageArrived(user);
        assertTrue(source.entered.await(5, TimeUnit.SECONDS), "the first slice must have started");
        AtomicReference<JsonNode> reply = new AtomicReference<>();
        Thread request = new Thread(() -> {
            JsonRpcMessage message = door.answer(1, candidateParams("w21 q", "q", user), Channel.HOST);
            reply.set((JsonNode) message.getResult());
        }, "request-thread");
        request.setDaemon(true);
        request.start();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (request.getState() != Thread.State.BLOCKED && System.nanoTime() < until) {
            Thread.sleep(10);
        }
        assertEquals(Thread.State.BLOCKED, request.getState(), "the request must wait for the held slice");

        source.letGo();
        request.join(10_000);
        Thread.sleep(500);

        assertNotNull(reply.get(), "the request must be answered");
        long background = source.log.stream().filter(f -> FEED_THREAD.equals(f.thread())).count();
        assertTrue(background <= 2, "at most one more slice of the background feed: " + source.log);
        assertEquals(21, source.total(), "ids of the context plus the request's own, none fed twice: " + source.log);
        assertEquals("request-thread", source.log.get(source.log.size() - 1).thread(), "" + source.log);
        assertEquals(2, source.log.size(), "the background feed must not feed again after the request: " + source.log);
    }

    /** (c) A newer message replaces an older feed that is still going: the older text stops being fed. */
    @Test
    void aNewerMessageReplacesAnOlderFeedThatIsStillGoing() throws Exception {
        ContextFeedSource source = new ContextFeedSource();
        CompletionDoor door = doorOver(source);
        source.holdAt(1);
        door.hisMessageArrived(words("a", 20));
        assertTrue(source.entered.await(5, TimeUnit.SECONDS), "the first slice of the older text must have started");

        door.hisMessageArrived(words("b", 10));
        source.letGo();
        awaitTotal(source, 18);
        Thread.sleep(500);

        assertEquals(List.of(8, 8, 2), source.sizes(), "the older text must stop after its held slice: " + source.log);
    }

    /** (d) The words of a message arrived count at once, a twice typed word first, and the lane is not read again. */
    @Test
    void anArrivedMessageCountsAtOnceWithoutReadingTheLaneAgain() {
        AtomicInteger reads = new AtomicInteger();
        CompletionDoor door = new CompletionDoor(() -> {
            reads.incrementAndGet();
            return null;
        }, () -> List.of("zorbal", "zorbak"));
        doors.add(door);
        door.answer(1, candidateParams("z", "z", ""), Channel.HOST);
        int readsAfterBuild = reads.get();
        assertTrue(readsAfterBuild >= 1, "the counts must have been built from the lane");

        door.hisMessageArrived("zorbal zorbal");
        door.hisMessageArrived("zorbak");
        JsonNode candidates = ((JsonNode) door.answer(2, candidateParams("zor", "zor", ""), Channel.HOST).getResult())
            .get("candidates");

        assertEquals("zorbal", candidates.get(0).asText(), "" + candidates);
        assertEquals("zorbak", candidates.get(1).asText(), "" + candidates);
        assertEquals(readsAfterBuild, reads.get(), "the lane must not be read again");
    }

    /** (e) A resumed context feeds the six words of both parts. */
    @Test
    void aResumedContextFeedsItsSixWords() throws Exception {
        ContextFeedSource source = new ContextFeedSource();
        CompletionDoor door = doorOver(source);

        returnsAtOnce("contextResumed", () -> door.contextResumed("a b c", "d e f"));

        awaitTotal(source, 6);
        Thread.sleep(200);
        assertEquals(List.of(6), source.sizes());
        assertEquals(FEED_THREAD, source.log.get(0).thread());
    }

    /** (f) Nothing is fed when both parts are empty. */
    @Test
    void nothingIsFedWhenBothPartsAreEmpty() throws Exception {
        ContextFeedSource source = new ContextFeedSource();
        CompletionDoor door = doorOver(source);

        door.contextResumed("", "");
        Thread.sleep(300);

        assertEquals(List.of(), source.sizes());
    }

    /** (f) Nothing is fed and nothing breaks when no model is loaded. */
    @Test
    void nothingIsFedAndNothingBreaksWhenNoModelIsLoaded() throws Exception {
        CompletionDoor door = new CompletionDoor(() -> null, () -> List.of());
        doors.add(door);
        door.chatOpened(connection);

        door.hisMessageArrived(words("w", 20));
        door.agentAnswerArrived("an answer");
        Thread.sleep(300);

        assertFalse(door.modelSlot().isLoaded());
    }

    /** (f) Nothing is fed after the chat closed. */
    @Test
    void nothingIsFedAfterTheChatClosed() throws Exception {
        ContextFeedSource source = new ContextFeedSource();
        CompletionDoor door = doorOver(source);
        door.chatClosed(connection);

        door.hisMessageArrived(words("w", 20));
        Thread.sleep(300);

        assertEquals(List.of(), source.sizes());
    }

    /** (g) An empty session: the chat opening warms the model with one id and feeds nothing more, also for empty arrivals. */
    @Test
    void anEmptySessionFeedsNothingBeyondTheWarmUp() throws Exception {
        ContextFeedSource source = new ContextFeedSource();
        CompletionDoor door = doorOver(source);
        assertEquals(1, source.warmUpIds, "the warm-up feeds the newline id");
        Thread.sleep(200);
        assertEquals(List.of(), source.sizes());

        door.hisMessageArrived("");
        door.agentAnswerArrived("");
        Thread.sleep(300);

        assertEquals(List.of(), source.sizes());
    }

    /** (h) A request after the feed is complete feeds only the ids after the kept common prefix. */
    @Test
    void aRequestAfterTheFeedFeedsOnlyTheIdsAfterTheKeptPrefix() throws Exception {
        ContextFeedSource source = new ContextFeedSource();
        CompletionDoor door = doorOver(source);
        String user = words("w", 20);
        door.hisMessageArrived(user);
        awaitTotal(source, 20);
        Thread.sleep(200);
        assertEquals(List.of(8, 8, 4), source.sizes());

        door.answer(1, candidateParams("w21 q", "q", user), Channel.HOST);

        assertEquals(List.of(8, 8, 4, 1), source.sizes(), "" + source.log);
        CompletionModel model = (CompletionModel) door.modelSlot().current();
        assertEquals(21L, model.words().fedIds() - source.warmUpIds);
    }
}
