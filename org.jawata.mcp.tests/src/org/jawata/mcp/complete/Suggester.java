package org.jawata.mcp.complete;

import java.util.List;

/** The word suggester the measurement asks: word candidates at a position, and a phrase at the start of a word. */
public interface Suggester {

    /** A phrase offered at the start of a word: its words and the confidence the suggester gives it. */
    record Phrase(List<String> words, double confidence) {
    }

    List<String> candidates(String before, String prefix, int limit);

    Phrase phrase(String before);

    /** The suggester over the engine's words: candidates are the words' candidates; a phrase chains the first candidate word by word. */
    static Suggester of(NextWords words) {
        return new Suggester() {
            @Override
            public List<String> candidates(String before, String prefix, int limit) {
                return words.complete(before, prefix, limit);
            }

            @Override
            public Phrase phrase(String before) {
                String current = before;
                List<String> chained = new java.util.ArrayList<>();
                String last = null;
                for (int i = 0; i < 5; i++) {
                    List<String> first = words.complete(current, "", 1);
                    if (first.isEmpty()) {
                        break;
                    }
                    String word = first.get(0);
                    if (word.equals(last)) {
                        break;
                    }
                    chained.add(word);
                    last = word;
                    current = current + word + " ";
                }
                return chained.isEmpty() ? null : new Phrase(List.copyOf(chained), chained.size() / 5.0);
            }
        };
    }
}
