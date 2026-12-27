package org.jawata.mcp.complete;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words he has typed, counted over his messages. A word is letters with an inner apostrophe
 * allowed, lowercased. Counts are rebuilt only when the messages' generation changed.
 */
public final class HisWordCounts implements WordSource {

    private static final Pattern WORD = Pattern.compile("\\p{L}+(?:'\\p{L}+)*");

    private final HisMessages messages;
    private Map<String, Integer> counts = new HashMap<>();
    /** The words of {@code counts}, most typed first and equal counts alphabetically, sorted once per generation. */
    private List<String> ranked = List.of();
    private long builtGeneration;
    private boolean built;

    /** The word counts over the messages of the given source; nothing is read until the first candidates call. */
    public HisWordCounts(HisMessages messages) {
        this.messages = messages;
    }

    /**
     * Rebuilds the counts when his texts changed since the last build; synchronized, so a request that arrives while the
     * background build runs waits for that one build and never starts a second.
     */
    private synchronized void sync() {
        if (!built || messages.generation() != builtGeneration) {
            Map<String, Integer> fresh = new HashMap<>();
            for (String message : messages.messages()) {
                countWordsOf(message, fresh);
            }
            counts = fresh;
            ranked = rank(fresh);
            builtGeneration = messages.generation();
            built = true;
        }
    }

    /**
     * Adds the lower-cased words of a message to a count map, one count per occurrence; the one place the word pattern
     * and the case rule live, shared by the build and by {@link #addMessage}.
     *
     * @param message the text to read the words of
     * @param into the counts to add to
     */
    private static void countWordsOf(String message, Map<String, Integer> into) {
        Matcher word = WORD.matcher(message);
        while (word.find()) {
            into.merge(word.group().toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
    }

    /**
     * The words of a count map, most typed first and equal counts alphabetically; the one place the order lives.
     *
     * @param byWord the counts
     * @return the ranked words, a new list
     */
    private static List<String> rank(Map<String, Integer> byWord) {
        return byWord.entrySet().stream()
            .sorted((a, b) -> {
                int byCount = Integer.compare(b.getValue(), a.getValue());
                return byCount != 0 ? byCount : a.getKey().compareTo(b.getKey());
            })
            .map(Map.Entry::getKey)
            .toList();
    }

    /**
     * The words that start with the prefix and are not the prefix itself, most typed first, at most {@code limit}; a null prefix or a limit
     * of zero or less answers nothing.
     */
    /**
     * The count of each lower-cased word of his messages, rebuilt when the messages changed.
     *
     * @return the counts, read only by the caller
     */
    public Map<String, Integer> counts() {
        sync();
        return counts;
    }

    @Override
    public List<String> candidates(String prefix, int limit) {
        if (prefix == null || limit <= 0) {
            return List.of();
        }
        sync();
        String lowered = prefix.toLowerCase(Locale.ROOT);
        return ranked.stream()
            .filter(w -> w.startsWith(lowered) && !w.equals(lowered))
            .limit(limit)
            .toList();
    }

    /**
     * Adds one message he just typed to the built counts and ranks them again, without reading his messages from the
     * lane. Does nothing when the counts are not built yet, because the first build reads the lane, which already holds
     * the message. The generation is left alone, so a reopened connection (a new generation) rebuilds from the lane and
     * drops what was only added here.
     *
     * @param message the message to count
     */
    public synchronized void addMessage(String message) {
        if (!built) {
            return;
        }
        Map<String, Integer> updated = new HashMap<>(counts);
        countWordsOf(message, updated);
        counts = updated;
        ranked = rank(updated);
    }
}
