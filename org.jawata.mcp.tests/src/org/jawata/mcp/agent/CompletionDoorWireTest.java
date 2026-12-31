package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step 3.6 W31: the grey-text wire of {@code _jawata/complete}. A request with a {@code requestId} streams its words as
 * {@code _jawata/complete/word} notifications and replies {@code done}; a typo is told by one
 * {@code _jawata/complete/correction} notification; a request without {@code requestId} answers candidates only.
 */
class CompletionDoorWireTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String WORD = "_jawata/complete/word";

    private static final String CORRECTION = "_jawata/complete/correction";

    private static final Instant T1 = Instant.parse("2026-12-27T10:00:00Z");

    /**
     * A stand-in next-token model over single printable characters and a few words; the next token after a token is set by
     * hand, a token with no row gives all its probability to the full stop. It records the text of every feed. A test
     * double only.
     */
    private static final class WireSource implements LogitSource {
        private final List<String> vocabulary = new ArrayList<>();
        private final Map<String, Integer> ids = new HashMap<>();
        private final Map<Integer, float[]> rows = new HashMap<>();
        private final List<String> seen = new CopyOnWriteArrayList<>();
        private final AtomicInteger feeds = new AtomicInteger();

        WireSource() {
            vocabulary.add("\n");
            for (char c = 32; c <= 126; c++) {
                vocabulary.add(String.valueOf(c));
            }
            vocabulary.addAll(List.of(" the", " cat", " dog", " ac", " wrote"));
            for (int i = 0; i < vocabulary.size(); i++) {
                ids.put(vocabulary.get(i), i);
            }
        }

        /** Sets the probabilities of the next tokens after a token. */
        WireSource after(String token, Map<String, Float> probabilities) {
            float[] row = new float[vocabulary.size()];
            probabilities.forEach((word, p) -> row[ids.get(word)] = p);
            rows.put(ids.get(token), row);
            return this;
        }

        /** The model that writes: I wrote the cat dog ac, then a full stop. */
        static WireSource standard() {
            return new WireSource().after("I", Map.of(" wrote", 0.9f)).after(" wrote", Map.of(" the", 0.5f))
                .after(" the", Map.of(" cat", 0.5f)).after(" cat", Map.of(" dog", 0.5f)).after(" dog", Map.of(" ac", 0.5f))
                .after(" ac", Map.of(".", 0.9f));
        }

        /** The model whose third word is too improbable: after the, cat 1e-4, then dog 1e-4. */
        static WireSource faint() {
            return new WireSource().after("I", Map.of(" wrote", 0.9f)).after(" wrote", Map.of(" the", 0.5f))
                .after(" the", Map.of(" cat", 1.0E-4f)).after(" cat", Map.of(" dog", 1.0E-4f))
                .after(" dog", Map.of(" ac", 0.5f)).after(" ac", Map.of(".", 0.9f));
        }

        @Override
        public long[] encode(String text) {
            List<Long> out = new ArrayList<>();
            int i = 0;
            while (i < text.length()) {
                int best = -1;
                int bestLength = 0;
                for (int v = 0; v < vocabulary.size(); v++) {
                    String w = vocabulary.get(v);
                    if (w.length() > bestLength && text.startsWith(w, i)) {
                        best = v;
                        bestLength = w.length();
                    }
                }
                if (best < 0) {
                    out.add(0L);
                    i++;
                } else {
                    out.add((long) best);
                    i += bestLength;
                }
            }
            long[] result = new long[out.size()];
            for (int k = 0; k < result.length; k++) {
                result[k] = out.get(k);
            }
            return result;
        }

        @Override
        public long newlineId() {
            return 0L;
        }

        @Override
        public int vocabularySize() {
            return vocabulary.size();
        }

        @Override
        public String word(int id) {
            return vocabulary.get(id);
        }

        @Override
        public float[] feed(long[] ids, int start) {
            feeds.incrementAndGet();
            StringBuilder text = new StringBuilder();
            for (long id : ids) {
                text.append(vocabulary.get((int) id));
            }
            seen.add(text.toString());
            float[] row = rows.get((int) ids[ids.length - 1]);
            if (row == null) {
                row = new float[vocabulary.size()];
                row[this.ids.get(".")] = 1f;
            }
            return row.clone();
        }

        @Override
        public long forwardCalls() {
            return feeds.get();
        }
    }

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private String savedSwitch;
    private int turnNo;

    /** The stand-in connection the chat of a test is opened and closed with; each test has its own instance of the class. */
    private final Object connection = new Object();

    @BeforeEach
    void setUp() {
        savedSwitch = System.getProperty(TranscriptStore.ENABLED_PROPERTY);
        System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        store = H2ExperienceStore.openMemory();
        lane = new TranscriptStore(store);
    }

    @AfterEach
    void tearDown() {
        if (savedSwitch == null) {
            System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        } else {
            System.setProperty(TranscriptStore.ENABLED_PROPERTY, savedSwitch);
        }
        store.close();
    }

    /** Puts one of his messages into the store the door reads. */
    private void said(String his) {
        turnNo++;
        assertEquals(TranscriptStore.Appended.STORED, lane.append(new TranscriptStore.Turn("s1", "k" + turnNo,
            T1.plusSeconds(turnNo), "claude-code", "turn", his, "an agent text", List.of())));
    }

    /** A door over the stand-in model with the chat opened; the caller closes the chat. */
    private CompletionDoor doorOver(WireSource source) {
        CompletionDoor door = new CompletionDoor(() -> lane, () -> List.of());
        door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
        door.chatOpened(connection);
        door.flagsChanged(connection, true, true);
        door.modelSlot().current(); // waits for the background load and its warm-up, so the count below starts after it
        source.feeds.set(0); // the warm-up of the chat opening is not a call of a request; count from here
        return door;
    }

    /** The params of a grey-text request: typed and before are the same text, no prefix. */
    private static ObjectNode wire(String typed, int requestId, Boolean stream) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", typed);
        params.put("typed", typed);
        params.put("requestId", requestId);
        if (stream != null) {
            params.put("stream", stream);
        }
        return params;
    }

    /** The result object of the door's answer. */
    private static JsonNode result(CompletionDoor door, ObjectNode params, Consumer<JsonRpcMessage> notifier) {
        return JSON.valueToTree(door.answer(1, params, Channel.HOST, notifier, null)).path("result");
    }

    /** The params of the notifications of one method, in order. */
    private static List<JsonNode> sent(List<JsonRpcMessage> notes, String method) {
        List<JsonNode> out = new ArrayList<>();
        for (JsonRpcMessage m : notes) {
            if (method.equals(m.getMethod())) {
                out.add(m.getParams());
            }
        }
        return out;
    }

    /** The word texts of the word notifications. */
    private static List<String> wordTexts(List<JsonRpcMessage> notes) {
        List<String> out = new ArrayList<>();
        sent(notes, WORD).forEach(p -> out.add(p.path("word").asText()));
        return out;
    }

    /** Streaming words after typed text ending in a blank: one notification per word, in order, with the blank rule. */
    @Test
    void aStreamingRequestSendsOneNotificationPerWordAndRepliesDone() {
        CompletionDoor door = doorOver(WireSource.standard());
        try {
            List<JsonRpcMessage> notes = new CopyOnWriteArrayList<>();
            JsonNode reply = result(door, wire("I wrote ", 5, null), notes::add);
            List<JsonNode> words = sent(notes, WORD);
            assertEquals(List.of("the", " cat", " dog", " ac"), wordTexts(notes), "" + notes);
            for (int i = 0; i < words.size(); i++) {
                assertEquals(5, words.get(i).path("requestId").asInt());
                assertEquals(i, words.get(i).path("index").asInt());
                assertEquals(i == words.size() - 1, words.get(i).path("last").asBoolean(), "last of word " + i);
            }
            assertTrue(reply.path("done").asBoolean(), "" + reply);
            assertEquals(5, reply.path("requestId").asInt());
            assertEquals("the cat dog ac", reply.path("phrase").asText());
        } finally {
            door.chatClosed(connection);
        }
    }

    /** Typed ending in letters: the rest of the first word with no blank, then the words with a blank. */
    @Test
    void lettersTypedGiveTheRestOfTheFirstWordWithNoBlank() {
        CompletionDoor door = doorOver(WireSource.standard());
        try {
            List<JsonRpcMessage> notes = new CopyOnWriteArrayList<>();
            ObjectNode params = wire("I wr", 2, null);
            params.put("before", "I ");
            params.put("prefix", "wr");
            JsonNode reply = result(door, params, notes::add);
            assertEquals(List.of("ote", " the", " cat", " dog", " ac"), wordTexts(notes), "" + notes);
            assertTrue(reply.path("done").asBoolean());
        } finally {
            door.chatClosed(connection);
        }
    }

    /** The model sees his last message, the agent's last answer and the typed text, a blank line apart. */
    @Test
    void theContextReachesTheModelAndTheCandidatesAreOnTypedAlone() {
        WireSource source = WireSource.standard();
        CompletionDoor door = doorOver(source);
        try {
            ObjectNode withContext = wire("I wrote ", 3, null);
            ObjectNode context = withContext.putObject("context");
            context.put("user", "Hello there");
            context.put("agent", "Fine thanks");
            JsonNode asked = result(door, withContext, null);
            String expected = "Hello there\n\nFine thanks\n\nI wrote";
            assertTrue(source.seen.stream().anyMatch(t -> t.startsWith(expected)), "the model saw " + source.seen);
            JsonNode alone = result(door, wire("I wrote ", 4, null), null);
            assertEquals(alone.path("candidates"), asked.path("candidates"), "candidates are on typed alone");
        } finally {
            door.chatClosed(connection);
        }
    }

    /** A field of the context left out is left out of the model text, with no stray blank line. */
    @Test
    void aMissingContextFieldIsLeftOut() {
        WireSource source = WireSource.standard();
        CompletionDoor door = doorOver(source);
        try {
            ObjectNode params = wire("I wrote ", 3, null);
            params.putObject("context").put("user", "Hello there");
            result(door, params, null);
            assertTrue(source.seen.stream().anyMatch(t -> t.startsWith("Hello there\n\nI wrote")), "the model saw " + source.seen);
        } finally {
            door.chatClosed(connection);
        }
    }

    /** A request without requestId answers candidates only: no phrase, no correction, no notification, no wire keys. */
    @Test
    void aRequestWithoutRequestIdAnswersCandidatesOnly() {
        said("the the the");
        CompletionDoor door = doorOver(WireSource.standard());
        try {
            List<JsonRpcMessage> notes = new CopyOnWriteArrayList<>();
            ObjectNode params = JSON.createObjectNode();
            params.put("before", "I wrote teh ");
            JsonNode reply = result(door, params, notes::add);
            assertTrue(reply.path("candidates").isArray(), "" + reply);
            assertFalse(reply.has("phrase"), "" + reply);
            assertFalse(reply.has("correction"), "" + reply);
            assertFalse(reply.has("requestId"), "" + reply);
            assertFalse(reply.has("done"), "" + reply);
            assertTrue(notes.isEmpty(), "" + notes);
        } finally {
            door.chatClosed(connection);
        }
    }

    /** Blocks the notifier on the word of the given index until released, and says when it is blocked. */
    private static final class Blocker implements Consumer<JsonRpcMessage> {
        final List<JsonRpcMessage> notes = new CopyOnWriteArrayList<>();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private final int blockAt;

        Blocker(int blockAt) {
            this.blockAt = blockAt;
        }

        @Override
        public void accept(JsonRpcMessage message) {
            notes.add(message);
            if (WORD.equals(message.getMethod()) && message.getParams().path("index").asInt() == blockAt) {
                entered.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    /** A request with stream false answers the whole phrase, sends nothing, and neither stops nor is stopped. */
    @Test
    void streamFalseAnswersThePhraseWithNoNotificationAndDoesNotStopTheStreamingOne() throws Exception {
        CompletionDoor door = doorOver(WireSource.standard());
        ExecutorService pool = Executors.newCachedThreadPool();
        Blocker older = new Blocker(1);
        try {
            Future<JsonNode> streaming = pool.submit(() -> result(door, wire("I wrote ", 10, null), older));
            assertTrue(older.entered.await(10, TimeUnit.SECONDS), "the streaming request must reach its second word");
            List<JsonRpcMessage> none = new CopyOnWriteArrayList<>();
            Future<JsonNode> whole = pool.submit(() -> result(door, wire("I wrote ", 1, false), none::add));
            Thread.sleep(300);
            older.release.countDown();
            JsonNode wholeReply = whole.get(10, TimeUnit.SECONDS);
            JsonNode streamingReply = streaming.get(10, TimeUnit.SECONDS);
            assertEquals("the cat dog ac", wholeReply.path("phrase").asText(), "" + wholeReply);
            assertTrue(wholeReply.path("done").asBoolean());
            assertEquals(1, wholeReply.path("requestId").asInt());
            assertTrue(none.isEmpty(), "stream false sends nothing: " + none);
            assertEquals(4, wordTexts(older.notes).size(), "stream false did not stop the streaming request");
            assertEquals("the cat dog ac", streamingReply.path("phrase").asText());
        } finally {
            older.release.countDown();
            pool.shutdownNow();
            door.chatClosed(connection);
        }
    }

    /** A newer streaming request does not stop a request with stream false. */
    @Test
    void aNewerStreamingRequestDoesNotStopAStreamFalseRequest() throws Exception {
        CompletionDoor door = doorOver(WireSource.standard());
        ExecutorService pool = Executors.newCachedThreadPool();
        Blocker holder = new Blocker(1);
        try {
            Future<JsonNode> first = pool.submit(() -> result(door, wire("I wrote ", 10, null), holder));
            assertTrue(holder.entered.await(10, TimeUnit.SECONDS));
            Future<JsonNode> whole = pool.submit(() -> result(door, wire("I wrote ", 1, false), null));
            Thread.sleep(300);
            Future<JsonNode> newer = pool.submit(() -> result(door, wire("I wrote ", 11, null), m -> { }));
            Thread.sleep(300);
            holder.release.countDown();
            assertEquals("the cat dog ac", whole.get(10, TimeUnit.SECONDS).path("phrase").asText());
            newer.get(10, TimeUnit.SECONDS);
            first.get(10, TimeUnit.SECONDS);
        } finally {
            holder.release.countDown();
            pool.shutdownNow();
            door.chatClosed(connection);
        }
    }

    /** A newer streaming request stops the older: the older replies done with fewer words and sends no more. */
    @Test
    void aNewerStreamingRequestStopsTheOlderOne() throws Exception {
        CompletionDoor door = doorOver(WireSource.standard());
        ExecutorService pool = Executors.newCachedThreadPool();
        Blocker older = new Blocker(1);
        List<JsonRpcMessage> newerNotes = new CopyOnWriteArrayList<>();
        try {
            Future<JsonNode> first = pool.submit(() -> result(door, wire("I wrote ", 20, null), older));
            assertTrue(older.entered.await(10, TimeUnit.SECONDS), "the older request must reach its second word");
            Future<JsonNode> second = pool.submit(() -> result(door, wire("I wrote ", 21, null), newerNotes::add));
            Thread.sleep(300);
            older.release.countDown();
            JsonNode secondReply = second.get(10, TimeUnit.SECONDS);
            JsonNode firstReply = first.get(10, TimeUnit.SECONDS);
            assertTrue(firstReply.path("done").asBoolean(), "" + firstReply);
            assertEquals(20, firstReply.path("requestId").asInt());
            assertEquals(2, wordTexts(older.notes).size(), "no word after the stop: " + older.notes);
            assertEquals("the cat", firstReply.path("phrase").asText());
            assertEquals("the cat dog ac", secondReply.path("phrase").asText());
            assertEquals(4, wordTexts(newerNotes).size());
        } finally {
            older.release.countDown();
            pool.shutdownNow();
            door.chatClosed(connection);
        }
    }

    /** A typo is told once, before the first word, by a correction notification; the words follow the corrected text. */
    @Test
    void aTypoIsToldByOneCorrectionNotificationBeforeTheFirstWord() {
        said("the the the");
        CompletionDoor door = doorOver(WireSource.standard());
        try {
            List<JsonRpcMessage> notes = new CopyOnWriteArrayList<>();
            JsonNode reply = result(door, wire("I wrote teh ", 5, null), notes::add);
            List<JsonNode> corrections = sent(notes, CORRECTION);
            assertEquals(1, corrections.size(), "" + notes);
            assertEquals(5, corrections.get(0).path("requestId").asInt());
            assertEquals("teh", corrections.get(0).path("from").asText());
            assertEquals("the", corrections.get(0).path("to").asText());
            assertEquals(CORRECTION, notes.get(0).getMethod(), "the correction comes before the first word");
            assertEquals(List.of("cat", " dog", " ac"), wordTexts(notes), "" + notes);
            assertFalse(reply.has("correction"), "" + reply);
            assertTrue(reply.path("done").asBoolean());
        } finally {
            door.chatClosed(connection);
        }
    }

    /** With the typo switch off, the same request makes no correction notification. */
    @Test
    void withTheTypoSwitchOffThereIsNoCorrection() {
        said("the the the");
        CompletionDoor door = doorOver(WireSource.standard());
        try {
            door.setTypoCorrection(false);
            List<JsonRpcMessage> notes = new CopyOnWriteArrayList<>();
            JsonNode reply = result(door, wire("I wrote teh ", 5, null), notes::add);
            assertTrue(sent(notes, CORRECTION).isEmpty(), "" + notes);
            assertFalse(reply.has("correction"), "" + reply);
            assertTrue(reply.path("done").asBoolean(), "the request is answered: " + reply);
        } finally {
            door.chatClosed(connection);
        }
    }

    /** Only blanks typed: no notification, the reply holds candidates, requestId and done, and the model is not asked. */
    @Test
    void aTypedOfOnlyBlanksAsksNoModelAndSendsNothing() {
        WireSource source = WireSource.standard();
        CompletionDoor door = doorOver(source);
        try {
            List<JsonRpcMessage> notes = new CopyOnWriteArrayList<>();
            JsonNode reply = result(door, wire("   ", 7, null), notes::add);
            assertTrue(notes.isEmpty(), "" + notes);
            List<String> keys = new ArrayList<>();
            reply.fieldNames().forEachRemaining(keys::add);
            assertEquals(new TreeSet<>(List.of("candidates", "requestId", "done")), new TreeSet<>(keys), "" + reply);
            assertTrue(reply.path("done").asBoolean());
            assertEquals(7, reply.path("requestId").asInt());
            assertEquals(0, source.feeds.get(), "the model saw a call");
        } finally {
            door.chatClosed(connection);
        }
    }

    /** With no notifier a streaming request sends nothing and its reply carries the whole phrase. */
    @Test
    void withNoNotifierTheReplyCarriesTheWholePhrase() {
        CompletionDoor door = doorOver(WireSource.standard());
        try {
            JsonNode reply = result(door, wire("I wrote ", 8, null), null);
            assertEquals("the cat dog ac", reply.path("phrase").asText(), "" + reply);
            assertTrue(reply.path("done").asBoolean());
            assertEquals(8, reply.path("requestId").asInt());
        } finally {
            door.chatClosed(connection);
        }
    }

    /** The stream sends every word the model has, a word under 1.0E-6 included, until a sentence end or the safety limit. */
    @Test
    void theStreamSendsEveryWordTheModelHasEvenUnderOneInAMillion() {
        CompletionDoor door = doorOver(WireSource.faint());
        try {
            List<JsonRpcMessage> notes = new CopyOnWriteArrayList<>();
            JsonNode reply = result(door, wire("I wrote ", 9, null), notes::add);
            assertTrue(wordTexts(notes).size() > 2, "the words under the threshold are sent too: " + notes);
            assertTrue(reply.path("done").asBoolean(), "" + reply);
            assertTrue(reply.path("phrase").asText().length() > "the cat".length(), "" + reply);
        } finally {
            door.chatClosed(connection);
        }
    }

    /** Through the server: the word notifications reach its output before the response with the same request id. */
    @Test
    void throughTheServerTheWordsReachTheOutputBeforeTheResponse() {
        List<JsonNode> out = new CopyOnWriteArrayList<>();
        CompletionDoor shared = CompletionDoor.shared();
        shared.modelSlot().install(() -> new CompletionModel(new ModelWords(WireSource.standard())));
        shared.chatOpened(connection);
        try {
            // The slot loads on its own thread; a request that arrives before the load ends is answered from the list alone, without
            // words (seen on a slow runner, run 52837928318). The load is started here and waited for, so the request meets a model.
            shared.modelSlot().chatOpened();
            assertTrue(shared.modelSlot().isLoaded(), "CONTROL: the model is loaded before the request");
            AcpServer server = new AcpServer((prompt, chunks) -> chunks.accept("ok"), List::of,
                message -> out.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
            server.receive(JsonRpcMessage.request(900, "_jawata/complete", wire("I wrote ", 5, null)), Channel.HOST);
            int responseAt = -1;
            int firstWordAt = -1;
            for (int i = 0; i < out.size(); i++) {
                JsonNode m = out.get(i);
                if (m.path("id").asInt(-1) == 900) {
                    responseAt = i;
                }
                if (WORD.equals(m.path("method").asText()) && firstWordAt < 0) {
                    firstWordAt = i;
                }
            }
            assertTrue(firstWordAt >= 0, "no word notification in " + out);
            assertTrue(responseAt > firstWordAt, "the response came before the first word: " + out);
            assertTrue(out.get(responseAt).path("result").path("done").asBoolean(), "" + out.get(responseAt));
            assertNotNull(out.get(responseAt).path("result").get("candidates"));
        } finally {
            shared.chatClosed(connection);
            shared.modelSlot().install(null);
        }
    }
}
