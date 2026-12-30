package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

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
 * Step 3.6 W29: the door corrects a typed word at the space after it. A request whose text ends in one space after a
 * word of letters answers a {@code correction} object, and the candidates and the phrase on the corrected text; a
 * stand-in model gives the first-token probabilities of two neighbours.
 */
class CompletionDoorTypoTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Instant T1 = Instant.parse("2026-12-27T10:00:00Z");

    /** A stand-in next-token model: probabilities of two set words, the rest 0.5; a test double only. */
    private static final class BiasedSource implements LogitSource {
        private static final String[] WORDS = {"\n", " form", " from", " is", "."};
        private final float formProbability;
        private final float fromProbability;
        private long calls;

        BiasedSource(float formProbability, float fromProbability) {
            this.formProbability = formProbability;
            this.fromProbability = fromProbability;
        }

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
            calls++;
            float[] probs = new float[WORDS.length];
            Arrays.fill(probs, 0.5f);
            probs[1] = formProbability;
            probs[2] = fromProbability;
            return probs;
        }

        @Override
        public long forwardCalls() {
            return calls;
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

    /** Puts one of his messages into the store the door reads. */
    private void said(String his) {
        turnNo++;
        assertEquals(TranscriptStore.Appended.STORED, lane.append(new TranscriptStore.Turn("s1", "k" + turnNo,
            T1.plusSeconds(turnNo), "claude-code", "turn", his, "an agent text", List.of())));
    }

    private CompletionDoor door(List<String> names) {
        return new CompletionDoor(() -> lane, () -> names);
    }

    /** The result object the door answers for a request from the person's channel. */
    private static JsonNode answer(CompletionDoor door, String before, String prefix) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", before);
        params.put("typed", before);
        params.put("requestId", 1);
        if (prefix != null) {
            params.put("prefix", prefix);
        }
        // 28i 3.6 W31: the correction is a notification of the streaming request; it is put back into the result as {typed, replacement} for the asserts
        var notes = JSON.createArrayNode();
        var result = (ObjectNode) JSON.valueToTree(door.answer(1, params, Channel.HOST, m -> notes.add(JSON.valueToTree(m)), null)).path("result").deepCopy();
        for (JsonNode note : notes) {
            if ("_jawata/complete/correction".equals(note.path("method").asText())) {
                ObjectNode correction = result.putObject("correction");
                correction.put("typed", note.path("params").path("from").asText());
                correction.put("replacement", note.path("params").path("to").asText());
            }
        }
        return result;
    }

    /** The stand-in connection the chats of these tests are opened and closed for. */
    private static final Object CONNECTION = new Object();

    /** Installs a model over the given words and opens the chat; the caller closes the chat. */
    private static void openModel(CompletionDoor door, ModelWords words) {
        door.modelSlot().install(() -> new CompletionModel(words));
        door.chatOpened(CONNECTION);
    }

    /** Rule one with a model loaded: teh becomes the at the space, and the candidates and phrase are on the corrected text. */
    @Test
    void tehIsCorrectedToTheWithTheAnswerOnTheCorrectedText() {
        said("the the the");
        CompletionDoor door = door(List.of());
        openModel(door, new ModelWords(new BiasedSource(0.5f, 0.5f)));
        try {
            JsonNode corrected = answer(door, "I wrote teh ", null);
            assertEquals("teh", corrected.path("correction").path("typed").asText(), "" + corrected);
            assertEquals("the", corrected.path("correction").path("replacement").asText(), "" + corrected);
            JsonNode onThe = answer(door, "I wrote the ", null);
            assertEquals(onThe.path("candidates"), corrected.path("candidates"), "candidates on the corrected text");
            assertEquals(onThe.path("phrase"), corrected.path("phrase"), "phrase on the corrected text");
        } finally {
            door.chatClosed(CONNECTION);
        }
    }

    /** A correct word at the space gives no correction key. */
    @Test
    void aCorrectWordGivesNoCorrection() {
        said("the the the");
        CompletionDoor door = door(List.of());
        assertFalse(answer(door, "I wrote the ", null).has("correction"));
    }

    /** With the switch off, the same request as teh gives no correction. */
    @Test
    void withTheSwitchOffTehGivesNoCorrection() {
        said("the the the");
        CompletionDoor door = door(List.of());
        door.setTypoCorrection(false);
        assertFalse(answer(door, "I wrote teh ", null).has("correction"));
    }

    /** A project name, typed at the space, is never corrected. */
    @Test
    void aProjectNameGivesNoCorrection() {
        said("the the the");
        CompletionDoor door = door(List.of("teh"));
        assertFalse(answer(door, "I wrote teh ", null).has("correction"));
    }

    /** A request with letters typed (a prefix) never gets a correction. */
    @Test
    void aRequestWithAPrefixGivesNoCorrection() {
        said("the the the");
        CompletionDoor door = door(List.of());
        assertFalse(answer(door, "I wrote teh", "teh").has("correction"));
    }

    /**
     * Rule two: a known word is corrected to the neighbour the model makes 20000 times more likely, after the word start
     * of the same context was asked, and the model is asked for no further scores at the space.
     */
    @Test
    void aKnownWordIsCorrectedAtTheSpaceWithNoExtraModelScore() {
        CompletionDoor door = door(List.of());
        ModelWords words = new ModelWords(new BiasedSource(1.0f, 20000f));
        openModel(door, words);
        try {
            answer(door, "I came ", null);
            said("form form form from from from");
            door.connectionOpened();
            int scoresBefore = words.scorerForwardCalls();
            JsonNode corrected = answer(door, "I came form ", null);
            assertEquals("from", corrected.path("correction").path("replacement").asText(), "" + corrected);
            assertEquals(scoresBefore, words.scorerForwardCalls(), "no extra model score at the space");
        } finally {
            door.chatClosed(CONNECTION);
        }
    }

    /** The same known word at a ratio of 5000 is not corrected. */
    @Test
    void aKnownWordAtRatio5000IsNotCorrected() {
        CompletionDoor door = door(List.of());
        openModel(door, new ModelWords(new BiasedSource(1.0f, 5000f)));
        try {
            answer(door, "I came ", null);
            said("form form form from from from");
            door.connectionOpened();
            assertFalse(answer(door, "I came form ", null).has("correction"));
        } finally {
            door.chatClosed(CONNECTION);
        }
    }

    /** A known word whose context was never asked at a word start is not corrected, and the check feeds the model nothing. */
    @Test
    void aKnownWordWhoseContextWasNeverAskedIsNotCorrectedAndTheCheckFeedsNothing() {
        said("form form form from from from");
        CompletionDoor door = door(List.of());
        ModelWords words = new ModelWords(new BiasedSource(1.0f, 20000f));
        openModel(door, words);
        try {
            assertFalse(answer(door, "I came form ", null).has("correction"));
            assertEquals(0, words.scorerForwardCalls(), "the check asked the model for a score");
        } finally {
            door.chatClosed(CONNECTION);
        }
    }

    /** With no model loaded, a rule-two case is not corrected and rule one still corrects teh. */
    @Test
    void withNoModelRuleTwoIsNotAppliedAndRuleOneStillCorrects() {
        said("the the the form form form from from from");
        CompletionDoor door = door(List.of());
        assertFalse(answer(door, "I came form ", null).has("correction"));
        assertEquals("the", answer(door, "I wrote teh ", null).path("correction").path("replacement").asText());
    }
}
