package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** What PersonsWords keeps of the seats his last message named by their hire words (S2 W6): it is the set a hire is passed in Single. */
class PersonsWordsHireSeatsTest {

    @Test
    void theSeatsSaidWithAMessageAreReadBackByTheKey() {
        String key = "persons-words-hire-seats-read";

        PersonsWords.said(key, "fix this /debug please", Set.of("debugger"));

        assertEquals(Set.of("debugger"), PersonsWords.hireSeatsOf(key));
        assertEquals(Optional.of("fix this /debug please"), PersonsWords.lastSaid(key), "the text is recorded as the two-argument said does");
    }

    @Test
    void aLaterSaidReplacesTheSet() {
        String key = "persons-words-hire-seats-replace";
        PersonsWords.said(key, "fix this /debug please", Set.of("debugger"));

        PersonsWords.said(key, "now /review it", Set.of("reviewer"));

        assertEquals(Set.of("reviewer"), PersonsWords.hireSeatsOf(key), "the earlier set is gone, not added to");
    }

    @Test
    void theTwoArgumentSaidLeavesTheSetEmpty() {
        String key = "persons-words-hire-seats-two-args";
        PersonsWords.said(key, "fix this /debug please", Set.of("debugger"));

        PersonsWords.said(key, "just text");

        assertEquals(Set.of(), PersonsWords.hireSeatsOf(key));
        assertEquals(Optional.of("just text"), PersonsWords.lastSaid(key));
    }

    @Test
    void anUnknownOrNullKeyGivesAnEmptySetAndNeverNull() {
        assertNotNull(PersonsWords.hireSeatsOf("persons-words-hire-seats-nobody"));
        assertTrue(PersonsWords.hireSeatsOf("persons-words-hire-seats-nobody").isEmpty());
        assertNotNull(PersonsWords.hireSeatsOf(null));
        assertTrue(PersonsWords.hireSeatsOf(null).isEmpty());
    }
}
