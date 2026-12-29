package org.jawata.mcp.screens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.engine.SeatSettings;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Group 1 of the screen-calls step (28l S6): for each seat and brain call, the answer the engine's seat service gives on a
 * workspace is compared with the answer recorded from jawata-eclipse commit 0203021 (test-resources/screens/group1-seat-eclipse-0203021.json).
 * Eclipse is not run here; the recording is its source's shape and the values its inputs fix.
 */
class ScreenGroup1SeatComparisonTest {

    private static final Set<String> SIX = Set.of("seatsView", "seatChange", "brainsStatus", "brainProbe", "conversationBrains",
        "conversationModels");

    /** Keys Eclipse answers that the host adds beyond the engine's answer. None: the screen answers Eclipse's own shape. */
    private static final Set<String> HOST_ONLY_KEYS = Set.of();

    private static final String ARCHITECT = "---\nname: architect\ncommand: refactor\npurpose: Reviews the design.\nbrain: claude-code\n---\nYou are the architect.\n";
    private static final String DEVELOPER = "---\nname: developer\npurpose: Writes the code.\n---\nYou are the developer.\n";

    private static final JsonNode FIXTURE = load();

    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path folder;

    @TempDir
    Path agentDir;

    /** A folder that holds no program, the search path of the roster the screen's service asks. */
    @TempDir
    Path noPrograms;

    private final Map<String, String> stored = new HashMap<>();
    private final EngineSettings settings = key -> Optional.ofNullable(stored.get(key));

    @BeforeEach
    void seatFilesAndBrain() throws IOException {
        Files.writeString(folder.resolve("architect.md"), ARCHITECT);
        Files.writeString(folder.resolve("developer.md"), DEVELOPER);
        stored.put("jawata.agent.hireBrains", fakeAgent("default=Default,opus=Opus,sonnet=Sonnet"));
    }

    private static JsonNode load() {
        try (InputStream in = ScreenGroup1SeatComparisonTest.class.getResourceAsStream("/test-resources/screens/group1-seat-eclipse-0203021.json")) {
            return new ObjectMapper().readTree(in);
        } catch (IOException unreadable) {
            throw new IllegalStateException("The recorded Eclipse answers could not be read.", unreadable);
        }
    }

    private SeatScreenAnswers screen() {
        // a roster over a folder that holds no program: the machine's own PATH holds real agent programs, which the roster would start
        SeatSettings seats = org.jawata.mcp.execution.SeatSettingsService.overFolder(folder, settings, Set.of("rename_symbol"),
            () -> new org.jawata.mcp.execution.BrainRoster(noPrograms.toString()));
        return new SeatScreenAnswers(seats);
    }

    /** A registry naming one brain, "fake", started as the stand-in ACP agent that offers these models. */
    private String fakeAgent(String models) throws IOException {
        try (InputStream in = ScreenGroup1SeatComparisonTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            Files.write(agentDir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        ObjectNode registry = json.createObjectNode();
        ObjectNode fake = registry.putObject("fake");
        fake.putArray("command").add(Path.of(System.getProperty("java.home"), "bin", "java").toString()).add(agentDir.resolve("FakeAcpAgent.java").toString());
        fake.putObject("env").put("FAKE_ACP_STATE", agentDir.toString()).put("FAKE_ACP_MODELS", models);
        return registry.toString();
    }

    private JsonNode recorded(String call) {
        return FIXTURE.path("calls").path(call);
    }

    private ObjectNode args() {
        return json.createObjectNode();
    }

    private ObjectNode heldArgs() {
        ObjectNode args = args();
        args.putObject("held");
        return args;
    }

    private static Set<String> keysOf(JsonNode node) {
        Set<String> keys = new TreeSet<>();
        node.fieldNames().forEachRemaining(name -> {
            if (!HOST_ONLY_KEYS.contains(name)) {
                keys.add(name);
            }
        });
        return keys;
    }

    private static Set<String> strings(JsonNode array) {
        Set<String> names = new TreeSet<>();
        array.forEach(item -> names.add(item.asText()));
        return names;
    }

    /** The row of a list whose key field holds the given value. */
    private static JsonNode row(JsonNode rows, String keyField, String value) {
        for (JsonNode row : rows) {
            if (row.path(keyField).asText().equals(value)) {
                return row;
            }
        }
        throw new AssertionError("no row with " + keyField + "=" + value + " in " + rows);
    }

    /** Each row has the recorded keys, and the rows the recording fixes have the recorded values. */
    private void assertRowsLikeEclipse(JsonNode rows, JsonNode recorded, String keyField) {
        Set<String> expected = strings(recorded.get("rowKeys"));
        for (JsonNode actual : rows) {
            assertEquals(expected, keysOf(actual), "the keys of row " + actual);
        }
        recorded.path("fixedRows").fields().forEachRemaining(fixed -> {
            JsonNode actual = row(rows, keyField, fixed.getKey());
            fixed.getValue().fields().forEachRemaining(field ->
                assertEquals(field.getValue(), actual.get(field.getKey()), fixed.getKey() + "." + field.getKey()));
        });
    }

    private void assertTopLikeEclipse(JsonNode answer, JsonNode recorded) {
        assertEquals(strings(recorded.get("topKeys")), keysOf(answer), "the keys of the answer");
        recorded.path("fixed").fields().forEachRemaining(fixed ->
            assertEquals(fixed.getValue(), answer.get(fixed.getKey()), fixed.getKey()));
    }

    @Test
    void namesAreTheSixCalls() {
        assertEquals(SIX, screen().names());
    }

    @Test
    void anUnknownNameIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> screen().answer("nobody", args()));
        assertTrue(refused.getMessage().contains("nobody"), refused.getMessage());
    }

    @Test
    void conversationBrains() {
        JsonNode recorded = recorded("conversationBrains");
        JsonNode answer = screen().answer("conversationBrains", args());
        assertTrue(answer.isArray(), "a bare array of brains, as Eclipse answers: " + answer);
        assertRowsLikeEclipse(answer, recorded, "id");
    }

    @Test
    void conversationModels() {
        ObjectNode args = args();
        args.put("brain", "fake");
        JsonNode answer = screen().answer("conversationModels", args);
        assertTrue(answer.isArray(), "a bare array of names, as Eclipse answers: " + answer);
        assertEquals(strings(recorded("conversationModels").get("answer")), strings(answer),
            "the names the session offers, less the brain's own default");
    }

    @Test
    void seatsView() {
        JsonNode recorded = recorded("seatsView");
        JsonNode answer = screen().answer("seatsView", heldArgs());
        assertTopLikeEclipse(answer, recorded);
        assertRowsLikeEclipse(answer.get("seats"), recorded, "name");
    }

    @Test
    void seatChange() {
        JsonNode recorded = recorded("seatChange");
        ObjectNode args = heldArgs();
        args.put("seat", "architect");
        args.putObject("change").put("setting", "enabled").put("value", false);
        JsonNode answer = screen().answer("seatChange", args);
        assertTopLikeEclipse(answer, recorded);
        assertRowsLikeEclipse(answer.get("seats"), recorded, "name");
    }

    @Test
    void brainsStatus() {
        JsonNode recorded = recorded("brainsStatus");
        JsonNode answer = screen().answer("brainsStatus", args());
        assertTrue(answer.isArray(), "a bare array of brain rows, as Eclipse answers: " + answer);
        assertRowsLikeEclipse(answer, recorded, "id");
    }

    @Test
    void brainProbe() {
        JsonNode recorded = recorded("brainProbe");
        ObjectNode args = args();
        args.put("brain", "fake");
        args.put("model", "opus");
        JsonNode answer = screen().answer("brainProbe", args);
        assertTopLikeEclipse(answer, recorded);
    }
}
