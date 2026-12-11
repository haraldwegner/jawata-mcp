package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i 1.9 I4a1: PersonsWords.isReleaseWord(typed) says whether a typed message is the release word, by the one pattern RELEASE, so
 * the order can be opened from the typed text without a tool-session key. It has no state and no side effect.
 */
class PersonsWordsIsReleaseWordTest {

    @Test
    @DisplayName("every form of the release word is the release word")
    void theReleaseWordFormsAreTrue() {
        for (String form : List.of("release", "Release it", "RELEASE.", "/release", "/release v4.6.8", "release now", "please release it",
                "release it now", "please release it now", "release 4.6.8", "  release  ", "release!")) {
            assertTrue(PersonsWords.isReleaseWord(form), "'" + form + "' is the release word and was not taken as it");
        }
    }

    @Test
    @DisplayName("a message that only mentions release, negates it or asks about it is not the release word")
    void theMentionsAreFalse() {
        for (String mention : List.of("do not release yet", "don't release", "release notes look wrong, fix them", "is it ready to release?",
                "fix this, then we can release", "the log says: release failed", "not now, release later", "release?", "go on")) {
            assertFalse(PersonsWords.isReleaseWord(mention), "'" + mention + "' is not the release word and was taken as it");
        }
    }

    @Test
    @DisplayName("empty and null are not the release word, and null throws nothing")
    void emptyAndNullAreFalse() {
        assertFalse(PersonsWords.isReleaseWord(""));
        assertFalse(assertDoesNotThrow(() -> PersonsWords.isReleaseWord(null)));
    }

    @Test
    @DisplayName("said keeps only the last message of a key, and isReleaseWord answers for what lastSaid returns: the release word, then a mention of it")
    void saidKeepsOnlyTheLastMessageAndIsReleaseWordAnswersForIt() {
        String key = "is-release-word-last-" + System.nanoTime();
        String other = "is-release-word-other-" + System.nanoTime();
        PersonsWords.said(key, "release v1.2.3");
        PersonsWords.said(other, "do not release yet");
        assertEquals(Optional.of("release v1.2.3"), PersonsWords.lastSaid(key), "the release word was not kept as the key's last message");
        assertTrue(PersonsWords.isReleaseWord(PersonsWords.lastSaid(key).orElse(null)), "the key's last message is the release word and was not taken as it");
        assertEquals(Optional.of("do not release yet"), PersonsWords.lastSaid(other), "another key's message was mixed with the first key's");
        assertFalse(PersonsWords.isReleaseWord(PersonsWords.lastSaid(other).orElse(null)), "a mention of release was taken as the release word");
        PersonsWords.said(key, "do not release yet");
        assertEquals(Optional.of("do not release yet"), PersonsWords.lastSaid(key), "the key's later message did not replace the release word");
        assertFalse(PersonsWords.isReleaseWord(PersonsWords.lastSaid(key).orElse(null)), "an older release word still counted after a later message");
    }

    @Test
    @DisplayName("it has no state: the same text answers the same twice, and a call leaves what a key last said untouched")
    void itHasNoState() {
        assertEquals(PersonsWords.isReleaseWord("release"), PersonsWords.isReleaseWord("release"));
        assertEquals(PersonsWords.isReleaseWord("go on"), PersonsWords.isReleaseWord("go on"));
        String key = "is-release-word-no-state-" + System.nanoTime();
        PersonsWords.said(key, "carry on");
        PersonsWords.isReleaseWord("release");
        assertEquals(Optional.of("carry on"), PersonsWords.lastSaid(key), "asking isReleaseWord changed what a key last said");
        String silent = "is-release-word-silent-" + System.nanoTime();
        PersonsWords.isReleaseWord("release");
        assertEquals(Optional.empty(), PersonsWords.lastSaid(silent), "asking isReleaseWord made a key that said nothing say something");
    }
}
