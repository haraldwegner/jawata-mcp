package org.jawata.mcp.complete;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** The words of a dictionary, held lowercased; a copy of the set given to the constructor. */
public final class Dictionary {

    private final Set<String> words = new HashSet<>();

    /** Copies the given words into this dictionary, lowercased with the root locale. */
    public Dictionary(Set<String> words) {
        for (String word : words) {
            this.words.add(word.toLowerCase(Locale.ROOT));
        }
    }

    /** The dictionary of the bundled word list, read from the class path; offline, no other resource. */
    public static Dictionary bundled() {
        try (InputStream in = Dictionary.class.getResourceAsStream("/complete/words.txt")) {
            if (in == null) {
                throw new IllegalStateException("the bundled word list is missing from the class path: /complete/words.txt");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            Set<String> words = new HashSet<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    words.add(line.strip());
                }
            }
            return new Dictionary(words);
        } catch (IOException e) {
            throw new IllegalStateException("the bundled word list could not be read: /complete/words.txt", e);
        }
    }

    /** Tells whether the word, lowercased, is in the dictionary; null and the empty string are never in it. */
    public boolean contains(String word) {
        return word != null && !word.isEmpty() && words.contains(word.toLowerCase(Locale.ROOT));
    }
}
