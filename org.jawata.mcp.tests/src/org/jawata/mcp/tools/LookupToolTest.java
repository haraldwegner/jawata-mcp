package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h, D57 (j): the principal's brain has no shell, so what it still looks up (git status, history and the diff of the work, and the
 * running processes) comes from this tool, which changes nothing.
 */
class LookupToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final LookupTool lookup = new LookupTool();

    private static void git(Path dir, String... command) throws Exception {
        List<String> line = new java.util.ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), out);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> ask(String kind, Path folder) {
        ToolResponse answer = lookup.execute(JSON.createObjectNode().put("kind", kind).put("folder", folder == null ? "" : folder.toString()));
        assertTrue(answer.isSuccess(), () -> String.valueOf(answer.getError()));
        return (Map<String, Object>) answer.getData();
    }

    @Test
    @DisplayName("28h D57 (j): git status, history and diff of a repository are answered, and asking changes nothing")
    void gitIsLookedUp(@TempDir Path repo) throws Exception {
        git(repo, "init", "-q", "-b", "main");
        git(repo, "config", "user.name", "Person");
        git(repo, "config", "user.email", "person@example.invalid");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        git(repo, "add", "a.txt");
        git(repo, "commit", "-q", "-m", "the first commit");
        Files.writeString(repo.resolve("a.txt"), "two\n");

        assertTrue(String.valueOf(ask("git_status", repo).get("output")).contains("a.txt"));
        assertTrue(String.valueOf(ask("git_log", repo).get("output")).contains("the first commit"));
        assertTrue(String.valueOf(ask("git_diff", repo).get("output")).contains("+two"));
        assertEquals("two\n", Files.readString(repo.resolve("a.txt")), "a lookup changed the file");
    }

    @Test
    @DisplayName("28h D57 (j): the running processes are listed, this test's own among them")
    @SuppressWarnings("unchecked")
    void processesAreListed() {
        List<Map<String, Object>> processes = (List<Map<String, Object>>) ask("processes", null).get("processes");

        long self = ProcessHandle.current().pid();
        assertTrue(processes.stream().anyMatch(p -> Long.valueOf(self).equals(p.get("pid"))), "this JVM is not among " + processes.size());
    }

    @Test
    @DisplayName("28h D57 (j): the tool says it changes no code, and an unknown kind is refused")
    void itChangesNoCodeAndRefusesTheUnknown() {
        assertFalse(lookup.changesCode());
        assertFalse(lookup.execute(JSON.createObjectNode().put("kind", "git_push")).isSuccess(), "a write was taken for a lookup");
    }

    @Test
    @DisplayName("28h 2b_1 item 4 (a): lookup seat_tools answers one row per tool the seat holds, in the seat's order, each with the published shape")
    @SuppressWarnings("unchecked")
    void seatToolsAnswersTheSeatsToolsInItsOwnOrder(@TempDir Path seats) throws Exception {
        Files.writeString(seats.resolve("test-manager.md"), "---\nname: test-manager\ntools: [compile_workspace, get_diagnostics, search_symbols, find_references, find_duplicate_code, find_tests, lookup]\n---\nbody\n");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new LookupTool());
        LookupTool shaped = new LookupTool(org.jawata.mcp.execution.SeatToolShapes.forEngine(() -> registry, () -> key -> org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING.equals(key) ? java.util.Optional.of(seats.toString()) : java.util.Optional.empty()));

        ToolResponse answer = shaped.execute(JSON.createObjectNode().put("kind", "seat_tools").put("seat", "test-manager"));
        assertTrue(answer.isSuccess(), () -> String.valueOf(answer.getError()));
        List<Map<String, Object>> tools = (List<Map<String, Object>>) ((Map<String, Object>) answer.getData()).get("tools");
        assertEquals(List.of("compile_workspace", "get_diagnostics", "search_symbols", "find_references", "find_duplicate_code", "find_tests", "lookup"),
                tools.stream().map(row -> row.get("name")).toList());
        for (Map<String, Object> row : tools) {
            if (Boolean.FALSE.equals(row.get("published"))) {
                continue;
            }
            Map<String, Object> schema = (Map<String, Object>) row.get("inputSchema");
            assertFalse(((Map<String, Object>) schema.get("properties")).isEmpty(), "no properties for " + row.get("name"));
        }
        Map<String, Object> lookupSchema = (Map<String, Object>) tools.get(6).get("inputSchema");
        Map<String, Object> kind = (Map<String, Object>) ((Map<String, Object>) lookupSchema.get("properties")).get("kind");
        assertTrue(((List<?>) kind.get("enum")).contains("seat_tools"), "the lookup row does not list seat_tools");
    }

    @Test
    @DisplayName("28hb-202 P5 (E): a category in a seat's list answers its names as own rows marked with the category, beside a published tool and a plain own name")
    @SuppressWarnings("unchecked")
    void aCategoryInTheListAnswersItsNamesAsOwnRowsMarkedWithTheCategory(@TempDir Path seats) throws Exception {
        Files.writeString(seats.resolve("mixed.md"), "---\nname: mixed\ntools: [lookup, @readers, Edit]\n---\nbody\n");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new LookupTool());
        LookupTool shaped = new LookupTool(org.jawata.mcp.execution.SeatToolShapes.forEngine(() -> registry, () -> key -> org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING.equals(key) ? java.util.Optional.of(seats.toString()) : java.util.Optional.empty()));

        ToolResponse answer = shaped.execute(JSON.createObjectNode().put("kind", "seat_tools").put("seat", "mixed"));
        assertTrue(answer.isSuccess(), () -> String.valueOf(answer.getError()));
        Map<String, Object> data = (Map<String, Object>) answer.getData();
        List<Map<String, Object>> tools = (List<Map<String, Object>>) data.get("tools");
        assertEquals(List.of("lookup", "Read", "Glob", "Grep", "Edit"), tools.stream().map(row -> row.get("name")).toList());
        assertEquals(5, data.get("count"));
        assertTrue(tools.get(0).containsKey("inputSchema"), "a published tool keeps its published shape");
        assertFalse(tools.get(0).containsKey("fromCategory"));
        for (int i = 1; i <= 3; i++) {
            assertEquals("own", tools.get(i).get("kind"), String.valueOf(tools.get(i)));
            assertEquals("@readers", tools.get(i).get("fromCategory"), String.valueOf(tools.get(i)));
        }
        assertEquals("own", tools.get(4).get("kind"));
        assertFalse(tools.get(4).containsKey("fromCategory"), "Edit was written by name");
    }

    @Test
    @DisplayName("28hb-202 P5 (F): a name nobody publishes and the program does not own is still answered as not published")
    @SuppressWarnings("unchecked")
    void aNameNobodyPublishesIsStillAnsweredAsNotPublished(@TempDir Path seats) throws Exception {
        Files.writeString(seats.resolve("odd.md"), "---\nname: odd\ntools: [zzz_unknown]\n---\nbody\n");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new LookupTool());
        LookupTool shaped = new LookupTool(org.jawata.mcp.execution.SeatToolShapes.forEngine(() -> registry, () -> key -> org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING.equals(key) ? java.util.Optional.of(seats.toString()) : java.util.Optional.empty()));

        ToolResponse answer = shaped.execute(JSON.createObjectNode().put("kind", "seat_tools").put("seat", "odd"));
        assertTrue(answer.isSuccess(), () -> String.valueOf(answer.getError()));
        assertEquals(List.of(Map.of("name", "zzz_unknown", "published", false)), ((Map<String, Object>) answer.getData()).get("tools"));
    }

    @Test
    @DisplayName("28hb-202 P5 (G): a category the table does not know is answered as an unknown category row and does not throw")
    @SuppressWarnings("unchecked")
    void anUnknownCategoryIsAnsweredAsARowAndDoesNotThrow(@TempDir Path seats) throws Exception {
        Files.writeString(seats.resolve("odd.md"), "---\nname: odd\ntools: [@nope]\n---\nbody\n");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new LookupTool());
        LookupTool shaped = new LookupTool(org.jawata.mcp.execution.SeatToolShapes.forEngine(() -> registry, () -> key -> org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING.equals(key) ? java.util.Optional.of(seats.toString()) : java.util.Optional.empty()));

        ToolResponse answer = shaped.execute(JSON.createObjectNode().put("kind", "seat_tools").put("seat", "odd"));
        assertTrue(answer.isSuccess(), () -> String.valueOf(answer.getError()));
        assertEquals(List.of(Map.of("name", "@nope", "kind", "category", "known", false)), ((Map<String, Object>) answer.getData()).get("tools"));
    }

    @Test
    @DisplayName("28h 2b_1 item 4 (b): an unknown seat is refused, and the refusal names the known seat")
    void anUnknownSeatIsRefusedAndNamesTheKnownSeat(@TempDir Path seats) throws Exception {
        Files.writeString(seats.resolve("test-manager.md"), "---\nname: test-manager\ntools: [lookup]\n---\nbody\n");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new LookupTool());
        LookupTool shaped = new LookupTool(org.jawata.mcp.execution.SeatToolShapes.forEngine(() -> registry, () -> key -> org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING.equals(key) ? java.util.Optional.of(seats.toString()) : java.util.Optional.empty()));

        ToolResponse answer = shaped.execute(JSON.createObjectNode().put("kind", "seat_tools").put("seat", "no-such-seat"));
        assertFalse(answer.isSuccess(), "an unknown seat was answered");
        assertTrue(String.valueOf(answer.getError()).contains("test-manager"), () -> "the refusal does not name the known seat: " + answer.getError());
    }

    @Test
    @DisplayName("28h 2b_1 item 4 (b2): a seat that lists no tools answers an empty list and the note that says so")
    @SuppressWarnings("unchecked")
    void aSeatWithNoToolsAnswersAnEmptyListAndSaysSo(@TempDir Path seats) throws Exception {
        Files.writeString(seats.resolve("quiet.md"), "---\nname: quiet\ntools: []\n---\nbody\n");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new LookupTool());
        LookupTool shaped = new LookupTool(org.jawata.mcp.execution.SeatToolShapes.forEngine(() -> registry, () -> key -> org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING.equals(key) ? java.util.Optional.of(seats.toString()) : java.util.Optional.empty()));

        ToolResponse answer = shaped.execute(JSON.createObjectNode().put("kind", "seat_tools").put("seat", "quiet"));
        assertTrue(answer.isSuccess(), () -> String.valueOf(answer.getError()));
        Map<String, Object> data = (Map<String, Object>) answer.getData();
        assertEquals(List.of(), data.get("tools"));
        assertEquals("the seat lists no tools", data.get("note"));
    }

    @Test
    @DisplayName("28h 2b_1 item 4 (b3): asking seat_tools changes neither the registry nor the seat's text")
    void seatToolsChangesNothing(@TempDir Path seats) throws Exception {
        String seatText = "---\nname: test-manager\ntools: [lookup]\n---\nbody\n";
        Files.writeString(seats.resolve("test-manager.md"), seatText);
        ToolRegistry registry = new ToolRegistry();
        registry.register(new LookupTool());
        int before = registry.getToolCount();
        LookupTool shaped = new LookupTool(org.jawata.mcp.execution.SeatToolShapes.forEngine(() -> registry, () -> key -> org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING.equals(key) ? java.util.Optional.of(seats.toString()) : java.util.Optional.empty()));

        shaped.execute(JSON.createObjectNode().put("kind", "seat_tools").put("seat", "test-manager"));
        assertEquals(before, registry.getToolCount(), "the kind changed the registry");
        assertEquals(seatText, Files.readString(seats.resolve("test-manager.md")), "the kind changed the seat's text");
    }
}
