package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.SeatSettingsService;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * FX-E7 (2d fix round): every row of the brains tool's choices answer carries the seat's write warning and its refusal, read from the
 * engine's seats door, so a studio screen shows what a hire of the stored choice would do without asking the engine again.
 */
class BrainsChoicesRowTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, String> stored = new HashMap<>();
    private final EngineSettings settings = key -> Optional.ofNullable(stored.get(key));

    private SeatSettings door(Path folder) {
        return SeatSettingsService.overFolder(folder, settings, Set.of());
    }

    /** The rows of the choices answer, asked of the tool over the door. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> choices(BrainsTool tool) {
        ToolResponse answer = tool.execute(JSON.createObjectNode().put("action", "choices"));
        assertTrue(answer.isSuccess(), () -> String.valueOf(answer.getError()));
        return (List<Map<String, Object>>) ((Map<String, Object>) answer.getData()).get("seats");
    }

    /** The door, with its stored choices replaced by the rows given: the store the choices answer reads is the engine's own, not this test's. */
    private static SeatSettings holding(SeatSettings real, List<Map<String, String>> rows) {
        return (SeatSettings) java.lang.reflect.Proxy.newProxyInstance(SeatSettings.class.getClassLoader(), new Class<?>[] {SeatSettings.class},
            (proxy, method, args) -> method.getName().equals("storedSeatChoices") ? rows : method.invoke(real, args));
    }

    /**
     * The door, with its brain roster replaced by the given list: the roster is never looked up on this machine, so no agent program is
     * searched for or started. Every other method of the door is the real one.
     */
    private static SeatSettings withRoster(SeatSettings real, List<SeatSettings.Brain> brains) {
        return (SeatSettings) java.lang.reflect.Proxy.newProxyInstance(SeatSettings.class.getClassLoader(), new Class<?>[] {SeatSettings.class},
            (proxy, method, args) -> method.getName().equals("brains") ? brains : method.invoke(real, args));
    }

    /** One stored choice row, with the model left out so the brain's own default is named. */
    private static Map<String, String> choice(String seat, String brain) {
        return Map.of("seat", seat, "brain", brain, "model", "");
    }

    private static Map<String, Object> rowOf(List<Map<String, Object>> rows, String seat) {
        return rows.stream().filter(row -> seat.equals(row.get("seat"))).findFirst()
            .orElseThrow(() -> new AssertionError("no choices row for " + seat + ": " + rows));
    }

    /** (a) A Codex writer seat: the row's warning and refusal are the Seat's own, read from the same door. */
    @Test
    void aStoredCodexWriterChoiceCarriesTheSeatsWriteWarningAndRefusal(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("developer.md"), "---\nname: developer\ntools: [inspect, Edit]\n---\nbody\n");
        stored.put(SettingKeys.SEATS_BRAINS.name(), "developer=codex");
        SeatSettings door = door(folder);
        SeatSettings.Seat developer = door.seats().seats().stream().filter(row -> row.name().equals("developer")).findFirst().orElseThrow();
        assertTrue(developer.refusal().isPresent(), "the Seat has a refusal: " + developer);

        Map<String, Object> row = rowOf(choices(new BrainsTool(() -> holding(door, List.of(choice("developer", "codex"))))), "developer");

        assertEquals(Objects.toString(developer.writeWarning(), ""), row.get("writeWarning"), "the row: " + row);
        @SuppressWarnings("unchecked")
        Map<String, Object> refusal = (Map<String, Object>) row.get("refusal");
        assertEquals(developer.refusal().get().state(), refusal.get("state"), "the row: " + row);
        assertEquals(developer.refusal().get().sentence(), refusal.get("sentence"), "the row: " + row);
    }

    /** (b) A seat with nothing to say: both fields are present and empty, never absent or null. */
    @Test
    void aStoredChoiceWithNothingToSayCarriesEmptyFields(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("developer.md"), "---\nname: developer\ntools: [inspect]\n---\nbody\n");
        stored.put(SettingKeys.SEATS_BRAINS.name(), "developer=claude-code");

        Map<String, Object> row = rowOf(choices(new BrainsTool(() -> holding(door(folder), List.of(choice("developer", "claude-code"))))), "developer");

        assertEquals("", row.get("writeWarning"), "the row: " + row);
        assertTrue(row.containsKey("refusal"), "the refusal key is present: " + row);
        @SuppressWarnings("unchecked")
        Map<String, Object> refusal = (Map<String, Object>) row.get("refusal");
        assertEquals("", refusal.get("state"), "the row: " + row);
        assertEquals("", refusal.get("sentence"), "the row: " + row);
    }

    /** (c) A stored choice naming a seat the door has no row for: the same empty fields. */
    @Test
    void aStoredChoiceOfASeatTheDoorDoesNotListCarriesEmptyFields(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("developer.md"), "---\nname: developer\ntools: [inspect]\n---\nbody\n");
        stored.put(SettingKeys.SEATS_BRAINS.name(), "nobody=codex");

        Map<String, Object> row = rowOf(choices(new BrainsTool(() -> holding(door(folder), List.of(choice("nobody", "codex"))))), "nobody");

        assertEquals("", row.get("writeWarning"), "the row: " + row);
        @SuppressWarnings("unchecked")
        Map<String, Object> refusal = (Map<String, Object>) row.get("refusal");
        assertEquals("", refusal.get("state"), "the row: " + row);
        assertEquals("", refusal.get("sentence"), "the row: " + row);
    }

    /** (d) The status answer carries neither key: only the choices rows gain them. */
    @Test
    void theStatusRowsCarryNeitherKey(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("developer.md"), "---\nname: developer\ntools: [inspect, Edit]\n---\nbody\n");
        stored.put(SettingKeys.SEATS_BRAINS.name(), "developer=codex");
        SeatSettings.Brain codex = new SeatSettings.Brain("codex", "Codex", true, "loggedIn", Optional.empty(), "codex login", Optional.empty(),
            true, true, false);
        BrainsTool tool = new BrainsTool(() -> withRoster(door(folder), List.of(codex)));

        ToolResponse status = tool.execute(JSON.createObjectNode().put("action", "status"));
        assertTrue(status.isSuccess(), () -> String.valueOf(status.getError()));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> statusRows = (List<Map<String, Object>>) ((Map<String, Object>) status.getData()).get("brains");
        assertEquals(1, statusRows.size(), () -> "the status answer must hold one row so the loop below is not empty: " + statusRows);
        for (Map<String, Object> row : statusRows) {
            assertTrue(!row.containsKey("writeWarning") && !row.containsKey("refusal"), "a status row carries a seat key: " + row);
        }
    }
}
