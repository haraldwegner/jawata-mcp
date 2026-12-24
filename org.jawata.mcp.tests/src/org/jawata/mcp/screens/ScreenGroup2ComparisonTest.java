package org.jawata.mcp.screens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Group 2 of the screen-calls step (28l S6): for each of the five calls the Eclipse screens do not answer, the engine's answer over
 * canned published answers is compared with the answer recorded from jawata-studio commit 13a2483
 * (test-resources/screens/group2-studio-13a2483.json). The studio is not run here.
 */
class ScreenGroup2ComparisonTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Keys the studio answers that only the studio knows, as call:path: the workspace's name and URL, which the studio reads from its own
     * server configuration, and the workspace name on an engine's version row.
     */
    private static final Set<String> HOST_ONLY = Set.of("resolutionStatus:workspace", "resolutionStatus:url", "engineVersions:workspace");

    private static final JsonNode FIXTURE = loadRecording();

    private static JsonNode loadRecording() {
        try (InputStream in = ScreenGroup2ComparisonTest.class.getResourceAsStream("/test-resources/screens/group2-studio-13a2483.json")) {
            return JSON.readTree(in);
        } catch (IOException unreadable) {
            throw new IllegalStateException("The recorded studio answers could not be read.", unreadable);
        }
    }

    /** A stand-in engine: answers health_check from the recording and keeps every call it was given. */
    private static final class Canned implements ToolCalls {
        final List<ObjectNode> calls = new ArrayList<>();

        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            ObjectNode seen = JSON.createObjectNode().put("name", name);
            seen.set("arguments", arguments);
            calls.add(seen);
            if (!name.equals("health_check")) {
                return ToolResponse.error("TEST", "no canned answer for " + name, "canned");
            }
            return ToolResponse.success(FIXTURE.get("healthCheck"));
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    /** A stand-in for the engine's seat settings: brains, stored choices and the replace call come from the recording; no store opens. */
    private static final class Stand implements InvocationHandler {
        final List<Map<String, String>> replaced = new ArrayList<>();

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "brains" -> brains();
                case "storedSeatChoices" -> maps(FIXTURE.get("storedSeatChoices"));
                case "replaceStoredSeatChoices" -> {
                    replaced.addAll(castMaps(args[0]));
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("refused", maps(FIXTURE.get("applyRefused")));
                    yield result;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            };
        }

        private static List<Map<String, String>> castMaps(Object list) {
            List<Map<String, String>> maps = new ArrayList<>();
            for (Object item : (List<?>) list) {
                maps.add((Map<String, String>) item);
            }
            return maps;
        }

        private static List<SeatSettings.Brain> brains() {
            List<SeatSettings.Brain> brains = new ArrayList<>();
            for (JsonNode row : FIXTURE.path("brains").path("brains")) {
                List<String> models = new ArrayList<>();
                row.path("models").forEach(model -> models.add(model.asText()));
                Optional<String> reason = row.path("reason").isTextual() ? Optional.of(row.path("reason").asText()) : Optional.empty();
                Optional<List<String>> named = row.path("models").isArray() ? Optional.of(models) : Optional.empty();
                brains.add(new SeatSettings.Brain(row.path("id").asText(), row.path("label").asText(), row.path("installed").asBoolean(),
                    row.path("login").asText(), reason, row.path("loginCommand").asText(), named,
                    row.path("hirable").asBoolean(), row.path("takesModel").asBoolean(), row.path("writesHeldByInstruction").asBoolean()));
            }
            return brains;
        }

        private static List<Map<String, String>> maps(JsonNode rows) {
            List<Map<String, String>> maps = new ArrayList<>();
            for (JsonNode row : rows) {
                Map<String, String> map = new LinkedHashMap<>();
                row.fields().forEachRemaining(field -> map.put(field.getKey(), field.getValue().asText()));
                maps.add(map);
            }
            return maps;
        }
    }

    private static SeatSettings seatsStand(Stand stand) {
        return (SeatSettings) Proxy.newProxyInstance(SeatSettings.class.getClassLoader(), new Class<?>[] {SeatSettings.class}, stand);
    }

    private static JsonNode recorded(String call) {
        return FIXTURE.path("calls").path(call).path("answer");
    }

    private static JsonNode inputs(String call) {
        return FIXTURE.path("calls").path(call).path("inputs");
    }

    private static JsonNode withoutHostOnly(String call, JsonNode node) {
        JsonNode copy = node.deepCopy();
        if (copy instanceof ObjectNode object) {
            for (String path : HOST_ONLY) {
                if (path.startsWith(call + ":")) {
                    object.remove(path.substring(call.length() + 1));
                }
            }
        }
        return copy;
    }

    /** The answer the screen gives: the two health calls from the engine's health answer, the three config calls from the seat settings. */
    private static JsonNode answerOf(String call, Canned tools, Stand stand) {
        return switch (call) {
            case "resolutionStatus", "engineVersions" -> new HealthScreenAnswers(tools).answer(call, inputs(call));
            default -> new ConfigScreenAnswers(seatsStand(stand)).answer(call, inputs(call));
        };
    }

    private static void assertAsStudio(String call, JsonNode answer) {
        assertEquals(withoutHostOnly(call, recorded(call)), withoutHostOnly(call, answer), call + " is answered as the studio answers it");
    }

    @Test
    void resolutionStatusIsAnsweredAsTheStudioAnswers() {
        assertAsStudio("resolutionStatus", answerOf("resolutionStatus", new Canned(), new Stand()));
    }

    @Test
    void engineVersionsIsAnsweredAsTheStudioAnswers() {
        assertAsStudio("engineVersions", answerOf("engineVersions", new Canned(), new Stand()));
    }

    @Test
    void brainConnectIsAnsweredAsTheStudioAnswers() {
        assertAsStudio("brainConnect", answerOf("brainConnect", new Canned(), new Stand()));
    }

    @Test
    void seatConfigSaveIsAnsweredAsTheStudioAnswers() {
        assertAsStudio("seatConfigSave", answerOf("seatConfigSave", new Canned(), new Stand()));
    }

    @Test
    void seatConfigApplyIsAnsweredAsTheStudioAnswers() {
        assertAsStudio("seatConfigApply", answerOf("seatConfigApply", new Canned(), new Stand()));
    }

    @Test
    void brainConnectOfAnUnknownBrainIsRefusedInTheStudiosWords() {
        ObjectNode args = JSON.createObjectNode().put("brain", "nobody");
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
            () -> new ConfigScreenAnswers(seatsStand(new Stand())).answer("brainConnect", args));
        assertEquals("the engine does not know a brain called nobody", refused.getMessage());
    }

    @Test
    void seatConfigApplyPassesTheChoicesOnAndReturnsTheRefusedPairs() {
        Stand stand = new Stand();
        JsonNode answer = new ConfigScreenAnswers(seatsStand(stand)).answer("seatConfigApply", inputs("seatConfigApply"));
        List<Map<String, String>> expected = new ArrayList<>();
        expected.add(Map.of("seat", "architect", "brain", "claude-code", "model", "opus"));
        expected.add(Map.of("seat", "tester", "brain", "codex", "model", ""));
        assertEquals(expected, stand.replaced, "the choices passed on, a missing model sent as an empty string");
        assertEquals(recorded("seatConfigApply").path("refused"), answer.path("refused"), "the refused pairs the engine gave");
    }
}
