package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step 3.6 W1 of stage 3: rule one of the typo correction is sent before the model lock is taken. A typed word that is
 * not a known word and has one clear fix is corrected at the space after it while an older streaming request still
 * holds the model inside a model step; the correction notification of the newer request arrives during that hold.
 */
class CompletionDoorTypoDelayTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Instant T1 = Instant.parse("2026-12-27T10:00:00Z");

    /**
     * A stand-in next-token model giving every token the same probability. It counts its feeds, and it holds the first
     * feed (made by the older request, inside the model lock) on a latch that the test releases; a test double only.
     */
    private static final class HoldingSource implements LogitSource {
        private static final String[] WORDS = {"\n", " form", " from", " is", "."};
        private final AtomicInteger feeds = new AtomicInteger();
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean holdNext;

        @Override
        public long[] encode(String text) {
            int id = Arrays.asList(WORDS).indexOf(text);
            return new long[] {id < 0 ? 0L : id};
        }

        @Override
        public long newlineId() {
            return 0L;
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
            feeds.incrementAndGet();
            if (holdNext) {
                holdNext = false;
                entered.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            float[] probs = new float[WORDS.length];
            Arrays.fill(probs, 0.5f);
            return probs;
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

    /** Puts one of his messages into the store the door reads, so the words of it are known. */
    private void said(String his) {
        turnNo++;
        assertEquals(TranscriptStore.Appended.STORED, lane.append(new TranscriptStore.Turn("s1", "k" + turnNo,
            T1.plusSeconds(turnNo), "claude-code", "turn", his, "an agent text", List.of())));
    }

    private CompletionDoor door() {
        return new CompletionDoor(() -> lane, () -> List.of());
    }

    /** A streaming request of the person's channel: the typed text is the whole input up to the caret. */
    private static ObjectNode ask(long requestId, String typed) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", typed);
        params.put("typed", typed);
        params.put("requestId", requestId);
        return params;
    }

    /** The stand-in connection the chats of these tests are opened and closed for. */
    private static final Object CONNECTION = new Object();

    /** Installs a model over the given words and opens the chat; the caller closes the chat. */
    private static void openModel(CompletionDoor door, ModelWords words) {
        door.modelSlot().install(() -> new CompletionModel(words));
        door.chatOpened(CONNECTION);
        door.modelSlot().current(); // waits for the background load and its warm-up, which must not meet the held feed
    }

    /**
     * Rule one is sent while an older request holds the model: the newer request's notification for teh to the arrives
     * before the older request's model step is released.
     */
    @Test
    void theCorrectionOfATypedWordArrivesWhileAnOlderRequestHoldsTheModel() throws Exception {
        said("the the the");
        CompletionDoor door = door();
        HoldingSource source = new HoldingSource();
        openModel(door, new ModelWords(source));
        source.holdNext = true; // the next feed is the older request's, not the warm-up of the chat opening
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            pool.submit(() -> door.answer(1, ask(1, "I would like to zebr "), Channel.HOST, m -> { }, null));
            assertTrue(source.entered.await(5, TimeUnit.SECONDS), "the older request reached its first model step");
            BlockingQueue<JsonNode> notes = new LinkedBlockingQueue<>();
            pool.submit(() -> door.answer(2, ask(2, "I would like to zebr teh "), Channel.HOST,
                m -> notes.add(JSON.valueToTree(m)), null));
            JsonNode correction = null;
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (correction == null && System.nanoTime() < until) {
                JsonNode note = notes.poll(until - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (note != null && "_jawata/complete/correction".equals(note.path("method").asText())) {
                    correction = note;
                }
            }
            assertNotNull(correction, "the correction of teh arrived within 5 seconds while the older request holds the model");
            assertEquals("teh", correction.path("params").path("from").asText());
            assertEquals("the", correction.path("params").path("to").asText());
        } finally {
            source.release.countDown();
            pool.shutdownNow();
            door.chatClosed(CONNECTION);
        }
    }
}
