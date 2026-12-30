package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step W4 timing log: each completion request that is not an error writes one {@code complete-timing} line, read here
 * through the door's last line and line count, with the figures of the request's own work under the model lock.
 */
class CompletionDoorTimingLogTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final List<String> NUMBERS = List.of("arrived", "correction-ready", "lock-acquired", "first-word",
        "done", "context-ids");

    /**
     * A stand-in next-token model that counts the ids it is fed: one id per character of the text, and the feed counts
     * the ids from the start it is given to the end, as the real model does. A test double only.
     */
    private static final class IdCountingSource implements LogitSource {
        private static final String[] WORDS = {"\n", " form", " from", " is", "."};
        private final AtomicLong fed = new AtomicLong();

        @Override
        public long[] encode(String text) {
            long[] ids = new long[text.length()];
            for (int i = 0; i < ids.length; i++) {
                ids[i] = text.charAt(i) % WORDS.length;
            }
            return ids;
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
            fed.addAndGet(ids.length - start);
            float[] probs = new float[WORDS.length];
            Arrays.fill(probs, 0.5f);
            return probs;
        }

        @Override
        public long forwardCalls() {
            return fed.get();
        }
    }

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private String savedSwitch;
    private int turnNo;
    /** The stand-in connection whose chat a test opens and closes. */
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

    /** Puts one of his messages into the store the door reads, so the words of it are known. */
    private void said(String his) {
        turnNo++;
        assertEquals(TranscriptStore.Appended.STORED, lane.append(new TranscriptStore.Turn("s1", "k" + turnNo,
            java.time.Instant.parse("2026-12-27T10:00:00Z").plusSeconds(turnNo), "claude-code", "turn", his,
            "an agent text", List.of())));
    }

    /** A door over the counting stand-in model with the chat opened; the caller closes the chat. */
    private CompletionDoor doorOver(IdCountingSource source) {
        CompletionDoor door = new CompletionDoor(() -> lane, () -> List.of());
        door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
        door.chatOpened(connection);
        door.flagsChanged(connection, true, true);
        door.modelSlot().current(); // waits for the background load and its warm-up, so a request starts after it
        return door;
    }

    /** A streaming request with a requestId: the typed text is the whole input up to the caret. */
    private static ObjectNode ask(long requestId, String typed) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", typed);
        params.put("typed", typed);
        params.put("requestId", requestId);
        return params;
    }

    /** The figures of one line, keyed by name, after checking its prefix and that every figure is a whole number. */
    private static Map<String, String> fieldsOf(String line) {
        assertTrue(line != null, "the door wrote no timing line");
        String[] parts = line.split(" ");
        assertEquals("complete-timing", parts[0], line);
        Map<String, String> fields = new HashMap<>();
        for (int i = 1; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            fields.put(parts[i].substring(0, eq), parts[i].substring(eq + 1));
        }
        for (String name : NUMBERS) {
            assertTrue(fields.get(name) != null && fields.get(name).matches("-?\\d+"),
                name + " must be a whole number in " + line);
        }
        return fields;
    }

    private static long number(Map<String, String> fields, String name) {
        return Long.parseLong(fields.get(name));
    }

    @Test
    void aStreamingRequestWritesOneLineWithItsOwnFigures() {
        IdCountingSource source = new IdCountingSource();
        CompletionDoor door = doorOver(source);
        try {
            long fedBefore = source.fed.get();
            door.answer(1, ask(7, "This is "), Channel.HOST, message -> { }, null);
            long fedForIt = source.fed.get() - fedBefore;

            assertEquals(1, door.timingLineCount(), "one request writes one line");
            Map<String, String> fields = fieldsOf(door.lastTimingLine());
            assertEquals("7", fields.get("request"));
            assertEquals("phrase", fields.get("kind"));
            assertTrue(number(fields, "first-word") >= 0 && number(fields, "first-word") <= number(fields, "done"),
                "the first word is sent before the end: " + door.lastTimingLine());
            assertTrue(number(fields, "lock-acquired") <= number(fields, "done"), door.lastTimingLine());
            assertTrue(fedForIt > 0, "the first request feeds the whole text");
            assertEquals(fedForIt, number(fields, "context-ids"), "the ids the stand-in was fed for this request");
        } finally {
            door.chatClosed(connection);
        }
    }

    @Test
    void aCandidateRequestWithoutRequestIdWritesRequestNone() {
        IdCountingSource source = new IdCountingSource();
        CompletionDoor door = doorOver(source);
        try {
            ObjectNode params = JSON.createObjectNode();
            params.put("before", "This is ");
            params.put("prefix", "");
            door.answer(2, params, Channel.HOST);

            assertEquals(1, door.timingLineCount());
            Map<String, String> fields = fieldsOf(door.lastTimingLine());
            assertEquals("none", fields.get("request"));
            assertEquals("candidates", fields.get("kind"));
            assertEquals(-1, number(fields, "first-word"), "a candidate request sends no word");
        } finally {
            door.chatClosed(connection);
        }
    }

    @Test
    void aRequestOfOnlyBlanksAsksNoModelAndWritesNoContext() {
        IdCountingSource source = new IdCountingSource();
        CompletionDoor door = doorOver(source);
        try {
            door.answer(5, ask(5, "   "), Channel.HOST, message -> { }, null);

            Map<String, String> fields = fieldsOf(door.lastTimingLine());
            assertEquals(-1, number(fields, "context-ids"), "the model was fed nothing: " + door.lastTimingLine());
            assertEquals(-1, number(fields, "first-word"), door.lastTimingLine());
        } finally {
            door.chatClosed(connection);
        }
    }

    @Test
    void aTypoIsCorrectedBeforeTheModelAndItsTimeIsWritten() {
        said("the the the");
        IdCountingSource source = new IdCountingSource();
        CompletionDoor door = new CompletionDoor(() -> lane, () -> List.of());
        door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
        door.chatOpened(connection);
        try {
            door.answer(3, ask(3, "I would like to zebr teh "), Channel.HOST, message -> { }, null);

            Map<String, String> fields = fieldsOf(door.lastTimingLine());
            assertTrue(number(fields, "correction-ready") >= 0,
                "rule one was asked for the typed teh: " + door.lastTimingLine());
        } finally {
            door.chatClosed(connection);
        }
    }

    @Test
    void aRequestThatAsksNoCorrectionWritesMinusOne() {
        IdCountingSource source = new IdCountingSource();
        CompletionDoor door = doorOver(source);
        try {
            ObjectNode params = JSON.createObjectNode();
            params.put("before", "This is ");
            params.put("prefix", "");
            door.answer(4, params, Channel.HOST);

            Map<String, String> fields = fieldsOf(door.lastTimingLine());
            assertEquals(-1, number(fields, "correction-ready"), "a candidate request asks no correction");
        } finally {
            door.chatClosed(connection);
        }
    }

    @Test
    void anErrorResponseWritesNoLine() {
        IdCountingSource source = new IdCountingSource();
        CompletionDoor door = doorOver(source);
        try {
            ObjectNode params = JSON.createObjectNode();
            params.put("before", 7);
            door.answer(6, params, Channel.HOST);

            assertEquals(0, door.timingLineCount(), "an error response writes no line");
            assertNull(door.lastTimingLine());
        } finally {
            door.chatClosed(connection);
        }
    }

    @Test
    void twoRequestsInARowWriteTwoLinesAndTheSecondFeedsLess() {
        IdCountingSource source = new IdCountingSource();
        CompletionDoor door = doorOver(source);
        try {
            door.answer(1, ask(1, "This is "), Channel.HOST, message -> { }, null);
            Map<String, String> first = fieldsOf(door.lastTimingLine());
            door.answer(2, ask(2, "This is a"), Channel.HOST, message -> { }, null);
            Map<String, String> second = fieldsOf(door.lastTimingLine());

            assertEquals(2, door.timingLineCount(), "two requests write two lines");
            assertEquals("1", first.get("request"));
            assertEquals("2", second.get("request"));
            assertTrue(number(second, "context-ids") > 0, door.lastTimingLine());
            assertTrue(number(second, "context-ids") < number(first, "context-ids"),
                "the model feeds only the new ids: " + number(second, "context-ids") + " against "
                    + number(first, "context-ids"));
        } finally {
            door.chatClosed(connection);
        }
    }
}
