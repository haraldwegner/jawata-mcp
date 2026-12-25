package org.jawata.mcp.screens;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.engine.SeatSettings;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The six seat and brain calls of the screens (28l S6, group 1), answered in the JSON a screen shows, over the engine's seat settings.
 * A screen holds nothing: the held switches and brains arrive as the argument {@code held}, a map of the engine's own setting keys to
 * values, and a change answers the seats as they would be with it held. A refusal is an {@link IllegalArgumentException} in the engine's
 * words. Nothing here is a screen or a host: the only host part, the PATH hint on a brain that is not installed, is left to the host.
 */
public final class SeatScreenAnswers {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Set<String> CALLS = Set.of("seatsView", "seatChange", "brainsStatus", "brainProbe", "conversationBrains",
        "conversationModels");

    private final SeatSettings seats;

    /**
     * Keeps the engine's seat settings; the seat views and changes, the brains, the probe and the conversation lists are all asked of
     * them.
     *
     * @param seats the engine's seat settings
     */
    public SeatScreenAnswers(SeatSettings seats) {
        this.seats = seats;
    }

    /**
     * Returns the constant set of the six seat and brain call names (seatsView, seatChange, brainsStatus, brainProbe,
     * conversationBrains, conversationModels); {@link #answer} takes only these and refuses any other.
     *
     * @return the six seat and brain call names, the set that answer accepts
     */
    public Set<String> names() {
        return CALLS;
    }

    /**
     * Answers one of the six seat and brain calls. seatsView and seatChange read the seats with the held switches the arguments give,
     * and seatChange answers the seats as they would be with its change held. brainsStatus, brainProbe, conversationBrains and
     * conversationModels read or probe the brains. A name not held here throws IllegalArgumentException.
     *
     * @param call the call's name, one of {@link #names()}
     * @param args the call's arguments as the screen sends them
     * @return the JSON the seat page shows: an object for seatsView, seatChange and brainProbe, an array for brainsStatus and the two conversation calls
     * @throws IllegalArgumentException for a name this does not answer, or a change the engine refuses
     */
    public JsonNode answer(String call, JsonNode args) {
        return switch (call) {
            case "seatsView" -> view(held(args));
            case "seatChange" -> change(held(args), args.path("seat").asText(), args.path("change"));
            case "brainsStatus" -> brainsStatus();
            case "brainProbe" -> brainProbe(args.path("brain").asText(), modelOf(args));
            case "conversationBrains" -> conversationBrains();
            case "conversationModels" -> conversationModels(args.path("brain").asText());
            default -> throw new IllegalArgumentException(call + " is not a call the seat screens make.");
        };
    }

    private static Map<String, String> held(JsonNode args) {
        Map<String, String> held = new LinkedHashMap<>();
        args.path("held").fields().forEachRemaining(entry -> held.put(entry.getKey(), entry.getValue().asText()));
        return held;
    }

    private static String modelOf(JsonNode args) {
        JsonNode model = args.path("model");
        return model.isTextual() && !model.asText().isBlank() ? model.asText() : null;
    }

    private JsonNode view(Map<String, String> held) {
        SeatSettings.View view = seats.seats(held);
        ObjectNode answer = JSON.createObjectNode();
        ArrayNode rows = answer.putArray("seats");
        for (SeatSettings.Seat seat : view.seats()) {
            rows.addObject().put("name", seat.name()).put("command", seat.command().orElse(null)).put("purpose", seat.purpose())
                .put("when", seat.when()).put("on", seat.on()).put("brain", seat.brain()).put("model", seat.model().orElse(null))
                .put("customised", seat.customised()).put("acceptsUncontainedWrites", seat.acceptsUncontainedWrites());
        }
        view.errors().forEach(answer.putArray("errors")::add);
        view.refusals().forEach(answer.putArray("refusals")::add);
        return answer;
    }

    /** The seats as they would be with the change held, the engine's refusal thrown in its words. */
    private JsonNode change(Map<String, String> held, String seat, JsonNode change) {
        SeatSettings.Edited edited = seats.edit(held, seat, changeOf(change));
        if (edited.refusal().isPresent()) {
            throw new IllegalArgumentException(edited.refusal().get());
        }
        Map<String, String> next = new LinkedHashMap<>(held);
        next.putAll(edited.values());
        return view(next);
    }

    /** What the page's change means to the engine; the same mapping the host's page makes, in the same words. */
    private static SeatSettings.Change changeOf(JsonNode change) {
        String setting = change == null ? "" : change.path("setting").asText();
        return switch (setting) {
            case "enabled" -> {
                if (!change.path("value").isBoolean()) {
                    throw new IllegalArgumentException("A switch is true or false.");
                }
                yield SeatSettings.Change.switched(change.path("value").asBoolean());
            }
            case "brain" -> SeatSettings.Change.brain(change.path("brain").asText(), text(change, "model"));
            case "reset" -> SeatSettings.Change.reset();
            case "workflow" -> SeatSettings.Change.place(change.path("parent").asText(), change.path("role").asText(), text(change, "escalatesTo"));
            case "workflowDefault" -> SeatSettings.Change.defaultPlace();
            default -> throw new IllegalArgumentException((setting.isEmpty() ? "A change with no setting" : setting)
                + " is not a change these pages make.");
        };
    }

    private static String text(JsonNode change, String field) {
        JsonNode value = change.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private ArrayNode brainsStatus() {
        ArrayNode brains = JSON.createArrayNode();
        for (SeatSettings.Brain brain : seats.brains()) {
            String reason = brain.installed() ? brain.reason().orElse(null) : brain.reason().orElse(brain.label() + " was not found.");
            ObjectNode row = brains.addObject().put("id", brain.id()).put("label", brain.label()).put("installed", brain.installed())
                .put("login", brain.login()).put("reason", reason).put("loginCommand", brain.loginCommand()).put("hirable", brain.hirable())
                .put("takesModel", brain.takesModel()).put("writesHeldByInstruction", brain.writesHeldByInstruction());
            if (brain.models().isPresent()) {
                brain.models().get().forEach(row.putArray("models")::add);
            } else {
                row.putNull("models");
            }
        }
        return brains;
    }

    private JsonNode brainProbe(String brain, String model) {
        SeatSettings.Probe probe = seats.probe(brain, model);
        ObjectNode answer = JSON.createObjectNode().put("brain", probe.brain()).put("ok", probe.ok()).put("answer", probe.answer().orElse(null))
            .put("seconds", probe.seconds()).put("error", probe.error().orElse(null)).put("loginCommand", probe.loginCommand());
        if (probe.costUsd().isPresent()) {
            answer.put("costUsd", probe.costUsd().get());
        } else {
            answer.putNull("costUsd");
        }
        probe.modelsUsed().forEach(answer.putArray("modelsUsed")::add);
        return answer;
    }

    private ArrayNode conversationBrains() {
        ArrayNode brains = JSON.createArrayNode();
        for (SeatSettings.ConversationBrain brain : seats.conversationBrains()) {
            brains.addObject().put("id", brain.id()).put("label", brain.label()).put("ready", brain.ready())
                .put("install", brain.install().orElse(null));
        }
        return brains;
    }

    private ArrayNode conversationModels(String brain) {
        ArrayNode models = JSON.createArrayNode();
        seats.conversationModels(brain).forEach(models::add);
        return models;
    }
}
