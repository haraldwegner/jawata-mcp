package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** Step 3.6 W29: the known-word check of the typo rules reads the ranked word list, ignoring case. */
class RankedWordsContainsTest {

    private final RankedWords words = new RankedWords(List.of("the", "Form", "from"));

    /** A ranked word is contained, whatever the case of the text. */
    @Test
    void aRankedWordIsContainedIgnoringCase() {
        assertTrue(words.contains("form"));
        assertTrue(words.contains("FORM"));
    }

    /** A word that is not in the list is not contained. */
    @Test
    void aWordNotInTheListIsNotContained() {
        assertFalse(words.contains("teh"));
    }

    /** The empty text and null are not contained. */
    @Test
    void theEmptyTextAndNullAreNotContained() {
        assertFalse(words.contains(""));
        assertFalse(words.contains(null));
    }
}
