package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

/**
 * Step 3.6 W31: {@link ModelWords#streamFrom} hands the words of a phrase one by one, as soon as each is chosen: the same
 * words as {@code phraseFrom}, the flag of the word that ends the sentence or reaches the safety limit, the stop asked by
 * the receiver or by the superseded flag, and the running product of the first-token probabilities.
 */
class ModelWordsStreamTest {

    /** The words, confidences and last flags a sink has been handed. */
    private static final class Recorder implements ModelWords.WordSink {
        final List<String> words = new ArrayList<>();
        final List<Double> confidences = new ArrayList<>();
        final List<Boolean> lasts = new ArrayList<>();

        @Override
        public boolean accept(String word, double confidence, boolean last) {
            words.add(word);
            confidences.add(confidence);
            lasts.add(last);
            return true;
        }
    }

    /** A model that says the, cat, dog, ac and then a full stop. */
    private static SyntheticModel fourWords() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" dog", 0.5f));
        m.after(" dog", Map.of(" ac", 0.5f));
        m.after(" ac", Map.of(".", 0.9f));
        return m;
    }

    /** A model that alternates the and cat and never ends a sentence. */
    private static SyntheticModel endless() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" the", 0.5f));
        return m;
    }

    /** A model whose phrase for the prefix ac is actually, the, cat. */
    private static SyntheticModel prefixed() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of("ac", 0.6f, "act", 0.1f, "a", 0.2f));
        m.after("ac", Map.of("tually", 0.9f));
        m.after("tually", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(".", 0.9f));
        return m;
    }

    /** The streamed words are the words of the phrase, in the same order, with and without typed letters. */
    @Test
    void theStreamHandsTheSameWordsAsThePhraseInTheSameOrder() {
        Recorder none = new Recorder();
        int n = new ModelWords(fourWords()).streamFrom("", "", () -> false, none);
        assertEquals(new ModelWords(fourWords()).phraseFrom("", "").words(), none.words);
        assertEquals(none.words.size(), n);
        Recorder typed = new Recorder();
        int k = new ModelWords(prefixed()).streamFrom("", "ac", () -> false, typed);
        assertEquals(new ModelWords(prefixed()).phraseFrom("", "ac").words(), typed.words);
        assertEquals(List.of("actually", "the", "cat"), typed.words);
        assertEquals(3, k);
    }

    /** The last flag is true on exactly the word whose following token ends the sentence, and the stream ends there. */
    @Test
    void lastIsTrueOnExactlyTheWordBeforeTheSentenceEnd() {
        Recorder r = new Recorder();
        int n = new ModelWords(fourWords()).streamFrom("", "", () -> false, r);
        assertEquals(List.of(false, false, false, true), r.lasts);
        assertEquals(4, n);
    }

    /** With no sentence end the safety-limit-th word is the last one and the count is the safety limit. */
    @Test
    void lastIsTrueOnTheSafetyLimitWordWhenNoSentenceEndComes() {
        Recorder r = new Recorder();
        int n = new ModelWords(endless()).streamFrom("", "", () -> false, r);
        assertEquals(ModelWords.SAFETY_LIMIT_WORDS, n);
        assertEquals(ModelWords.SAFETY_LIMIT_WORDS, r.words.size());
        assertTrue(r.lasts.get(ModelWords.SAFETY_LIMIT_WORDS - 1));
        assertFalse(r.lasts.subList(0, ModelWords.SAFETY_LIMIT_WORDS - 1).contains(true));
    }

    /** A sink that answers false stops the stream after the word it refused and nothing more is computed. */
    @Test
    void aSinkThatAnswersFalseStopsTheStreamAndNothingMoreIsComputed() {
        SyntheticModel m = fourWords();
        List<String> got = new ArrayList<>();
        long[] callsAtRefusal = new long[1];
        int n = new ModelWords(m).streamFrom("", "", () -> false, (w, c, last) -> {
            got.add(w);
            callsAtRefusal[0] = m.forwardCalls();
            return got.size() < 2;
        });
        assertEquals(2, n);
        assertEquals(List.of("the", "cat"), got);
        assertEquals(callsAtRefusal[0], m.forwardCalls());
    }

    /** A superseded flag set after the second word stops the stream: no third word is handed over. */
    @Test
    void aSupersededFlagSetAfterTheSecondWordStopsTheStream() {
        AtomicBoolean superseded = new AtomicBoolean();
        List<String> got = new ArrayList<>();
        int n = new ModelWords(fourWords()).streamFrom("", "", superseded::get, (w, c, last) -> {
            got.add(w);
            if (got.size() == 2) {
                superseded.set(true);
            }
            return true;
        });
        assertEquals(2, n);
        assertEquals(List.of("the", "cat"), got);
    }

    /** The confidence handed with each word is the running product of the first-token probabilities. */
    @Test
    void theConfidenceOfEachWordIsTheRunningProduct() {
        Recorder r = new Recorder();
        new ModelWords(fourWords()).streamFrom("", "", () -> false, r);
        assertEquals(List.of(0.5, 0.25, 0.125, 0.0625), r.confidences);
        assertEquals(new ModelWords(fourWords()).phraseFrom("", "").confidence(), r.confidences.get(3), 1e-12);
    }
}
