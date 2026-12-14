package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes 2e W18 (D13 item 7, row 28hb-250): an agent program's failure is said to the person in plain words. The reading of the
 * program's own words and the sentence made from them, without a program around them.
 */
class BrainFailureTest {

    private static final String CURSORS_WORDS = "RetriableError: [resource_exhausted] Error";

    @Test
    @DisplayName("2e W18: Cursor's text for a request its provider refused is read as turned away, and the sentence names the program and the model, says what it means, gives the three ways out and quotes the words")
    void aRefusedRequestIsSaidWithWhoWhatAndTheWaysOut() {
        BrainFailure failure = BrainFailure.ofError(CURSORS_WORDS).orElseThrow();
        String sentence = failure.sentence("cursor", Optional.of("grok-4.7"));

        assertAll(
            () -> assertEquals(BrainFailure.Meaning.TURNED_AWAY, failure.meaning()),
            () -> assertEquals(BrainRoster.labelOf("cursor") + " (model grok-4.7) did not answer: its provider turned the request away, which means the model is"
                + " under high load right now or a usage limit of the account is reached. Try again in a moment, choose another model, or choose another"
                + " agent for this role on the Seats page. The program's own words: \"" + CURSORS_WORDS + "\".", sentence),
            () -> assertTrue(failure.sentence("cursor", Optional.empty()).startsWith(BrainRoster.labelOf("cursor") + " did not answer"),
                "a program that offers no models is named without one"),
            () -> assertTrue(failure.sentence("", Optional.empty()).startsWith("The agent program did not answer"), "a program with no known name is not left out"));
    }

    @Test
    @DisplayName("2e W18: words this table does not know are quoted as the reason, with the ways out, and nothing is claimed about what they mean; a lost connection is said as one")
    void wordsThatAreNotKnownAreQuotedAndNotExplained() {
        BrainFailure unknown = BrainFailure.ofError("  internal: the planner crashed  ").orElseThrow();
        BrainFailure lost = BrainFailure.ofError("Connection lost, reconnecting to https://agentn.global.api5.cursor.sh").orElseThrow();

        assertAll(
            () -> assertEquals(BrainFailure.Meaning.NOT_KNOWN, unknown.meaning()),
            () -> assertEquals("The agent program did not answer and gave this reason: \"internal: the planner crashed\". Try again, choose another model, or"
                + " choose another agent for this role on the Seats page.", unknown.sentence("", Optional.empty())),
            () -> assertEquals(BrainFailure.Meaning.NO_CONNECTION, lost.meaning()),
            () -> assertTrue(lost.sentence("cursor", Optional.empty()).contains("lost the connection to its own service"), lost.sentence("cursor", Optional.empty())),
            () -> assertTrue(BrainFailure.ofError("").isEmpty() && BrainFailure.ofError(null).isEmpty(), "an error with no words was read as a reason"));
    }

    @Test
    @DisplayName("2e W18: an answer is a failure only when the whole of it is one line and that line is the program's error line")
    void onlyAWholeAnswerThatIsTheErrorLineIsAFailure() {
        assertAll(
            () -> assertEquals(BrainFailure.Meaning.TURNED_AWAY,
                BrainFailure.ofAnswer("Error: " + CURSORS_WORDS + "\n").map(BrainFailure::meaning).orElse(null), "the line with a line break after it"),
            () -> assertEquals("Error: " + CURSORS_WORDS, BrainFailure.ofAnswer("Error: " + CURSORS_WORDS).map(BrainFailure::said).orElse(""),
                "the program's words are kept as it wrote them"),
            () -> assertTrue(BrainFailure.ofAnswer(CURSORS_WORDS).isPresent(), "the line without its first word"),
            () -> assertFalse(BrainFailure.ofAnswer("The log holds this line:\nError: " + CURSORS_WORDS).isPresent(), "an answer that quotes the line"),
            () -> assertFalse(BrainFailure.ofAnswer("Error: " + CURSORS_WORDS + "\nI will try another way.").isPresent(), "an answer that goes on after the line"),
            () -> assertFalse(BrainFailure.ofAnswer("Error handling: [done] in the parser").isPresent(), "a sentence that only opens with the word Error"),
            () -> assertFalse(BrainFailure.ofAnswer("").isPresent() || BrainFailure.ofAnswer(null).isPresent(), "an empty answer"));
    }
}
