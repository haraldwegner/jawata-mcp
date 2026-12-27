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
                Matcher word = WORD.matcher(message);
                while (word.find()) {
                    fresh.merge(word.group().toLowerCase(Locale.ROOT), 1, Integer::sum);
                }
            }
            counts = fresh;
            ranked = fresh.entrySet().stream()
                .sorted((a, b) -> {
                    int byCount = Integer.compare(b.getValue(), a.getValue());
                    return byCount != 0 ? byCount : a.getKey().compareTo(b.getKey());
                })
                .map(Map.Entry::getKey)
                .toList();
            builtGeneration = messages.generation();
            built = true;
        }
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
}
