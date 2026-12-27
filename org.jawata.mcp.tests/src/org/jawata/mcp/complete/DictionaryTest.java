package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DictionaryTest {

    @Test
    void containsAnswersTrueForAWordWhateverItsCase() {
        Dictionary dictionary = new Dictionary(Set.of("compile"));
        assertTrue(dictionary.contains("Compile"));
    }

    @Test
    void containsAnswersFalseForAWordNotInTheSet() {
        Dictionary dictionary = new Dictionary(Set.of("compile"));
        assertFalse(dictionary.contains("compiler"));
    }

    @Test
    void containsAnswersFalseForANullOrEmptyWord() {
        Dictionary dictionary = new Dictionary(Set.of("compile"));
        assertFalse(dictionary.contains(null));
        assertFalse(dictionary.contains(""));
    }

    @Test
    void theSetGivenToTheConstructorIsCopied() {
        Set<String> words = new HashSet<>(Set.of("compile"));
        Dictionary dictionary = new Dictionary(words);
        words.add("compiler");
        assertFalse(dictionary.contains("compiler"));
        assertTrue(dictionary.contains("compile"));
    }
}
