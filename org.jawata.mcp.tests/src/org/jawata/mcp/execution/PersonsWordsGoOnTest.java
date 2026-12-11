package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i 1.5 C2a-1: the person's typed "go on" is matched the way the release word is matched (PersonsWords.RELEASE): the whole message and
 * nothing else in it, in any case, with whitespace around it and at most one "." or "!" after it.
 */
class PersonsWordsGoOnTest {

    @Test
    @DisplayName("exactly 'go on' is the person's go-on")
    void exactlyGoOnIsTrue() {
        assertTrue(PersonsWords.saidGoOn("go on"));
    }

    @Test
    @DisplayName("the release word's case variant ('Release it', 'RELEASE.') is accepted for go on: 'Go on', 'GO ON'")
    void anyCaseIsTrue() {
        assertTrue(PersonsWords.saidGoOn("Go on"));
        assertTrue(PersonsWords.saidGoOn("GO ON"));
    }

    @Test
    @DisplayName("the release word's trailing '.' ('RELEASE.') and its '!' are accepted for go on")
    void aTrailingFullStopOrBangIsTrue() {
        assertTrue(PersonsWords.saidGoOn("go on."));
        assertTrue(PersonsWords.saidGoOn("GO ON."));
        assertTrue(PersonsWords.saidGoOn("Go on!"));
    }

    @Test
    @DisplayName("the release word's surrounding whitespace is accepted for go on, including a newline, and more than one space between the words")
    void surroundingWhitespaceIsTrue() {
        assertTrue(PersonsWords.saidGoOn("  go on  "));
        assertTrue(PersonsWords.saidGoOn("\ngo on\n"));
        assertTrue(PersonsWords.saidGoOn("go on \t."));
        assertTrue(PersonsWords.saidGoOn("go  on"));
    }

    @Test
    @DisplayName("what the release word refuses is refused for go on: other punctuation, two stops, a question, the words run together")
    void whatTheReleaseWordRefusesIsFalse() {
        for (String refused : List.of("go on?", "go on..", "go on,", "go on;", "goon", "go-on", "go on!!", "\"go on\"")) {
            assertFalse(PersonsWords.saidGoOn(refused), "'" + refused + "' is not the whole message 'go on' and was taken as it");
        }
    }

    @Test
    @DisplayName("a longer message that contains 'go on' is not the go-on")
    void aMessageContainingGoOnIsFalse() {
        for (String longer : List.of("please go on with it", "go on now", "do not go on", "go on\nand then stop", "so go on", "go on please")) {
            assertFalse(PersonsWords.saidGoOn(longer), "'" + longer + "' only contains go on and was taken as it");
        }
    }

    @Test
    @DisplayName("null, empty and blank are not the go-on")
    void nullEmptyAndBlankAreFalse() {
        assertFalse(PersonsWords.saidGoOn(null));
        assertFalse(PersonsWords.saidGoOn(""));
        assertFalse(PersonsWords.saidGoOn("   "));
        assertFalse(PersonsWords.saidGoOn("\n"));
    }

    @Test
    @DisplayName("the release word's answers for the same shapes are unchanged: 'Release it' and 'RELEASE.' still give it, 'do not release yet' does not")
    void theReleaseWordsAnswersAreUnchanged() {
        String key = "go-on-beside-release-" + System.nanoTime();
        for (String ordered : List.of("Release it", "RELEASE.", "  release  ", "release!")) {
            PersonsWords.said(key, ordered);
            assertTrue(PersonsWords.gaveTheReleaseWord(key), "'" + ordered + "' was the release word and is no longer");
        }
        for (String mentioned : List.of("do not release yet", "release?", "go on", "release notes look wrong")) {
            PersonsWords.said(key, mentioned);
            assertFalse(PersonsWords.gaveTheReleaseWord(key), "'" + mentioned + "' is not the release word and was taken as it");
        }
        PersonsWords.said(key, "release");
        assertFalse(PersonsWords.saidGoOn(PersonsWords.lastSaid(key).orElse(null)), "the release word was taken for go on");
    }
}
