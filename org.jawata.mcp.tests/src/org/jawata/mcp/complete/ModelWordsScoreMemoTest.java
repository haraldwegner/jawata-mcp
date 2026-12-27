package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Step 3.6 W29: the scores of a word start are kept, so the check at the space reads them without asking the model
 * again. Counted on the synthetic model's feeds, the forward calls it was asked for.
 */
class ModelWordsScoreMemoTest {

    /** After candidates asked at a word start, scoring the typed word and a candidate for that context feeds nothing. */
    @Test
    void scoringAContextAlreadyAskedAtAWordStartFeedsTheModelNoMore() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        ModelWords words = new ModelWords(m);
        words.candidates("hello ", "", 3);
        int feeds = m.feeds().size();
        TypoCorrection.Scorer scorer = words.scorer();
        scorer.firstProbability("hello", "cat");
        scorer.firstProbability("hello", "the");
        assertEquals(feeds, m.feeds().size());
        assertEquals(0, words.scorerForwardCalls());
    }

    /** For a context never asked, the scorer feeds the model once, and a second scoring of that context feeds nothing. */
    @Test
    void aNewContextIsFedOnceAndASecondScoringOfItIsFree() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        ModelWords words = new ModelWords(m);
        int feeds = m.feeds().size();
        TypoCorrection.Scorer scorer = words.scorer();
        scorer.firstProbability("hello there", "cat");
        assertEquals(feeds + 1, m.feeds().size());
        assertEquals(1, words.scorerForwardCalls());
        scorer.firstProbability("hello there", "the");
        assertEquals(feeds + 1, m.feeds().size());
        assertEquals(1, words.scorerForwardCalls());
    }

    /** A tie needing the second tokens feeds the model once more, and the scorer's counter shows it. */
    @Test
    void aSecondTokenScoreFeedsTheModelOnceMoreAndTheCounterShowsIt() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        ModelWords words = new ModelWords(m);
        TypoCorrection.Scorer scorer = words.scorer();
        scorer.firstProbability("hello", "actually");
        int feeds = m.feeds().size();
        int calls = words.scorerForwardCalls();
        scorer.secondProbability("hello", "actually");
        assertEquals(feeds + 1, m.feeds().size());
        assertEquals(calls + 1, words.scorerForwardCalls());
    }

    /** The memo-only scorer, for a context never asked at a word start, answers no score and feeds the model nothing. */
    @Test
    void theMemoOnlyScorerGivesNoScoreForAContextNeverAsked() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        ModelWords words = new ModelWords(m);
        int feeds = m.feeds().size();
        TypoCorrection.Scorer scorer = words.memoScorer();
        assertTrue(Double.isNaN(scorer.firstProbability("hello there", "cat")));
        assertEquals(feeds, m.feeds().size());
        assertEquals(0, words.scorerForwardCalls());
    }

    /** The memo-only scorer reads a context asked at a word start, and feeds the model nothing for it. */
    @Test
    void theMemoOnlyScorerReadsAContextAskedAtAWordStartWithoutFeeding() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        ModelWords words = new ModelWords(m);
        words.candidates("hello ", "", 3);
        int feeds = m.feeds().size();
        TypoCorrection.Scorer scorer = words.memoScorer();
        assertFalse(Double.isNaN(scorer.firstProbability("hello", "cat")));
        assertEquals(feeds, m.feeds().size());
    }

    /** The answers of candidates and phraseFrom are the same before and after the scorer has been used. */
    @Test
    void theAnswersOfCandidatesAndPhraseAreUnchangedByTheMemo() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        m.after("\n", Map.of(" the", 0.5f));
        ModelWords words = new ModelWords(m);
        List<String> before = words.candidates("hello ", "", 3);
        ModelWords.Phrase phraseBefore = words.phraseFrom("hello ", "");
        TypoCorrection.Scorer scorer = words.scorer();
        scorer.firstProbability("hello", "cat");
        scorer.secondProbability("hello", "actually");
        assertEquals(before, words.candidates("hello ", "", 3));
        assertEquals(phraseBefore, words.phraseFrom("hello ", ""));
    }
}
