package org.jawata.mcp.screens;

import java.util.Set;

import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.ToolCalls;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The table of the engine-owned screen calls (28l S6, thirteen after C4fix): the thirteen names, each handed to the one helper that
 * answers it. The engine knows no screen; this is only the list of what the engine answers for the screens, in one place.
 */
public final class ScreenAnswers {

    /** The ten calls group 1 answers (seat and memory), and the three group 2 answers (seat configuration and brain connect). */
    private static final Set<String> NAMES = Set.of(
        "seatsView", "seatChange", "brainsStatus", "brainProbe", "conversationBrains", "conversationModels",
        "knowledgeStatus", "experienceVerb", "fieldStatus", "fieldSetSilence",
        "brainConnect", "seatConfigSave", "seatConfigApply");

    private final SeatScreenAnswers seat;
    private final MemoryScreenAnswers memory;
    private final ConfigScreenAnswers config;

    /**
     * Builds the three helpers: the seat and configuration answers over the seat settings, and the memory answers over the
     * engine's tool calls.
     *
     * @param seats the engine's seat settings, which the seat and configuration answers read and change
     * @param tools the engine's tool calls, which the memory answers are asked through
     */
    public ScreenAnswers(SeatSettings seats, ToolCalls tools) {
        this.seat = new SeatScreenAnswers(seats);
        this.memory = new MemoryScreenAnswers(tools);
        this.config = new ConfigScreenAnswers(seats);
    }

    /**
     * Returns the constant table of the thirteen call names, the same thirteen the three helpers' names hold together; {@link #answer}
     * takes only these and refuses any other.
     *
     * @return the thirteen call names, the same set that answer accepts
     */
    public Set<String> names() {
        return NAMES;
    }

    /**
     * Answers one screen call by handing it to the helper whose names hold it, in the order seat, memory, configuration. A
     * name none of the three holds throws IllegalArgumentException; a helper's own refusal or failure passes through unchanged.
     *
     * @param call the call's name, one of {@link #names()}
     * @param args the call's arguments as the screen sends them
     * @return the JSON that the helper holding the call answers with, as that helper gives it
     * @throws IllegalArgumentException for a name this does not answer, or a refusal of the helper that owns it
     */
    public JsonNode answer(String call, JsonNode args) {
        if (seat.names().contains(call)) {
            return seat.answer(call, args);
        }
        if (memory.names().contains(call)) {
            return memory.answer(call, args);
        }
        if (config.names().contains(call)) {
            return config.answer(call, args);
        }
        throw new IllegalArgumentException(call + " is not a call the screens make.");
    }
}
