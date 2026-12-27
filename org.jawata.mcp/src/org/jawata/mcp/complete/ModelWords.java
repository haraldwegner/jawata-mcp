package org.jawata.mcp.complete;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The model-backed word and phrase suggester: the word being typed, or the next word, from a next-token model alone.
 *
 * <p>The first tokens are every vocabulary token consistent with the typed letters; each is continued greedily into a word of at most {@link #MAX_CONTINUATION} more tokens. A phrase takes the best next word after another, stopping
 * after a word whose next most probable token is a sentence end. The text of a context is tokenised incrementally, and
 * only the ids from the first one that differs from the last fed ids on are fed to the model.</p>
 */
public final class ModelWords {

    /** How many continuation tokens a word may take after its first token. */
    static final int MAX_CONTINUATION = 6;

    /** How many of the last ids of a context the model is fed. */
    static final int MAX_CONTEXT_TOKENS = 1000;

    /** The most texts whose encodings are kept by the incremental tokenising; the least recently used goes first. */
    static final int MAX_SPLIT_MEMO = 4096;

    /** The log term given to a probability that is not finite or not above 0. */
    static final double LOG_FLOOR = -30.0;

    /**
     * The safety stop of a phrase, in words: the most words a phrase takes when no sentence end comes first. It is the named safety
     * limit of 40 words of D6 (3), no longer a placeholder, and the only stop besides the end of a sentence.
     */
    static final int SAFETY_LIMIT_WORDS = 40;

    /**
     * A phrase of words with the product of their first-token probabilities as confidence.
     *
     * @param words the words of the phrase, in order
     * @param confidence the product of the first-token probabilities of the words
     */
    public record Phrase(List<String> words, double confidence) {
    }

    /** A word with the summed log-probability of the tokens that made it and the probability of its first token. */
    private record Scored(String word, double score, double firstProbability) {
    }

    private final LogitSource source;
    private long[] lastIds = new long[0];
    private String[] words;
    private boolean[] letterToken;
    private boolean[] spacedToken;

    /** The next-token probabilities of recent contexts, kept for the scorer; the least recently used goes first. */
    private final Map<String, float[]> logitMemo = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
            return size() > MAX_LOGIT_MEMO;
        }
    };

    /** The forward calls the scorer has asked the model for. */
    private int scorerCalls;

    /**
     * How many contexts' next-token probabilities are kept for the scorer: a whole phrase of the safety limit plus the typed-start
     * contexts, so a phrase never pushes the typed start out of the memo.
     */
    static final int MAX_LOGIT_MEMO = SAFETY_LIMIT_WORDS + 16;

    /** Encodings of texts already seen, bounded: the least recently used text goes first. */
    private final Map<String, long[]> splitMemo = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, long[]> eldest) {
            return size() > MAX_SPLIT_MEMO;
        }
    };

    /**
     * Creates the suggester over a model. It feeds the model nothing until it is asked.
     *
     * @param source the next-token model
     */
    public ModelWords(LogitSource source) {
        this.source = source;
    }

    /**
     * The words the model suggests for the prefix, best first.
     *
     * @param before the text before the word being typed
     * @param prefix the letters typed so far of the word; empty for the next word
     * @param limit the most words to return
     * @return the words, at most limit, possibly empty
     */
    public List<String> candidates(String before, String prefix, int limit) {
        prepare();
        if (prefix.isEmpty()) {
            return names(nextRanked(before, limit));
        }
        String text0 = contextOf(before, prefix);
        boolean spaced = endsWithOneSpace(text0);
        String context = spaced ? text0.substring(0, text0.length() - 1) : text0;
        return names(ranked(context, wordStartLogits(context), spaced, prefix, limit));
    }

    /**
     * The greedy phrase that continues the prefix: its first word is the best word for the prefix. With an empty prefix
     * the phrase is the greedy continuation of the text before.
     *
     * @param before the text before the word being typed
     * @param prefix the letters typed so far of the word; empty for the next words
     * @return the phrase, or null when no token is consistent with the prefix
     */
    public Phrase phraseFrom(String before, String prefix) {
        return phraseFrom(before, prefix, () -> false);
    }

    /** Receives the words of a streamed phrase, one by one, as soon as each is chosen. */
    @FunctionalInterface
    public interface WordSink {

        /**
         * Takes one word of the phrase.
         *
         * @param word the word, without a blank
         * @param confidence the running product of the first-token probabilities, including this word
         * @param last true when this word ends the sentence or is the {@link #SAFETY_LIMIT_WORDS}-th word
         * @return true to go on, false to stop the stream after this word
         */
        boolean accept(String word, double confidence, boolean last);
    }

    /**
     * Streams the phrase of {@link #phraseFrom(String, String, java.util.function.BooleanSupplier)} word by word.
     *
     * @param before the text before the word being typed
     * @param prefix the letters typed so far of the word; empty for the next words
     * @param superseded asked before each further word; true stops the stream and hands nothing more
     * @param sink takes each word as soon as it is chosen
     * @return the number of words handed over
     */
    public int streamFrom(String before, String prefix, java.util.function.BooleanSupplier superseded, WordSink sink) {
        prepare();
        double confidence = 1.0;
        int count = 0;
        String text;
        if (prefix.isEmpty()) {
            text = before;
        } else {
            String text0 = contextOf(before, prefix);
            boolean spaced = endsWithOneSpace(text0);
            String context = spaced ? text0.substring(0, text0.length() - 1) : text0;
            List<Scored> first = ranked(context, wordStartLogits(context), spaced, prefix, 1);
            if (first.isEmpty()) {
                return 0;
            }
            Scored w = first.get(0);
            confidence = w.firstProbability();
            String trimmed = endsWithOneSpace(before) ? before.substring(0, before.length() - 1) : before;
            text = trimmed + " " + w.word();
            count = 1;
            boolean last = count >= SAFETY_LIMIT_WORDS || endsSentence(text);
            if (!sink.accept(w.word(), confidence, last) || last) {
                return count;
            }
        }
        while (count < SAFETY_LIMIT_WORDS) {
            if (count > 0 && superseded.getAsBoolean()) {
                return count;
            }
            List<Scored> next = nextRanked(text, 1);
            if (next.isEmpty()) {
                return count;
            }
            Scored n = next.get(0);
            confidence *= n.firstProbability();
            String t = endsWithOneSpace(text) ? text.substring(0, text.length() - 1) : text;
            text = t + " " + n.word();
            count++;
            boolean last = count >= SAFETY_LIMIT_WORDS || endsSentence(text);
            if (!sink.accept(n.word(), confidence, last) || last) {
                return count;
            }
        }
        return count;
    }

    /**
     * The same phrase as {@link #phraseFrom(String, String)}, but {@code superseded} is asked before each model feed of a
     * further word (after the first). When it answers true the phrase stops at once and the method returns null, so a
     * superseded request never answers a partial phrase.
     *
     * @param before the text before the word being typed
     * @param prefix the letters typed so far of the word; empty for the next words
     * @param superseded asked before each model feed of a further word; true returns null
     * @return the phrase, or null when no token is consistent with the prefix or the phrase is superseded
     */
    public Phrase phraseFrom(String before, String prefix, java.util.function.BooleanSupplier superseded) {
        List<String> taken = new ArrayList<>();
        double[] confidence = new double[1];
        boolean[] stopped = new boolean[1];
        streamFrom(before, prefix, () -> {
            stopped[0] = superseded.getAsBoolean();
            return stopped[0];
        }, (word, running, last) -> {
            taken.add(word);
            confidence[0] = running;
            return true;
        });
        return stopped[0] || taken.isEmpty() ? null : new Phrase(taken, confidence[0]);
    }

    /** The ids fed to the source so far, counted cumulatively; the door reads it under the model lock for its timing line. */
    private long fedIdCount;

    /**
     * The cumulative number of ids this model has fed to its source: the sum of {@code ids.length - start} over every feed.
     *
     * @return the ids fed so far
     */
    public long fedIds() {
        return fedIdCount;
    }

    /**
     * The next-token probabilities after a text, feeding the model only the ids that differ from the last fed ids on.
     *
     * @param text the text whose next token is asked for
     * @return the next-token probabilities, one per vocabulary token
     */
    private float[] rawLogits(String text) {
        long[] ids = idsOf(text);
        int common = 0;
        while (common < ids.length && common < lastIds.length && ids[common] == lastIds[common]) {
            common++;
        }
        int start = Math.min(common, ids.length - 1);
        float[] probabilities = source.feed(ids, start);
        fedIdCount += ids.length - start;
        lastIds = ids;
        return probabilities;
    }

    /**
     * The ids the model sees for a text: the encoding of the whole text, or the newline id when it has no tokens, cut to
     * its last {@link #MAX_CONTEXT_TOKENS} ids.
     *
     * @param text the text to read
     * @return the ids, a fresh array
     */
    private long[] idsOf(String text) {
        long[] ids = encodeIncrementally(text).clone();
        if (ids.length == 0) {
            return new long[] {source.newlineId()};
        }
        if (ids.length <= MAX_CONTEXT_TOKENS) {
            return ids;
        }
        return Arrays.copyOfRange(ids, ids.length - MAX_CONTEXT_TOKENS, ids.length);
    }

    /**
     * The whole-text encoding of a text, built from the encoding of the text before its last split space and the
     * encoding of the rest from that space on. Each text's encoding is kept, so a text that extends an earlier one
     * encodes only its new part. Equal to the source's encoding of the whole text.
     *
     * @param text the text to encode
     * @return the ids, shared with the memo; callers copy before changing them
     */
    private long[] encodeIncrementally(String text) {
        long[] known = splitMemo.get(text);
        if (known != null) {
            return known;
        }
        int cut = lastSplitSpace(text);
        long[] ids;
        if (cut < 0) {
            ids = source.encode(text);
        } else {
            long[] head = encodeIncrementally(text.substring(0, cut));
            long[] rest = source.encode(text.substring(cut));
            ids = new long[head.length + rest.length];
            System.arraycopy(head, 0, ids, 0, head.length);
            System.arraycopy(rest, 0, ids, head.length, rest.length);
        }
        splitMemo.put(text, ids);
        return ids;
    }

    /**
     * The index of the last space that has a non-whitespace character on both sides, or -1 when there is none. A text is
     * split before that space, so the space starts the rest.
     *
     * @param text the text to search
     * @return the index of that space, or -1
     */
    static int lastSplitSpace(String text) {
        for (int i = text.length() - 2; i >= 1; i--) {
            char before = text.charAt(i - 1);
            if (text.charAt(i) == ' ' && (Character.isLetterOrDigit(before) || ".,!?;:'\"".indexOf(before) >= 0)
                    && !Character.isWhitespace(text.charAt(i + 1))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The text with the typed letters removed from its end: the context the model is asked for.
     *
     * @param text the text before the word being typed, with the letters typed so far at its end
     * @param prefix the letters typed so far
     * @return the text without the prefix, or the text when it does not end with the prefix
     */
    static String contextOf(String text, String prefix) {
        if (!prefix.isEmpty() && text.endsWith(prefix)) {
            return text.substring(0, text.length() - prefix.length());
        }
        return text;
    }

    /**
     * The next word after a text: its first token is a spaced word token, the context is the text without its trailing
     * space.
     *
     * @param before the text before the next word
     * @param limit the most words to rank
     * @return the best words, best first
     */
    private List<Scored> nextRanked(String before, int limit) {
        String context = endsWithOneSpace(before) ? before.substring(0, before.length() - 1) : before;
        return ranked(context, wordStartLogits(context), true, "", limit);
    }

    /**
     * Whether the most probable next token after a text ends a sentence: the model is asked for the next token, and the
     * sentence ends when that token is a full stop, an exclamation mark or a question mark, or when its text contains a line
     * break. Punctuation is never a word of a phrase; the model predicts it, which is why the phrase stops before it.
     *
     * @param text the text
     * @return true when the top token is a full stop, an exclamation mark, a question mark or a line break
     */
    private boolean endsSentence(String text) {
        float[] p = rawLogits(text);
        int top = 0;
        for (int v = 1; v < p.length; v++) {
            if (p[v] > p[top]) {
                top = v;
            }
        }
        String t = source.word(top);
        return t.equals(".") || t.equals("!") || t.equals("?") || t.contains("\n");
    }

    /**
     * Whether a text ends with exactly one space (not two).
     *
     * @param text the text
     * @return true when it ends with one space
     */
    private static boolean endsWithOneSpace(String text) {
        return text.endsWith(" ") && !text.endsWith("  ");
    }

    /**
     * The words of the first tokens, distinct (lower-case compared, first spelling kept), best first, at most limit.
     *
     * @param context the context the probabilities belong to
     * @param p the next-token probabilities after the context
     * @param spaced whether the first tokens carry a leading space
     * @param prefix the letters typed so far
     * @param limit the most words to return
     * @return the scored words, best first
     */
    private List<Scored> ranked(String context, float[] p, boolean spaced, String prefix, int limit) {
        String lowerPrefix = prefix.toLowerCase();
        Map<String, Scored> byLower = new LinkedHashMap<>();
        for (int id : firstTokens(p, spaced, lowerPrefix, limit)) {
            Scored s = continueWord(context, id, p[id], prefix);
            if (s == null) {
                continue;
            }
            String key = s.word().toLowerCase();
            Scored old = byLower.get(key);
            if (old == null) {
                byLower.put(key, s);
            } else if (s.score() > old.score()) {
                byLower.put(key, new Scored(old.word(), s.score(), s.firstProbability()));
            }
        }
        List<Scored> sorted = new ArrayList<>(byLower.values());
        sorted.sort((a, b) -> Double.compare(b.score(), a.score()));
        return new ArrayList<>(sorted.subList(0, Math.min(limit, sorted.size())));
    }

    /**
     * The first tokens: letter or spaced-letter tokens consistent with the typed letters, the best limit by probability.
     *
     * @param p the next-token probabilities
     * @param spaced whether to take the spaced word tokens
     * @param lowerPrefix the typed letters, lower-cased
     * @param limit the most tokens to return
     * @return the token ids, best first
     */
    private List<Integer> firstTokens(float[] p, boolean spaced, String lowerPrefix, int limit) {
        List<Integer> ids = new ArrayList<>();
        for (int v = 0; v < words.length; v++) {
            if (!(spaced ? spacedToken[v] : letterToken[v])) {
                continue;
            }
            String body = spaced ? words[v].substring(1) : words[v];
            String lowerBody = body.toLowerCase();
            if (lowerBody.startsWith(lowerPrefix) || lowerPrefix.startsWith(lowerBody)) {
                ids.add(v);
            }
        }
        ids.sort((a, b) -> Float.compare(p[b], p[a]) != 0 ? Float.compare(p[b], p[a]) : Integer.compare(a, b));
        return ids.subList(0, Math.min(limit, ids.size()));
    }

    /**
     * Continues one first token greedily into a word, at most {@link #MAX_CONTINUATION} more tokens; null when the word is
     * shorter than the prefix or does not start with it.
     *
     * @param context the context the first token follows
     * @param firstId the first token
     * @param firstProbability the probability of the first token
     * @param prefix the letters typed so far
     * @return the scored word, or null
     */
    private Scored continueWord(String context, int firstId, float firstProbability, String prefix) {
        String tokenText = words[firstId];
        String body = spacedToken[firstId] ? tokenText.substring(1) : tokenText;
        StringBuilder word = new StringBuilder(body);
        StringBuilder fed = new StringBuilder(context).append(tokenText);
        double score = modelTerm(firstProbability);
        for (int step = 0; step < MAX_CONTINUATION; step++) {
            float[] p = rawLogits(fed.toString());
            int top = 0;
            for (int v = 1; v < p.length; v++) {
                if (p[v] > p[top]) {
                    top = v;
                }
            }
            if (!letterToken[top]) {
                break;
            }
            String remaining = word.length() < prefix.length() ? prefix.substring(word.length()).toLowerCase() : null;
            int pick = -1;
            for (int v = 0; v < p.length; v++) {
                if (!letterToken[v] || (remaining != null && !consistent(words[v].toLowerCase(), remaining))) {
                    continue;
                }
                if (pick < 0 || p[v] > p[pick]) {
                    pick = v;
                }
            }
            if (pick < 0) {
                break;
            }
            word.append(words[pick]);
            fed.append(words[pick]);
            score += modelTerm(p[pick]);
        }
        if (word.length() < prefix.length() || !word.toString().toLowerCase().startsWith(prefix.toLowerCase())) {
            return null;
        }
        return new Scored(word.toString(), score, firstProbability);
    }

    /**
     * The log term of a probability: its log when it is finite and above 0, else {@link #LOG_FLOOR}.
     *
     * @param probability the probability
     * @return the log term
     */
    static double modelTerm(double probability) {
        return Double.isFinite(probability) && probability > 0 ? Math.log(probability) : LOG_FLOOR;
    }

    /**
     * Whether a word could still become the remaining letters, one being a prefix of the other.
     *
     * @param text the word
     * @param remaining the letters still to match
     * @return true when either starts with the other
     */
    private static boolean consistent(String text, String remaining) {
        return text.startsWith(remaining) || remaining.startsWith(text);
    }

    /**
     * The words of the source's vocabulary, classified once: letter tokens, and spaced letter tokens.
     */
    private void prepare() {
        if (words != null) {
            return;
        }
        int n = source.vocabularySize();
        String[] w = new String[n];
        boolean[] letters = new boolean[n];
        boolean[] spaced = new boolean[n];
        for (int v = 0; v < n; v++) {
            w[v] = source.word(v);
            letters[v] = isWord(w[v]);
            spaced[v] = w[v].startsWith(" ") && isWord(w[v].substring(1));
        }
        words = w;
        letterToken = letters;
        spacedToken = spaced;
    }

    /**
     * Whether a token text is a word: non-empty, and made of letters and apostrophes only.
     *
     * @param s the token text
     * @return true for a word token
     */
    private static boolean isWord(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetter(c) && c != '\'') {
                return false;
            }
        }
        return true;
    }

    /**
     * The words of a scored list, in order.
     *
     * @param scored the scored words
     * @return the words
     */
    public TypoCorrection.Scorer scorer() {
        return scorerOf(true);
    }

    /**
     * The scorer the door uses at the space: a context whose scores are not kept answers NaN (no score), and the model
     * is not asked for it; rule two then leaves the word unchanged.
     *
     * @return the memo-only scorer
     */
    public TypoCorrection.Scorer memoScorer() {
        return scorerOf(false);
    }

    private TypoCorrection.Scorer scorerOf(boolean askModel) {
        return new TypoCorrection.Scorer() {
            @Override
            public String firstPiece(String word) {
                long[] enc = source.encode(" " + word);
                return enc.length == 0 ? "" : Long.toString(enc[0]);
            }

            @Override
            public boolean hasSecondPiece(String word) {
                return source.encode(" " + word).length >= 2;
            }

            @Override
            public double firstProbability(String context, String word) {
                long[] enc = source.encode(" " + word);
                if (enc.length == 0) {
                    return 0;
                }
                float[] p = logitsForScorer(context, askModel);
                return p == null ? Double.NaN : p[(int) enc[0]];
            }

            @Override
            public double secondProbability(String context, String word) {
                long[] enc = source.encode(" " + word);
                if (enc.length < 2) {
                    return 0;
                }
                float[] p = logitsForScorer(context + source.word((int) enc[0]), askModel);
                return p == null ? Double.NaN : p[(int) enc[1]];
            }
        };
    }

    /**
     * The forward calls the scorer has asked the model for: contexts not kept from an earlier ask.
     *
     * @return the count
     */
    public int scorerForwardCalls() {
        return scorerCalls;
    }

    /**
     * The next-token probabilities of a context: kept ones are read; an unknown context is asked of the model and counted
     * when the scorer may ask, and gives null when it may not.
     *
     * @param text the context
     * @param askModel whether an unknown context may be asked of the model
     * @return the probabilities, or null when unknown and not to be asked
     */
    private float[] logitsForScorer(String text, boolean askModel) {
        float[] kept = logitMemo.get(text);
        if (kept != null) {
            return kept;
        }
        if (!askModel) {
            return null;
        }
        scorerCalls++;
        return wordStartLogits(text);
    }

    /**
     * The next-token probabilities of a context at a word start, kept for the scorer: only these contexts are kept, so
     * the continuations of a word never push the word-start context out of the memo.
     *
     * @param text the word-start context
     * @return the probabilities
     */
    private float[] wordStartLogits(String text) {
        float[] p = rawLogits(text);
        logitMemo.put(text, p.clone());
        return p;
    }

    private static List<String> names(List<Scored> scored) {
        List<String> out = new ArrayList<>();
        for (Scored s : scored) {
            out.add(s.word());
        }
        return out;
    }

    /**
     * Feeds the model at most {@code maxIds} of the ids of a text that it has not seen yet, so a long context can be
     * fed in small steps between requests. The ids are those {@link #rawLogits} would use; the part of them that
     * equals the kept ids is not fed again. The fed part is kept, so the next slice or request continues from it and
     * no id is fed twice. The fed ids count in {@link #fedIds()}.
     *
     * @param text the text whose ids are to be fed
     * @param maxIds the most ids to feed in this call; below 1 feeds nothing
     * @return the number of ids of the text still unfed after the call, 0 when the text is fully fed
     */
    public int feedSlice(String text, int maxIds) {
        long[] ids = idsOf(text);
        int common = 0;
        while (common < ids.length && common < lastIds.length && ids[common] == lastIds[common]) {
            common++;
        }
        if (common >= ids.length) {
            return 0;
        }
        if (maxIds < 1) {
            return ids.length - common;
        }
        int n = Math.min(maxIds, ids.length - common);
        long[] partial = Arrays.copyOf(ids, common + n);
        source.feed(partial, common);
        fedIdCount += n;
        lastIds = partial;
        return ids.length - (common + n);
    }
}
