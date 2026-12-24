package org.jawata.mcp.screens;

import java.util.Set;

import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.ToolCalls;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The table of the engine-owned screen calls (28l S6): the fifteen names, each handed to the one helper that answers it. The engine
 * knows no screen; this is only the list of what the engine answers for the screens, in one place.
 */
public final class ScreenAnswers {

    /** The ten calls group 1 answers (seat and memory), and the five group 2 answers (health and seat configuration). */
    private static final Set<String> NAMES = Set.of(
        "seatsView", "seatChange", "brainsStatus", "brainProbe", "conversationBrains", "conversationModels",
        "knowledgeStatus", "experienceVerb", "fieldStatus", "fieldSetSilence",
        "resolutionStatus", "engineVersions", "brainConnect", "seatConfigSave", "seatConfigApply");

    private final SeatScreenAnswers seat;
    private final MemoryScreenAnswers memory;
    private final HealthScreenAnswers health;
    private final ConfigScreenAnswers config;

    public ScreenAnswers(SeatSettings seats, ToolCalls tools) {
        this.seat = new SeatScreenAnswers(seats);
        this.memory = new MemoryScreenAnswers(tools);
        this.health = new HealthScreenAnswers(tools);
        this.config = new ConfigScreenAnswers(seats);
    }

    /** The names of the fifteen calls this answers. */
    public Set<String> names() {
        return NAMES;
    }

    /**
     * @param call the call's name, one of {@link #names()}
     * @param args the call's arguments as the screen sends them
     * @return the answer, in the shape the screen reads
     * @throws IllegalArgumentException for a name this does not answer, or a refusal of the helper that owns it
     */
    public JsonNode answer(String call, JsonNode args) {
        if (seat.names().contains(call)) {
            return seat.answer(call, args);
        }
        if (memory.names().contains(call)) {
            return memory.answer(call, args);
        }
        if (health.names().contains(call)) {
            return health.answer(call, args);
        }
        if (config.names().contains(call)) {
            return config.answer(call, args);
        }
        throw new IllegalArgumentException(call + " is not a call the screens make.");
    }
}
