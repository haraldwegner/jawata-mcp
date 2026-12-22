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
    private long builtGeneration;
    private boolean built;

    public HisWordCounts(HisMessages messages) {
        this.messages = messages;
    }

    private void sync() {
        if (!built || messages.generation() != builtGeneration) {
            Map<String, Integer> fresh = new HashMap<>();
            for (String message : messages.messages()) {
                Matcher word = WORD.matcher(message);
                while (word.find()) {
                    fresh.merge(word.group().toLowerCase(Locale.ROOT), 1, Integer::sum);
                }
            }
            counts = fresh;
            builtGeneration = messages.generation();
            built = true;
        }
    }

    @Override
    public List<String> candidates(String prefix, int limit) {
        if (prefix == null || prefix.isEmpty() || limit <= 0) {
            return List.of();
        }
        sync();
        String lowered = prefix.toLowerCase(Locale.ROOT);
        return counts.entrySet().stream()
            .filter(e -> e.getKey().startsWith(lowered) && !e.getKey().equals(lowered))
            .sorted((a, b) -> {
                int byCount = Integer.compare(b.getValue(), a.getValue());
                return byCount != 0 ? byCount : a.getKey().compareTo(b.getKey());
            })
            .limit(limit)
            .map(Map.Entry::getKey)
            .toList();
    }
}
