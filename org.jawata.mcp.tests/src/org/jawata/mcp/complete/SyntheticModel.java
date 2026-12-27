package org.jawata.mcp.complete;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A synthetic next-token model for the tests of {@link ModelWords}, written from the measured program's
 * SyntheticLogitSource: a test double only. Its vocabulary is given; a text is tokenised greedily, the longest word
 * first, and a character no word starts with is read as the newline id. The next-token probabilities after each token
 * are set by hand with {@link #after}; a token with no row gives all its probability to the full stop. It counts the
 * ids it is fed (each feed's ids and start) and the texts it is asked to encode.
 */
final class SyntheticModel implements LogitSource {

    private final List<String> words;
    private final Map<Integer, float[]> rows = new HashMap<>();
    private final float[] defaultRow;
    private final List<long[]> feeds = new ArrayList<>();
    private final List<Integer> starts = new ArrayList<>();
    private final List<String> encodedTexts = new ArrayList<>();
    private long calls;

    /**
     * Creates the model over a vocabulary; the word at index 0 must be the newline.
     *
     * @param words the vocabulary, in token-id order
     */
    SyntheticModel(List<String> words) {
        this.words = List.copyOf(words);
        this.defaultRow = new float[this.words.size()];
        this.defaultRow[this.words.indexOf(".")] = 1f;
    }

    /**
     * Sets the next-token probabilities after a token: the given words get their probability, every other word gets 0.
     *
     * @param word the token whose next tokens are set
     * @param probs the probability of each next word
     */
    void after(String word, Map<String, Float> probs) {
        float[] row = new float[words.size()];
        for (Map.Entry<String, Float> e : probs.entrySet()) {
            row[words.indexOf(e.getKey())] = e.getValue();
        }
        rows.put(words.indexOf(word), row);
    }

    /**
     * The texts this model was asked to encode, in order.
     *
     * @return a copy of the encode requests so far
     */
    List<String> encodedTexts() {
        return new ArrayList<>(encodedTexts);
    }

    /**
     * The id arrays passed to feed, in order.
     *
     * @return a copy of the feeds so far
     */
    List<long[]> feeds() {
        return new ArrayList<>(feeds);
    }

    /**
     * How many ids one feed really computed: its id count less its start.
     *
     * @param feedIndex the index of the feed, in call order
     * @return the number of ids fed from the start on
     */
    int fedCount(int feedIndex) {
        return feeds.get(feedIndex).length - starts.get(feedIndex);
    }

    @Override
    public long[] encode(String text) {
        encodedTexts.add(text);
        List<Long> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            int best = -1;
            int bestLength = 0;
            for (int v = 0; v < words.size(); v++) {
                String w = words.get(v);
                if (w.length() > bestLength && text.startsWith(w, i)) {
                    best = v;
                    bestLength = w.length();
                }
            }
            if (best < 0) {
                out.add(0L);
                i++;
            } else {
                out.add((long) best);
                i += bestLength;
            }
        }
        long[] ids = new long[out.size()];
        for (int k = 0; k < ids.length; k++) {
            ids[k] = out.get(k);
        }
        return ids;
    }

    @Override
    public long newlineId() {
        return 0L;
    }

    @Override
    public int vocabularySize() {
        return words.size();
    }

    @Override
    public String word(int id) {
        return words.get(id);
    }

    @Override
    public float[] feed(long[] ids, int start) {
        feeds.add(ids.clone());
        starts.add(start);
        calls++;
        float[] row = rows.get((int) ids[ids.length - 1]);
        return (row == null ? defaultRow : row).clone();
    }

    @Override
    public long forwardCalls() {
        return calls;
    }
}
