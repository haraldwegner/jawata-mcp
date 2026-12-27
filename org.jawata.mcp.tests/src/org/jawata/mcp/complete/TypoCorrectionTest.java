package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Step 3.6 W29: the typo rules at the space after a typed word. A stand-in scorer gives the first and second token
 * probabilities of each word, and says which words have a second token.
 */
class TypoCorrectionTest {

    /** A stand-in scorer: probabilities and first pieces by word, with a set of words that have no second token. */
    static final class FakeScorer implements TypoCorrection.Scorer {
        final Map<String, Double> first = new HashMap<>();
        final Map<String, Double> second = new HashMap<>();
        final Map<String, String> piece = new HashMap<>();
        final Set<String> noSecond = new HashSet<>();

        @Override
        public String firstPiece(String word) {
            return piece.getOrDefault(word, word);
        }

        @Override
        public boolean hasSecondPiece(String word) {
            return !noSecond.contains(word);
        }

        @Override
        public double firstProbability(String context, String word) {
            return first.getOrDefault(word, 1.0);
        }

        @Override
        public double secondProbability(String context, String word) {
            return second.getOrDefault(word, 1.0);
        }
    }

    private static Map<String, Integer> counts(String... wordsWithThree) {
        Map<String, Integer> m = new HashMap<>();
        for (String w : wordsWithThree) {
            m.put(w, 3);
        }
        return m;
    }

    private static Set<String> set(String... words) {
        return new HashSet<>(Set.of(words));
    }

    /** An unknown word with exactly one known one-keystroke neighbour of count at least 3 is corrected by rule one. */
    @Test
    void anUnknownWordWithOneKnownNeighbourIsCorrectedByRuleOne() {
        TypoCorrection tc = new TypoCorrection(set("the"), counts("the"), set());
        assertEquals("the", tc.correct("teh", "I wrote ", null));
    }

    /** An unknown word with two known one-keystroke neighbours is not changed by rule one. */
    @Test
    void anUnknownWordWithTwoKnownNeighboursIsNotChangedByRuleOne() {
        TypoCorrection tc = new TypoCorrection(set("the", "tea"), counts("the", "tea"), set());
        assertEquals("teh", tc.correct("teh", "I wrote ", null));
    }

    /** An unknown word one missing letter short of the one known common word is corrected by rule one. */
    @Test
    void aMissingLetterIsCorrectedByRuleOne() {
        TypoCorrection tc = new TypoCorrection(set("the"), counts("the"), set());
        assertEquals("the", tc.correct("th", "I wrote ", null));
    }

    /** An unknown word with one extra letter over the one known common word is corrected by rule one. */
    @Test
    void anExtraLetterIsCorrectedByRuleOne() {
        TypoCorrection tc = new TypoCorrection(set("the"), counts("the"), set());
        assertEquals("the", tc.correct("thee", "I wrote ", null));
    }

    /** An unknown word with one wrong letter against the one known common word is corrected by rule one. */
    @Test
    void aWrongLetterIsCorrectedByRuleOne() {
        TypoCorrection tc = new TypoCorrection(set("the"), counts("the"), set());
        assertEquals("the", tc.correct("thx", "I wrote ", null));
    }

    /** An unknown word with no known one-keystroke neighbour is left alone by rule one. */
    @Test
    void anUnknownWordWithNoKnownNeighbourIsNotChanged() {
        TypoCorrection tc = new TypoCorrection(set("the"), counts("the"), set());
        assertEquals("zzq", tc.correct("zzq", "I wrote ", null));
    }

    /** A known neighbour whose count is under MIN_COUNT, three, gives no correction by rule one. */
    @Test
    void aNeighbourUnderMinCountIsNotUsedByRuleOne() {
        Map<String, Integer> low = new HashMap<>();
        low.put("the", 2);
        TypoCorrection tc = new TypoCorrection(set("the"), low, set());
        assertEquals("teh", tc.correct("teh", "I wrote ", null));
    }

    /** A word two keystrokes away from the only known common word is not corrected by rule one. */
    @Test
    void aWordTwoKeystrokesAwayIsNotCorrectedByRuleOne() {
        TypoCorrection tc = new TypoCorrection(set("the"), counts("the"), set());
        assertEquals("zhx", tc.correct("zhx", "I wrote ", null));
    }

    /** A known word is changed to a neighbour when the scorer makes the neighbour exactly 10000 times more likely. */
    @Test
    void aKnownWordIsChangedAtTheThresholdRatio() {
        TypoCorrection tc = new TypoCorrection(set("form", "from"), counts(), set());
        FakeScorer s = new FakeScorer();
        s.first.put("form", 1.0);
        s.first.put("from", 10000.0);
        assertEquals("from", tc.correct("form", "I came ", s));
    }

    /** A known word is not changed when the scorer makes the neighbour only 9999 times more likely. */
    @Test
    void aKnownWordIsNotChangedBelowTheThresholdRatio() {
        TypoCorrection tc = new TypoCorrection(set("form", "from"), counts(), set());
        FakeScorer s = new FakeScorer();
        s.first.put("form", 1.0);
        s.first.put("from", 9999.0);
        assertEquals("form", tc.correct("form", "I came ", s));
    }

    /** A project name, compared ignoring case, is never changed, neither by rule one nor by rule two. */
    @Test
    void aProjectNameIsNeverChanged() {
        TypoCorrection ruleOne = new TypoCorrection(set("the"), counts("the"), set("Teh"));
        assertEquals("Teh", ruleOne.correct("Teh", "I wrote ", null));

        TypoCorrection ruleTwo = new TypoCorrection(set("form", "from"), counts(), set("FORM"));
        FakeScorer s = new FakeScorer();
        s.first.put("form", 1.0);
        s.first.put("from", 20000.0);
        assertEquals("form", ruleTwo.correct("form", "I came ", s));
    }

    /** A capitalised typed word keeps its capital in the replacement. */
    @Test
    void aCapitalisedTypedWordKeepsItsCapital() {
        TypoCorrection tc = new TypoCorrection(set("the"), counts("the"), set());
        assertEquals("The", tc.correct("Teh", "", null));
    }

    /**
     * Two candidates that share the typed word's first piece are decided by exactly one extra model step, which the
     * counter shows; here the second-token ratio of "foam" is 20000 and it is taken.
     */
    @Test
    void twoCandidatesSharingTheFirstPieceAreDecidedByOneExtraStep() {
        TypoCorrection tc = new TypoCorrection(set("form", "foam", "fore"), counts(), set());
        FakeScorer s = new FakeScorer();
        s.first.put("form", 1.0);
        s.first.put("foam", 1.0);
        s.first.put("fore", 1.0);
        s.piece.put("form", "fo");
        s.piece.put("foam", "fo");
        s.piece.put("fore", "fo");
        s.second.put("form", 1.0);
        s.second.put("foam", 20000.0);
        s.second.put("fore", 2.0);
        assertEquals("foam", tc.correct("form", "I came ", s));
        assertEquals(1, tc.extraModelSteps());
    }

    /** A tie between candidates sharing the first piece, with no second token, is undecided and not changed. */
    @Test
    void aTieWithNoSecondTokenIsUndecidedAndNotChanged() {
        TypoCorrection tc = new TypoCorrection(set("form", "foam", "fore"), counts(), set());
        FakeScorer s = new FakeScorer();
        s.piece.put("form", "fo");
        s.piece.put("foam", "fo");
        s.piece.put("fore", "fo");
        s.noSecond.add("form");
        s.noSecond.add("foam");
        s.noSecond.add("fore");
        assertEquals("form", tc.correct("form", "I came ", s));
    }

    /** Only words of letters are checked: a word with a digit is left alone even with a known neighbour. */
    @Test
    void aWordWithADigitIsLeftAlone() {
        TypoCorrection tc = new TypoCorrection(set("form"), counts("form"), set());
        assertEquals("fo3m", tc.correct("fo3m", "I came ", null));
    }
}
