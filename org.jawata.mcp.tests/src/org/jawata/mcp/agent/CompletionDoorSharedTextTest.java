package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step 3.6 W4 speed fix: a candidate request asks the model with the same text as the phrase request of the same typed
 * text, so the model's token sequence is shared and the letters typed are the only tokens fed again.
 */
class CompletionDoorSharedTextTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * A stand-in language model that tokenises a text by its words, gives every token the same low probability, and
     * counts the ids it is fed: each forward step is one id from the start the model is given on. A test double only.
     */
    private static final class TokenCountingSource implements LogitSource {
        private static final String[] WORDS = {"the", "actually", "this", "and"};
        private long fedIds;
        private long[] lastFed = new long[0];

        /** The ids of a text: one id per word, the same for the same word; none for a blank text. */
        @Override
        public long[] encode(String text) {
            String trimmed = text == null ? "" : text.trim();
            if (trimmed.isEmpty()) {
                return new long[0];
            }
            String[] words = trimmed.split("\\s+");
            long[] ids = new long[words.length];
            for (int i = 0; i < words.length; i++) {
                ids[i] = 2L + (words[i].hashCode() & 0x3fffffff) % 100000L;
            }
            return ids;
        }

        /** The id of the newline token, which the model reads for a text without tokens. */
        @Override
        public long newlineId() {
            return 1L;
        }

        /** The number of tokens the stand-in knows. */
        @Override
        public int vocabularySize() {
            return WORDS.length;
        }

        /** The text of one token of the stand-in's vocabulary. */
        @Override
        public String word(int id) {
            return WORDS[id];
        }

        /** Counts the forward steps from the start on, and remembers the ids fed; the probabilities are low on purpose. */
        @Override
        public float[] feed(long[] ids, int start) {
            fedIds += ids.length - start;
            lastFed = ids;
            return new float[] {0.01f, 0.01f, 0.01f, 0.01f};
        }

        /** The number of forward steps taken so far. */
        @Override
        public long forwardCalls() {
            return fedIds;
        }
    }

    /** The stand-in connection the chats of these tests are opened and closed for. */
    private static final Object CONNECTION = new Object();

    /** A door with the counting stand-in installed as its model and the chat opened; the caller closes the chat. */
    private static CompletionDoor doorWithModel(TokenCountingSource source) {
        CompletionDoor door = new CompletionDoor(() -> null, () -> List.of());
        door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
        door.chatOpened(CONNECTION);
        return door;
    }

    /** The context of a request: a user text and an agent text, as the chat sends them. */
    private static ObjectNode context() {
        ObjectNode context = JSON.createObjectNode();
        context.put("user", "Synthetic question about a note");
        context.put("agent", "Synthetic reply to the note");
        return context;
    }

    /** Answers a candidate request (no requestId) with the given before, prefix and optional context. */
    private static JsonNode candidateRequest(CompletionDoor door, String before, String prefix, ObjectNode context) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", before);
        params.put("prefix", prefix);
        if (context != null) {
            params.set("context", context);
        }
        return (JsonNode) door.answer(1, params, Channel.HOST).getResult();
    }

    /** Answers a non-streaming phrase request of the typed text with the given context. */
    private static void phraseRequest(CompletionDoor door, String typed, ObjectNode context) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", typed);
        params.put("typed", typed);
        params.put("requestId", 2);
        params.put("stream", false);
        params.set("context", context);
        door.answer(2, params, Channel.HOST);
    }

    /**
     * The phrase request of the typed text after a candidate request of the same text feeds the model only the letters
     * typed on, because the candidate asked the model with the same token sequence (context first, then the text).
     */
    @Test
    void aPhraseAfterACandidateOfTheSameTextFeedsOnlyTheTypedLetters() {
        TokenCountingSource source = new TokenCountingSource();
        CompletionDoor door = doorWithModel(source);
        try {
            candidateRequest(door, "This is ", "ac", context());
            long afterCandidate = source.forwardCalls();
            phraseRequest(door, "This is ac", context());
            long fedByPhrase = source.forwardCalls() - afterCandidate;
            assertTrue(fedByPhrase <= 3,
                "the phrase after the candidate of the same text fed " + fedByPhrase + " tokens; the letters and a small constant are 3");
        } finally {
            door.chatClosed(CONNECTION);
        }
    }

    /**
     * A candidate request without context asks the model with the text alone: the model is fed the ids of before only.
     */
    @Test
    void aCandidateWithoutContextAsksTheModelWithTheTextAlone() {
        TokenCountingSource source = new TokenCountingSource();
        CompletionDoor door = doorWithModel(source);
        try {
            candidateRequest(door, "This is ", "ac", null);
            assertArrayEquals(source.encode("This is "), source.lastFed,
                "a candidate without context is fed the ids of its before text alone");
        } finally {
            door.chatClosed(CONNECTION);
        }
    }
}
