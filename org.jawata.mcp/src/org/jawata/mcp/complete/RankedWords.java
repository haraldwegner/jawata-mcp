package org.jawata.mcp.complete;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The ranked word source: words best first; the candidates are the ranked words that start with a prefix. */
public final class RankedWords implements WordSource {

    private final List<String> ranked;
    /** The ranked words in lowercase, parallel to {@code ranked}: computed once, so a call compares without lowering every word. */
    private final List<String> lowered;
    /** The lowercase words as a set, built once, for {@link #contains(String)}. */
    private final java.util.Set<String> known;

    /** A word source over the given words, best first; the words keep that order and their original case in the answers. */
    public RankedWords(List<String> ranked) {
        this.ranked = List.copyOf(ranked);
        this.lowered = this.ranked.stream().map(w -> w.toLowerCase(Locale.ROOT)).toList();
        this.known = new java.util.HashSet<>(this.lowered);
    }

    /**
     * Whether a word is one of the ranked words, compared ignoring case; the empty text and null are not contained.
     *
     * @param word the word, or null
     * @return true when the word is in the list
     */
    public boolean contains(String word) {
        if (word == null || word.isEmpty()) {
            return false;
        }
        return known.contains(word.toLowerCase(Locale.ROOT));
    }

    /** The ranked list of the bundled word list, read from the class path; offline, no other resource. */
    public static RankedWords bundled() {
        try (InputStream in = RankedWords.class.getResourceAsStream("/complete/words-ranked.txt")) {
            if (in == null) {
                throw new IllegalStateException("the ranked word list is missing from the class path: /complete/words-ranked.txt");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            List<String> words = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    words.add(line.strip());
                }
            }
            return new RankedWords(words);
        } catch (IOException e) {
            throw new IllegalStateException("the ranked word list could not be read: /complete/words-ranked.txt", e);
        }
    }

    /**
     * The ranked words that start with the prefix and are not the prefix itself, in ranked order and in their original case, at most
     * {@code limit}; a null prefix is the empty prefix, and a limit of zero or less answers nothing.
     */
    @Override
    public List<String> candidates(String prefix, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < lowered.size(); i++) {
            String w = lowered.get(i);
            if (w.startsWith(p) && !w.equals(p)) {
                out.add(ranked.get(i));
                if (out.size() == limit) {
                    break;
                }
            }
        }
        return out;
    }
}
