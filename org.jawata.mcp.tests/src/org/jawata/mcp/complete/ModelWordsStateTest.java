package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Step 3.6 W30: the model keeps its computed state for one context at a time. The stand-in model records, for every feed, the
 * ids fed and how many positions it really computed; a feed starts where the new text first differs from the last one fed.
 */
class ModelWordsStateTest {

    /** The start position of the feed at this index: its id count less the positions it computed. */
    private static int startOf(SyntheticModel m, int index) {
        return m.feeds().get(index).length - m.fedCount(index);
    }

    /** The number of leading ids two sequences share. */
    private static int commonPrefix(long[] a, long[] b) {
        int n = 0;
        while (n < a.length && n < b.length && a[n] == b[n]) {
            n++;
        }
        return n;
    }

    /** A second text that differs from the first in its last typed word feeds from the first differing token, not from 0. */
    @Test
    void aDifferentTypedWordFeedsFromTheFirstDifferingToken() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        ModelWords words = new ModelWords(m);
        words.phraseFrom("I will go to the", "");
        int first = m.feeds().size() - 1;
        long[] lastFed = m.feeds().get(first);
        words.phraseFrom("I will go to a", "");
        long[] firstOfSecond = m.feeds().get(first + 1);
        int expected = commonPrefix(lastFed, firstOfSecond);
        assertTrue(expected > 0 && expected < firstOfSecond.length, "the texts must share a prefix and differ");
        assertEquals(expected, startOf(m, first + 1));
    }

    /** A repeated text, the same as the grey word typed, feeds only its last position. */
    @Test
    void aRepeatedTextFeedsOnlyItsLastPosition() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        ModelWords words = new ModelWords(m);
        words.phraseFrom("I will go to the", "");
        int first = m.feeds().size() - 1;
        words.phraseFrom("I will go to the", "");
        long[] again = m.feeds().get(first + 1);
        assertEquals(again.length - 1, startOf(m, first + 1));
    }

    /** An unrelated text feeds from position 0: the state is one context at a time. */
    @Test
    void anUnrelatedTextFeedsFromZero() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        ModelWords words = new ModelWords(m);
        words.phraseFrom("I will go to the", "");
        int first = m.feeds().size() - 1;
        words.phraseFrom("zebra run", "");
        assertEquals(0, startOf(m, first + 1));
    }

    /**
     * A context longer than the 1000-token limit keeps its state: the feed starts at the shared prefix (start 999), not at 0.
     */
    @Test
    void aContextOverOneThousandTokensKeepsTheSharedPrefixState() {
        SyntheticModel m = new SyntheticModel(ModelWordsTest.vocabulary());
        ModelWords words = new ModelWords(m);
        String long1 = "a".repeat(1100);
        words.phraseFrom(long1, "");
        int first = m.feeds().size();
        words.phraseFrom(long1 + "a", "");
        assertTrue(m.feeds().size() > first, "the second request must feed the model");
        long[] previous = m.feeds().get(first - 1);
        long[] current = m.feeds().get(first);
        assertEquals(commonPrefix(previous, current), startOf(m, first), "measured: the state is kept beyond the limit");
    }
}
