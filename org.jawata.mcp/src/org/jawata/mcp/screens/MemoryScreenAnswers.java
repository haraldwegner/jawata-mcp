package org.jawata.mcp.screens;

import java.util.Set;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The four memory and field calls of the screens (28l S6, group 1), answered in the JSON a screen shows, over the engine's published
 * {@code experience} and {@code field} tools. A screen holds nothing and asks the person nothing: the host's store mode, its questions
 * before a verb that replaces or removes entries, and the file a dialog chose are left to the host. A refusal is an
 * {@link IllegalArgumentException} in the engine's words, and a tool that does not answer is an {@link IllegalStateException}.
 */
public final class MemoryScreenAnswers {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Set<String> CALLS = Set.of("knowledgeStatus", "experienceVerb", "fieldStatus", "fieldSetSilence");

    /** The verbs a screen may ask for that the host answers itself: each asks the person first, or needs a file the host chose. */
    private static final Set<String> HOST_VERBS = Set.of("load", "backup", "export", "import", "restore", "wipe", "retire_rule", "cleanUp");

    /** Slower than this and a recall has already given up by the time it answers. */
    private static final int STORE_SLOW_MILLIS = 1200;

    private final ToolCalls tools;

    /**
     * Keeps the engine's tool calls; every memory and field answer is asked of the experience and field tools through them.
     *
     * @param tools the engine's tool calls
     */
    public MemoryScreenAnswers(ToolCalls tools) {
        this.tools = tools;
    }

    /**
     * Returns the constant set of the four memory and field call names (knowledgeStatus, experienceVerb, fieldStatus,
     * fieldSetSilence); {@link #answer} takes only these and refuses any other.
     *
     * @return the four memory and field call names, the set that answer accepts
     */
    public Set<String> names() {
        return CALLS;
    }

    /**
     * Answers one of the four memory and field calls. knowledgeStatus asks the experience tool for its stats; experienceVerb answers
     * list, promote and promote_rule through it, and refuses the host's own verbs and any other; fieldStatus reads the field tool's
     * pile and the store's health from one recall; fieldSetSilence sets the silence and then answers as fieldStatus does. A tool the
     * engine does not publish, or a failed answer, throws IllegalStateException.
     *
     * @param call the call's name, one of {@link #names()}
     * @param args the call's arguments as the screen sends them
     * @return the JSON the memory page shows: the store stats object, the list or promotion answer of experienceVerb, or the field status object with the store's health
     * @throws IllegalArgumentException for a name this does not answer, or a verb or switch the engine refuses
     */
    public JsonNode answer(String call, JsonNode args) {
        return switch (call) {
            case "knowledgeStatus" -> knowledgeStatus();
            case "experienceVerb" -> experienceVerb(args);
            case "fieldStatus" -> fieldStatus();
            case "fieldSetSilence" -> fieldSetSilence(args);
            default -> throw new IllegalArgumentException(call + " is not a call the memory screens make.");
        };
    }

    private JsonNode knowledgeStatus() {
        ObjectNode status = JSON.createObjectNode();
        status.set("stats", data(raw("experience", kind("stats"))));
        return status;
    }

    private JsonNode experienceVerb(JsonNode args) {
        String verb = args.path("verb").asText();
        JsonNode inner = args.path("args");
        if (HOST_VERBS.contains(verb)) {
            throw new IllegalArgumentException(verb + " is answered by the host's own page, not by the engine service.");
        }
        return switch (verb) {
            case "list" -> data(raw("experience", listArguments(inner)));
            case "promote" -> data(raw("experience", kind("promote").put("id", text(inner, "id"))));
            case "promote_rule" -> data(raw("experience", ruleArguments(inner)));
            default -> throw new IllegalArgumentException(verb + " is not a store action this page may ask for.");
        };
    }

    /** The engine's field pile, and the store's health from one recall that cannot match anything. */
    private JsonNode fieldStatus() {
        ObjectNode status = JSON.createObjectNode();
        status.set("pile", data(raw("field", JSON.createObjectNode().put("action", "pile").put("limit", 1000000))));
        long started = System.nanoTime();
        ToolResponse store = raw("experience", storeCheck());
        long millis = (System.nanoTime() - started) / 1_000_000;
        String health = !store.isSuccess() ? "unavailable" : millis > STORE_SLOW_MILLIS ? "slow" : "healthy";
        ObjectNode reading = status.putObject("store").put("health", health).put("millis", millis).put("slowAboveMillis", STORE_SLOW_MILLIS);
        if (health.equals("unavailable")) {
            reading.put("why", store.getError() == null ? "the knowledge store did not answer" : store.getError().getMessage());
        } else if (health.equals("slow")) {
            reading.put("why", "a recall took " + millis + " ms");
        }
        return status;
    }

    /** The switch set as given, then the reading as fieldStatus gives it. */
    private JsonNode fieldSetSilence(JsonNode args) {
        JsonNode silenced = args.path("silenced");
        if (!silenced.isBoolean()) {
            throw new IllegalArgumentException("fieldSetSilence needs silenced, true or false.");
        }
        data(raw("field", JSON.createObjectNode().put("action", "silence").put("silenced", silenced.asBoolean())));
        return fieldStatus();
    }

    private static ObjectNode storeCheck() {
        return JSON.createObjectNode().put("kind", "recall").put("lane", "experience")
            .put("symptom", "jawata screen store check").put("budget_ms", 10000);
    }

    private static ObjectNode listArguments(JsonNode args) {
        ObjectNode list = kind("list").put("limit", Math.min(200, Math.max(1, args.path("limit").asInt(200))));
        if (args.path("type").isTextual()) {
            list.put("type", args.path("type").asText());
        }
        return list;
    }

    private static ObjectNode ruleArguments(JsonNode args) {
        ObjectNode rule = kind("promote_rule").put("summary", text(args, "summary"));
        ArrayNode ids = rule.putArray("ids");
        args.path("ids").forEach(id -> ids.add(id.asText()));
        return rule;
    }

    private static ObjectNode kind(String kind) {
        return JSON.createObjectNode().put("kind", kind);
    }

    private static String text(JsonNode args, String field) {
        JsonNode value = args.path(field);
        if (!value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException("This action needs " + field + ".");
        }
        return value.asText();
    }

    private ToolResponse raw(String name, ObjectNode arguments) {
        try {
            return tools.callTool(name, arguments);
        } catch (ToolNotFoundException notPublished) {
            throw new IllegalStateException(name + " is not a tool this engine publishes.", notPublished);
        }
    }

    /** The data of an answer that succeeded, or the engine's own words as the failure. */
    private static JsonNode data(ToolResponse response) {
        if (!response.isSuccess()) {
            throw new IllegalStateException(response.getError() == null ? "The engine did not answer." : response.getError().getMessage());
        }
        return JSON.valueToTree(response.getData());
    }
}
