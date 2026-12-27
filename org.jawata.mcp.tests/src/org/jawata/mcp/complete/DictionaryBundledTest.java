package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The bundled dictionary is read from the class path (/complete/words.txt). It is offline: no
 * network API is called and no proxy is set; the words come from the resource only.
 */
class DictionaryBundledTest {

    @Test
    void aCommonWordIsHeld() {
        assertTrue(Dictionary.bundled().contains("compile"));
    }

    @Test
    void aWordOfTheLanguageIsHeld() {
        assertTrue(Dictionary.bundled().contains("actually"));
    }

    @Test
    void aWordNearTheEndOfTheListIsHeld() {
        assertTrue(Dictionary.bundled().contains("zoology"));
    }

    @Test
    void aTypoIsNotHeld() {
        assertFalse(Dictionary.bundled().contains("teh"));
    }

    @Test
    void anotherTypoIsNotHeld() {
        assertFalse(Dictionary.bundled().contains("recieve"));
    }

    @Test
    void theLookupIsCaseInsensitive() {
        assertTrue(Dictionary.bundled().contains("Compile"));
    }
}
