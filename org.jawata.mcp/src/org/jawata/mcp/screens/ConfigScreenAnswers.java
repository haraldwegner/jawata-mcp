package org.jawata.mcp.screens;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.engine.SeatSettings;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The three seat-configuration calls of the screens (28l S6, group 2), over the engine's seat settings: brainConnect gives the login
 * command the engine names for a brain, seatConfigSave gives the stored seat choices, and seatConfigApply replaces them and gives back
 * the choices the engine refused. The studio's spawning of the login program and its saved configuration files are left to the studio.
 */
public final class ConfigScreenAnswers {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Set<String> CALLS = Set.of("brainConnect", "seatConfigSave", "seatConfigApply");

    private final SeatSettings seats;

    /**
     * Keeps the engine's seat settings; the brain login command, the stored seat choices and their replacement are read and written
     * through them.
     *
     * @param seats the engine's seat settings
     */
    public ConfigScreenAnswers(SeatSettings seats) {
        this.seats = seats;
    }

    /**
     * Returns the constant set of the three seat-configuration call names (brainConnect, seatConfigSave, seatConfigApply);
     * {@link #answer} takes only these and refuses any other.
     *
     * @return the three seat-configuration call names, the set that answer accepts
     */
    public Set<String> names() {
        return CALLS;
    }

    /**
     * Answers one of the three seat-configuration calls over the seat settings: brainConnect gives the login command of the named
     * brain, seatConfigSave gives the stored seat choices, and seatConfigApply replaces them and gives back the refused pairs. An
     * unknown brain throws IllegalArgumentException, and so does a name not held here.
     *
     * @param call the call's name, one of {@link #names()}
     * @param args the call's arguments as the screen sends them
     * @return the JSON of the brain's login command object, the array of stored seat choices, or the object holding the refused pairs
     * @throws IllegalArgumentException for a name this does not answer, or a brain the engine does not know
     */
    public JsonNode answer(String call, JsonNode args) {
        return switch (call) {
            case "brainConnect" -> brainConnect(args.path("brain").asText());
            case "seatConfigSave" -> seatConfigSave();
            case "seatConfigApply" -> seatConfigApply(args.path("choices"));
            default -> throw new IllegalArgumentException(call + " is not a call the seat configuration makes.");
        };
    }

    /** The login command the engine names for the brain; the studio spawns it, the service only says what it is. */
    private JsonNode brainConnect(String brain) {
        for (SeatSettings.Brain row : seats.brains()) {
            if (row.id().equals(brain)) {
                return JSON.createObjectNode().put("id", brain).put("loginCommand", row.loginCommand());
            }
        }
        throw new IllegalArgumentException("the engine does not know a brain called " + brain);
    }

    /** The stored choices, one row per seat: the brain (empty when absent), and the model only when there is one. */
    private JsonNode seatConfigSave() {
        ArrayNode rows = JSON.createArrayNode();
        for (Map<String, String> choice : seats.storedSeatChoices()) {
            if (!choice.containsKey("seat")) {
                continue;
            }
            ObjectNode row = rows.addObject().put("seat", choice.get("seat")).put("brain", choice.getOrDefault("brain", ""));
            String model = choice.getOrDefault("model", "");
            if (!model.isEmpty()) {
                row.put("model", model);
            }
        }
        return rows;
    }

    /** Replaces every stored choice with these, a missing model sent as an empty string; the engine's refused pairs are the answer. */
    private JsonNode seatConfigApply(JsonNode choices) {
        List<Map<String, String>> rows = new ArrayList<>();
        for (JsonNode choice : choices) {
            rows.add(Map.of("seat", choice.path("seat").asText(""), "brain", choice.path("brain").asText(""),
                "model", choice.path("model").asText("")));
        }
        Map<String, Object> result = seats.replaceStoredSeatChoices(rows);
        ObjectNode answer = JSON.createObjectNode();
        answer.set("refused", JSON.valueToTree(result.getOrDefault("refused", List.of())));
        return answer;
    }
}
