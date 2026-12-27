package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** W4b A1a instruction 1: {@link ModelWords#feedSlice} feeds a text in slices of at most a given number of ids. */
class ModelWordsSliceTest {

    /** A stand-in source: one id per whitespace-separated word; every feed logs the ids it was given, {@code ids.length - start}. */
    private static final class WordSource implements LogitSource {
        private final Map<String, Long> idOfWord = new HashMap<>();
        final List<Integer> feeds = new ArrayList<>();
        private long calls;

        @Override
        public long[] encode(String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return new long[0];
            }
            String[] words = trimmed.split("\\s+");
            long[] ids = new long[words.length];
            for (int i = 0; i < words.length; i++) {
                ids[i] = idOfWord.computeIfAbsent(words[i], w -> (long) idOfWord.size() + 10);
            }
            return ids;
        }

        @Override
        public long newlineId() {
            return 1L;
        }

        @Override
        public int vocabularySize() {
            return 4;
        }

        @Override
        public String word(int id) {
            return new String[] {"the", "actually", "this", "and"}[id];
        }

        @Override
        public float[] feed(long[] ids, int start) {
            calls++;
            feeds.add(ids.length - start);
            return new float[] {0.4f, 0.3f, 0.2f, 0.1f};
        }

        @Override
        public long forwardCalls() {
            return calls;
        }

        int seenIds() {
            return feeds.stream().mapToInt(Integer::intValue).sum();
        }
    }

    private static String words(int from, int to) {
        StringBuilder text = new StringBuilder();
        for (int i = from; i <= to; i++) {
            text.append(i == from ? "" : " ").append("w").append(i);
        }
        return text.toString();
    }

    /** A text of 20 words fed with 8 ids at a time leaves 12, then 4, then 0, and the source saw feeds of 8, 8 and 4 ids. */
    @Test
    void aTextOfTwentyWordsIsFedInSlicesOfEight() {
        WordSource source = new WordSource();
        ModelWords model = new ModelWords(source);
        String text = words(1, 20);

        assertEquals(12, model.feedSlice(text, 8));
        assertEquals(4, model.feedSlice(text, 8));
        assertEquals(0, model.feedSlice(text, 8));

        assertEquals(List.of(8, 8, 4), source.feeds);
    }

    /** After the slices a request for the same text feeds its last id once and no earlier id again. */
    @Test
    void afterTheSlicesARequestFeedsTheLastIdOnly() {
        WordSource source = new WordSource();
        ModelWords model = new ModelWords(source);
        String text = words(1, 20);
        model.feedSlice(text, 8);
        model.feedSlice(text, 8);
        model.feedSlice(text, 8);

        model.candidates(text, "", 1);

        assertEquals(List.of(8, 8, 4, 1), source.feeds);
    }

    /** A longer text that extends the fed text feeds only the new ids. */
    @Test
    void aLongerTextFeedsOnlyTheNewIds() {
        WordSource source = new WordSource();
        ModelWords model = new ModelWords(source);
        model.feedSlice(words(1, 20), 100);

        assertEquals(0, model.feedSlice(words(1, 25), 100));

        assertEquals(List.of(20, 5), source.feeds);
    }

    /** A maxIds below 1 feeds nothing and returns the whole unfed count. */
    @Test
    void zeroIdsFeedNothingAndReturnTheUnfedCount() {
        WordSource source = new WordSource();
        ModelWords model = new ModelWords(source);
        String text = words(1, 20);

        assertEquals(20, model.feedSlice(text, 0));
        assertEquals(20, model.feedSlice(text, -3));

        assertEquals(List.of(), source.feeds);
        assertEquals(0L, model.fedIds());
    }

    /** The count fedIds() reads equals the sum of the ids the source saw. */
    @Test
    void fedIdsEqualsTheIdsTheSourceSaw() {
        WordSource source = new WordSource();
        ModelWords model = new ModelWords(source);
        String text = words(1, 20);
        model.feedSlice(text, 8);
        model.feedSlice(text, 8);
        model.feedSlice(text, 8);
        model.candidates(text, "", 1);

        assertEquals(source.seenIds(), model.fedIds());
        assertEquals(21L, model.fedIds());
    }
}
