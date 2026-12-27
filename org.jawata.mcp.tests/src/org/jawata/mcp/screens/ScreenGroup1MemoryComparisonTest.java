package org.jawata.mcp.screens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Group 1 of the screen-calls step (28l S6), memory and field calls: for each of the four, the answer the engine's service gives over
 * canned published answers is compared with the answer recorded from jawata-eclipse commit 0203021
 * (test-resources/screens/group1-memory-eclipse-0203021.json). Eclipse is not run here.
 */
class ScreenGroup1MemoryComparisonTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Set<String> FOUR = Set.of("knowledgeStatus", "experienceVerb", "fieldStatus", "fieldSetSilence");

    /**
     * Keys Eclipse answers that only the host or a measured clock supplies, as call:path. knowledgeStatus's mode is the host's store
     * setting; store.millis is the time one recall took, measured where the answer is made, so it differs on every run.
     */
    private static final Set<String> HOST_ONLY = Set.of("knowledgeStatus:mode", "fieldStatus:store.millis", "fieldSetSilence:store.millis");

    private static final JsonNode FIXTURE = loadRecording();

    private static JsonNode loadRecording() {
        try (InputStream in = ScreenGroup1MemoryComparisonTest.class.getResourceAsStream("/test-resources/screens/group1-memory-eclipse-0203021.json")) {
            return JSON.readTree(in);
        } catch (IOException unreadable) {
            throw new IllegalStateException("The recorded Eclipse answers could not be read.", unreadable);
        }
    }

    /** A stand-in engine: answers each call from the recording's published answers and keeps every call it was given. */
    private static final class Canned implements ToolCalls {
        private final JsonNode published;
        final List<ObjectNode> calls = new ArrayList<>();

        Canned(JsonNode published) {
            this.published = published;
        }

        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            String key = name + ":" + (arguments.has("kind") ? arguments.get("kind").asText() : arguments.path("action").asText());
            ObjectNode seen = JSON.createObjectNode().put("name", name);
            seen.set("arguments", arguments);
            calls.add(seen);
            JsonNode entry = published.get(key);
            if (entry == null) {
                throw new IllegalStateException("No canned answer for " + key);
            }
            if (!entry.path("success").asBoolean()) {
                return ToolResponse.error("TEST", entry.path("message").asText(), "canned");
            }
            return ToolResponse.success(entry.get("data"));
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    private static Canned canned(String call) {
        return new Canned(FIXTURE.path("calls").path(call).path("published"));
    }

    private static JsonNode inputs(String call) {
        return FIXTURE.path("calls").path(call).path("inputs");
    }

    private static ObjectNode withoutHostOnly(String call, JsonNode node) {
        ObjectNode copy = (ObjectNode) node.deepCopy();
        for (String path : HOST_ONLY) {
            if (path.startsWith(call + ":")) {
                remove(copy, path.substring(call.length() + 1));
            }
        }
        return copy;
    }

    private static void remove(ObjectNode node, String path) {
        int dot = path.indexOf('.');
        if (dot < 0) {
            node.remove(path);
        } else if (node.get(path.substring(0, dot)) instanceof ObjectNode inner) {
            remove(inner, path.substring(dot + 1));
        }
    }

    private static void assertAsEclipse(String call, JsonNode answer) {
        assertEquals(withoutHostOnly(call, FIXTURE.path("calls").path(call).path("answer")), withoutHostOnly(call, answer),
            call + " is answered as Eclipse answers it");
    }

    @Test
    void namesAreTheFourCalls() {
        assertEquals(FOUR, new MemoryScreenAnswers(canned("knowledgeStatus")).names());
    }

    @Test
    void anUnknownNameIsRefused() {
        MemoryScreenAnswers screen = new MemoryScreenAnswers(canned("knowledgeStatus"));
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
            () -> screen.answer("nobody", JSON.createObjectNode()));
        assertTrue(refused.getMessage().contains("nobody"), refused.getMessage());
    }

    @Test
    void knowledgeStatusIsAnsweredAsEclipseAnswers() {
        assertAsEclipse("knowledgeStatus", new MemoryScreenAnswers(canned("knowledgeStatus")).answer("knowledgeStatus", inputs("knowledgeStatus")));
    }

    @Test
    void experienceVerbIsAnsweredAsEclipseAnswers() {
        assertAsEclipse("experienceVerb", new MemoryScreenAnswers(canned("experienceVerb")).answer("experienceVerb", inputs("experienceVerb")));
    }

    @Test
    void fieldStatusIsAnsweredAsEclipseAnswers() {
        assertAsEclipse("fieldStatus", new MemoryScreenAnswers(canned("fieldStatus")).answer("fieldStatus", inputs("fieldStatus")));
    }

    @Test
    void fieldSetSilenceIsAnsweredAsEclipseAnswers() {
        assertAsEclipse("fieldSetSilence", new MemoryScreenAnswers(canned("fieldSetSilence")).answer("fieldSetSilence", inputs("fieldSetSilence")));
    }

    @Test
    void fieldSetSilenceCallsTheFieldToolWithTheSwitchAsGiven() {
        Canned tools = canned("fieldSetSilence");
        new MemoryScreenAnswers(tools).answer("fieldSetSilence", inputs("fieldSetSilence"));
        ObjectNode expected = JSON.createObjectNode().put("action", "silence").put("silenced", true);
        boolean made = false;
        for (ObjectNode call : tools.calls) {
            if (call.path("name").asText().equals("field") && call.get("arguments").equals(expected)) {
                made = true;
            }
        }
        assertTrue(made, "the field tool was not called with action silence and silenced true: " + tools.calls);
    }
}
