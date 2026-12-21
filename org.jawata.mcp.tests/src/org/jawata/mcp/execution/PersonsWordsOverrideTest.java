package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.jawata.mcp.execution.PersonsWords.OverrideWord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i R1.1 R-A3(b): his typed {@code /override <sprint> spec|plan|checkpoint <stage>} is read by one rule, the whole message and nothing else in it.
 */
class PersonsWordsOverrideTest {

    @Test
    @DisplayName("R-A3b: '/override s spec' and '/override s plan' parse to the sprint and the step, with no stage")
    void specAndPlanParse() {
        assertEquals(Optional.of(new OverrideWord("s", "spec", "")), PersonsWords.overrideIn("/override s spec"));
        assertEquals(Optional.of(new OverrideWord("s", "plan", "", "")), PersonsWords.overrideIn("/override s plan"));
        assertEquals(Optional.of(new OverrideWord("28i", "plan", "", "")), PersonsWords.overrideIn("/override 28i plan"));
    }

    @Test
    @DisplayName("R-A3b: '/override 28h plan 2e' parses to the sprint, the step plan, no stage and the phase 2e")
    void planWithAPhaseParses() {
        assertEquals(Optional.of(new OverrideWord("28h", "plan", "", "2e")), PersonsWords.overrideIn("/override 28h plan 2e"));
        assertEquals(Optional.of(new OverrideWord("s", "plan", "", "please")), PersonsWords.overrideIn("/override s plan please"));
    }

    @Test
    @DisplayName("R-A3b: '/override s checkpoint S1' parses to the sprint, the step checkpoint and the stage")
    void checkpointParsesWithItsStage() {
        assertEquals(Optional.of(new OverrideWord("s", "checkpoint", "S1")), PersonsWords.overrideIn("/override s checkpoint S1"));
    }

    @Test
    @DisplayName("R-A3b: the message is trimmed and any run of whitespace between the parts is one separator")
    void whitespaceIsTolerated() {
        assertEquals(Optional.of(new OverrideWord("s", "spec", "")), PersonsWords.overrideIn("  /override   s \t spec \n"));
        assertEquals(Optional.of(new OverrideWord("s", "checkpoint", "S2")), PersonsWords.overrideIn("/override\ts\n checkpoint   S2"));
    }

    @Test
    @DisplayName("R-A3b: text that is not the whole form answers nothing: ordinary messages, a prefix, the word in other case, a missing sprint, an unknown step, a checkpoint without a stage, extra words")
    void everyOtherTextAnswersNothing() {
        for (String other : new String[] {
            "hello", "", "override s spec", "please /override s spec", "/Override s spec", "/OVERRIDE s spec", "/override", "/override s",
            "/override spec", "/override s nonsense", "/override s checkpoint", "/override s spec now", "/override s plan 2e extra", "/override s spec 2e",
            "/override s checkpoint S1 extra", "/override s Spec", "do /override s spec", "/overrides s spec"}) {
            assertEquals(Optional.empty(), PersonsWords.overrideIn(other), "'" + other + "' is not the override form");
        }
        assertEquals(Optional.empty(), PersonsWords.overrideIn(null));
    }
}
