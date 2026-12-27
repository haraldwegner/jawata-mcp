package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Step 3.6 W30: the phrase stops where the model predicts the end of a sentence: the most probable next token is a full
 * stop, an exclamation mark, a question mark or a line break. The stand-in model predicts that token after the given word.
 */
class ModelWordsSentenceEndTest {

    /** A predicted full stop after the fourth word stops the phrase at four words. */
    @Test
    void aPredictedFullStopAfterTheFourthWordStopsThePhraseAtFourWords() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" dog", 0.5f));
        m.after(" dog", Map.of(" ac", 0.5f));
        m.after(" ac", Map.of(".", 0.9f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "");
        assertEquals(List.of("the", "cat", "dog", "ac"), p.words());
    }

    /** A predicted question mark after the fourth word stops the phrase at four words. */
    @Test
    void aPredictedQuestionMarkAfterTheFourthWordStopsThePhraseAtFourWords() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" dog", 0.5f));
        m.after(" dog", Map.of(" ac", 0.5f));
        m.after(" ac", Map.of("?", 0.9f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "");
        assertEquals(List.of("the", "cat", "dog", "ac"), p.words());
    }

    /** A predicted exclamation mark after the fourth word stops the phrase at four words. */
    @Test
    void aPredictedExclamationMarkAfterTheFourthWordStopsThePhraseAtFourWords() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" dog", 0.5f));
        m.after(" dog", Map.of(" ac", 0.5f));
        m.after(" ac", Map.of("!", 0.9f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "");
        assertEquals(List.of("the", "cat", "dog", "ac"), p.words());
    }

    /** A predicted line break after the third word stops the phrase at three words. */
    @Test
    void aPredictedLineBreakAfterTheThirdWordStopsThePhraseAtThreeWords() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" dog", 0.5f));
        m.after(" dog", Map.of("\n", 0.9f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "");
        assertEquals(List.of("the", "cat", "dog"), p.words());
    }

    /** An ordinary predicted word never stops the phrase, which runs to the safety limit. */
    @Test
    void aPredictedOrdinaryWordDoesNotStopThePhraseBeforeTheSafetyLimit() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        m.after(" the", Map.of(" cat", 0.5f));
        m.after(" cat", Map.of(" the", 0.5f));
        ModelWords.Phrase p = new ModelWords(m).phraseFrom("", "");
        assertEquals(ModelWords.SAFETY_LIMIT_WORDS, p.words().size());
    }
}
