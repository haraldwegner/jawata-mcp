package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The model-backed word suggester, checked on a synthetic model whose next-token probabilities are set by hand.
 * The vocabulary: the newline, the letters a to z as tokens, a space, the tokens ac, act and tually, the spaced
 * tokens the, cat, dog and ac, and the full stop, the exclamation mark and the question mark.
 */
class ModelWordsTest {

    /**
     * The vocabulary of the synthetic model, in token-id order.
     *
     * @return the words of the vocabulary
     */
    static List<String> vocabulary() {
        List<String> v = new ArrayList<>();
        v.add("\n");
        for (char c = 'a'; c <= 'z'; c++) {
            v.add(String.valueOf(c));
        }
        v.addAll(List.of(" ", "ac", "act", "tually", " the", " cat", " dog", " ac", ".", "!", "?"));
        return v;
    }

    /**
     * Candidates for the prefix "ac" are the words whose first token is consistent with it, best first, each continued
     * greedily; "actually" is "ac" then "tually", and the limit cuts the list.
     */
    @Test
    void candidatesOfAPrefixAreConsistentBestFirstAndContinued() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        m.after("\n", Map.of("ac", 0.6f, "act", 0.1f, "a", 0.2f));
        m.after("ac", Map.of("tually", 0.9f));
        ModelWords words = new ModelWords(m);
        assertEquals(List.of("actually", "act"), words.candidates("", "ac", 5));
        assertEquals(List.of("actually"), words.candidates("", "ac", 1));
    }

    /**
     * Candidates for the empty prefix are the best whole next words, the spaced first tokens by their probability.
     */
    @Test
    void candidatesOfTheEmptyPrefixAreTheBestWholeNextWords() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        m.after("\n", Map.of(" the", 0.5f, " cat", 0.25f, " ac", 0.125f));
        ModelWords words = new ModelWords(m);
        assertEquals(List.of("the", "cat"), words.candidates("", "", 2));
    }

    /**
     * A continuation takes at most six extra tokens: "a" followed by the chain b to g is "abcdefg", never longer.
     */
    @Test
    void aContinuationStopsAfterSixExtraTokens() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        m.after("\n", Map.of("a", 0.9f));
        for (char c = 'a'; c < 'h'; c++) {
            m.after(String.valueOf(c), Map.of(String.valueOf((char) (c + 1)), 0.9f));
        }
        List<String> got = new ModelWords(m).candidates("", "a", 10);
        assertTrue(got.contains("abcdefg"), got.toString());
        for (String w : got) {
            assertTrue(w.length() <= 7, w);
        }
    }

    /**
     * A phrase has at most forty words (the safety limit), and its confidence is the product of the first-token probabilities
     * of its words (0.5 to the fortieth power here).
     */
    @Test
    void aPhraseHasAtMostFortyWordsAndItsConfidenceIsTheProductOfItsFirstProbabilities() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" the", 0.5f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "");
        List<String> expected = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) {
            expected.add(i % 2 == 0 ? "the" : "cat");
        }
        assertEquals(expected, p.words());
        assertEquals(Math.pow(0.5, 40), p.confidence(), 1e-15);
    }

    /**
     * A phrase stops after a word whose next most probable token is a full stop: here after "the", so it has one word.
     */
    @Test
    void aPhraseStopsAfterAWordBeforeASentenceEnd() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(".", 0.5f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "");
        assertEquals(List.of("the"), p.words());
        assertEquals(0.5, p.confidence(), 1e-9);
    }

    /**
     * A second ask for the same context feeds the model only the ids from its last position on: one id here, where the
     * first ask fed the four ids of "the cat".
     */
    @Test
    void aSecondAskForTheSameContextFeedsFewerIds() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        ModelWords words = new ModelWords(m);
        words.candidates("the cat", "", 1);
        assertEquals(4, m.fedCount(0));
        int secondAsk = m.feeds().size();
        words.candidates("the cat", "", 1);
        assertEquals(1, m.fedCount(secondAsk));
    }

    /**
     * A context longer than 1000 tokens is fed as its last 1000 ids.
     */
    @Test
    void aContextLongerThan1000TokensIsCutToItsLast1000Ids() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        String before = "a".repeat(1500);
        long[] all = m.encode(before);
        new ModelWords(m).candidates(before, "", 1);
        long[] fed = m.feeds().get(0);
        assertEquals(1000, fed.length);
        assertArrayEquals(Arrays.copyOfRange(all, 500, 1500), fed);
    }

    /**
     * A text that extends an earlier one asks the model to encode only the new part, and the ids fed equal the encoding
     * of the whole text.
     */
    @Test
    void aTextThatExtendsAnEarlierOneEncodesOnlyItsNewPart() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        ModelWords words = new ModelWords(m);
        words.candidates("the cat dog", "", 1);
        int asked = m.encodedTexts().size();
        int feedBase = m.feeds().size();
        words.candidates("the cat dog bird", "", 1);
        List<String> newAsks = m.encodedTexts().subList(asked, m.encodedTexts().size());
        assertEquals(" bird", newAsks.get(0));
        assertFalse(newAsks.contains("the cat dog"));
        long[] whole = m.encode("the cat dog bird");
        assertArrayEquals(whole, m.feeds().get(feedBase));
    }

    /**
     * A prefix that no token is consistent with gives an empty list of candidates and no phrase.
     */
    @Test
    void aPrefixNoTokenIsConsistentWithGivesNothing() {
        SyntheticModel m = new SyntheticModel(vocabulary());
        ModelWords words = new ModelWords(m);
        assertEquals(List.of(), words.candidates("", "9", 3));
        assertNull(words.phraseFrom("", "9"));
    }
}
