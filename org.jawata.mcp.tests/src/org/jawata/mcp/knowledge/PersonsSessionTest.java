package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one shared test of whether a session is the person's, {@link PersonsSession#isPersons(String, String)}: the same answers as the
 * History listing gave before the test was shared.
 */
class PersonsSessionTest {

    @Test
    @DisplayName("a null client is not the person's")
    void aNullClientIsNotHis() {
        assertFalse(PersonsSession.isPersons(null, "hello"));
    }

    @Test
    @DisplayName("an empty client is not the person's")
    void anEmptyClientIsNotHis() {
        assertFalse(PersonsSession.isPersons("", "hello"));
    }

    @Test
    @DisplayName("a blank client is not the person's")
    void aBlankClientIsNotHis() {
        assertFalse(PersonsSession.isPersons("   ", "hello"));
    }

    @Test
    @DisplayName("claude-code-machine is not the person's")
    void claudeCodeMachineIsNotHis() {
        assertFalse(PersonsSession.isPersons("claude-code-machine", "hello"));
    }

    @Test
    @DisplayName("cursor-machine is not the person's")
    void cursorMachineIsNotHis() {
        assertFalse(PersonsSession.isPersons("cursor-machine", "hello"));
    }

    @Test
    @DisplayName("claude-code with a plain title is the person's")
    void claudeCodeWithAPlainTitleIsHis() {
        assertTrue(PersonsSession.isPersons("claude-code", "hello"));
    }

    @Test
    @DisplayName("a title that starts 'You are jawata' is not the person's")
    void aPrincipalPromptIsNotHis() {
        assertFalse(PersonsSession.isPersons("claude-code", "You are jawata, the principal"));
    }

    @Test
    @DisplayName("a seat's prompt with more words after it is not the person's")
    void aSeatPromptWithMoreWordsIsNotHis() {
        assertFalse(PersonsSession.isPersons("claude-code", "You are the chief engineer seat. Do this"));
    }

    @Test
    @DisplayName("a seat's prompt that ends at the word seat is not the person's")
    void aSeatPromptEndingAtSeatIsNotHis() {
        assertFalse(PersonsSession.isPersons("claude-code", "You are the chief engineer seat"));
    }

    @Test
    @DisplayName("'You are not a seat' is the person's")
    void youAreNotASeatIsHis() {
        assertTrue(PersonsSession.isPersons("claude-code", "You are not a seat"));
    }
}
