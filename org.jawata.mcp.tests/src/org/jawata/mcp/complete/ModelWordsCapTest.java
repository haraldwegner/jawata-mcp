package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Step 3.6 W27: the grey phrase is at most forty words. A stand-in model that never ends a sentence gives the cap as the
 * length, with and without a typed prefix; its confidence is still the product of the first-token probabilities.
 */
class ModelWordsCapTest {

    /**
     * With no prefix, a model that never ends a sentence gives a phrase of exactly forty words, alternating the and cat;
     * its confidence is 0.5 to the fortieth power, one 0.5 per word.
     */
    @Test
    void aPhraseWithNoPrefixIsExactlyFortyWordsAndItsConfidenceIsTheFortiethPowerOfHalf() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" the", 0.5f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "");
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            expected.add(i % 2 == 0 ? "the" : "cat");
        }
        assertEquals(expected, p.words());
        assertEquals(Math.pow(0.5, 40), p.confidence(), 1e-15);
    }

    /**
     * With a typed prefix, a model that never ends a sentence gives a phrase of exactly forty words, the first one
     * completing the typed letters; its confidence is 0.5 to the fortieth power.
     */
    @Test
    void aPhraseWithATypedPrefixIsExactlyFortyWordsAndItsConfidenceIsTheFortiethPowerOfHalf() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of("ac", 0.5f));
        m.after("ac", Map.of("tually", 0.9f));
        m.after("tually", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" the", 0.5f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "ac");
        List<String> expected = new ArrayList<>();
        expected.add("actually");
        for (int i = 0; i < 39; i++) {
            expected.add(i % 2 == 0 ? "the" : "cat");
        }
        assertEquals(expected, p.words());
        assertEquals(Math.pow(0.5, 40), p.confidence(), 1e-15);
    }
}
