package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The run the person started with the host command "Run the marked stages" (sprint 28i, 1.5 (b1)): it belongs to the chat it was started
 * in, and "paused" is a fact of the run.
 */
class RunTest {

    @Test
    @DisplayName("a new run is not paused")
    void aNewRunIsNotPaused() {
        Run run = new Run();

        assertFalse(run.paused(), "a new run starts paused");
    }

    @Test
    @DisplayName("pause makes paused() true")
    void pauseMakesItPaused() {
        Run run = new Run();

        run.pause();

        assertTrue(run.paused(), "the run is not paused after pause()");
    }

    @Test
    @DisplayName("resume clears the paused flag")
    void resumeClearsThePausedFlag() {
        Run run = new Run();
        run.pause();

        run.resume();

        assertFalse(run.paused(), "the run is still paused after resume()");
    }
}
