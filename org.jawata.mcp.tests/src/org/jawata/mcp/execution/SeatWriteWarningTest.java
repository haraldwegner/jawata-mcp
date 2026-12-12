package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes 2d, row C27-51, decision 16 (2026-12-12): a seat that must not write, on a brain whose writes nothing but an instruction holds
 * back, gets a warning sentence, and only then. The sentence uses the containment's own words and says the hire runs: it is a warning, never
 * a refusal.
 */
class SeatWriteWarningTest {

    private static final WriteContainment INSTRUCTION = WriteContainment.instruction("the brain is asked not to write", "the files it changed are listed");

    @Test
    @DisplayName("C27-51: a seat that must not write on an INSTRUCTION containment is warned, naming the seat, the brain and the containment's own words, and the hire runs")
    void aSeatThatMustNotWriteOnAnInstructionIsWarned() {
        Optional<String> warning = SeatWriteWarning.of("architect", false, "cursor", INSTRUCTION);

        assertTrue(warning.isPresent(), "no warning for a seat that must not write on a brain held only by an instruction");
        assertAll(
            () -> assertTrue(warning.get().contains("architect"), "the seat is not named: " + warning.get()),
            () -> assertTrue(warning.get().contains("cursor"), "the brain is not named: " + warning.get()),
            () -> assertTrue(warning.get().contains(INSTRUCTION.report()), "the containment's own words are not used: " + warning.get()),
            () -> assertTrue(warning.get().contains("runs"), "the sentence does not say the hire runs: " + warning.get()));
    }

    @Test
    @DisplayName("C27-51: the same seat on a MECHANISM containment gets no warning")
    void theSameSeatOnAMechanismGetsNone() {
        assertEquals(Optional.empty(), SeatWriteWarning.of("architect", false, "claude-code", WriteContainment.mechanism("the program's plan mode refuses a write")));
    }

    @Test
    @DisplayName("C27-51: a seat that may write gets none from this class, whatever holds the brain back")
    void aSeatThatMayWriteGetsNone() {
        assertAll(
            () -> assertEquals(Optional.empty(), SeatWriteWarning.of("developer", true, "cursor", INSTRUCTION)),
            () -> assertEquals(Optional.empty(), SeatWriteWarning.of("developer", true, "antigravity", WriteContainment.none("nothing is asked of it"))));
    }

    @Test
    @DisplayName("C27-51: a seat that must not write on a NONE containment is warned")
    void aSeatThatMustNotWriteOnNothingIsWarned() {
        WriteContainment none = WriteContainment.none("this brain offers no bound");
        Optional<String> warning = SeatWriteWarning.of("pm", false, "antigravity", none);

        assertTrue(warning.isPresent(), "no warning for a seat that must not write on a brain nothing holds back");
        assertAll(
            () -> assertTrue(warning.get().contains("pm") && warning.get().contains("antigravity"), "seat or brain not named: " + warning.get()),
            () -> assertTrue(warning.get().contains(none.report()), "the containment's own words are not used: " + warning.get()));
    }
}
