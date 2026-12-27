package org.jawata.mcp.learn;

import java.time.Instant;
import java.util.List;

/**
 * One finding an agent entered into a sprint of the record (28i S2 2.1): what was found, on whose word, under which stage it is worked, how far
 * it has got and what was done to it. A finding is OPEN when entered, BUILT when the engine saw a check run clean for it, and SEEN_LIVE only on
 * his word; the history keeps every action, and the row of the step to BUILT names the check the engine saw.
 *
 * @param id         the engine's id, unique in the sprint ({@code f1}, {@code f2}, ...)
 * @param sourceSeat the seat whose word the finding is
 * @param sourceKind what kind of word it was
 * @param text       what was found
 * @param home       the id of the stage of the sprint the finding is worked under
 * @param state      how far the finding has got
 * @param enteredAt  when the engine entered it
 * @param history    every action taken on the finding, in order
 */
public record SprintFinding(String id, String sourceSeat, String sourceKind, String text, String home, State state, Instant enteredAt,
        List<Row> history) {

    /** How far a finding has got. */
    public enum State { OPEN, BUILT, SEEN_LIVE }

    /**
     * One action taken on a finding.
     *
     * @param at    when
     * @param by    who: the channel the call arrived on, or {@code engine} for what the engine saw itself
     * @param what  the action: entered, built or seenLive
     * @param words the words of the action: the text entered, the check the engine saw (its tool and arguments) or the words he gave
     */
    public record Row(Instant at, String by, String what, String words) {
    }

    public SprintFinding {
        history = List.copyOf(history);
    }
}
