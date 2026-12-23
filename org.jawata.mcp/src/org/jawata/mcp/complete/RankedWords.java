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

    public RankedWords(List<String> ranked) {
        this.ranked = List.copyOf(ranked);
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

    @Override
    public List<String> candidates(String prefix, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String word : ranked) {
            String w = word.toLowerCase(Locale.ROOT);
            if (w.startsWith(p) && !w.equals(p)) {
                out.add(word);
                if (out.size() == limit) {
                    break;
                }
            }
        }
        return out;
    }
}
