package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, Stage 25, step A5 (ARCHITECTURE-28i-s25.md): the refactorings the editor is offered at the cursor and the staging of one that needed the
 * person's answers, over the engine's tools as a script of canned answers stands in for them.
 */
class LspRefactoringsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    /** The file and its URI as the running system writes them: `/work/src/Foo.java` has no drive on Windows and is not absolute there. */
    private static final String FILE = java.nio.file.Path.of("/work/src/Foo.java").toAbsolutePath().toString();
    private static final String URI = java.nio.file.Path.of(FILE).toUri().toString();

    /** Answers get_at_position with the element kind it was given and each refactoring tool from a table, recording every call. */
    private static final class Fake implements ToolCalls {
        String element = "Method";
        final Map<String, ToolResponse> staged = new HashMap<>();
        final List<String> tools = new CopyOnWriteArrayList<>();
        final List<ObjectNode> calls = new CopyOnWriteArrayList<>();
        final java.util.Set<String> unpublished = new java.util.HashSet<>();

        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            tools.add(name);
            if (unpublished.contains(name)) {
                throw new ToolNotFoundException("Tool not found: " + name);
            }
            calls.add(arguments.deepCopy());
            if ("get_at_position".equals(name)) {
                return element == null ? ToolResponse.error("NOT_FOUND", "nothing here", "") : ToolResponse.success(Map.of("kind", element), ResponseMeta.builder().build());
            }
            return staged.getOrDefault(name, ToolResponse.error("REFUSED", "not here", ""));
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    private static ToolResponse editing(String newText) {
        return ToolResponse.success(Map.of("applied", false, "edits", List.of(Map.of("filePath", FILE,
            "edits", List.of(Map.of("line", 3, "column", 4, "endLine", 3, "endColumn", 9, "newText", newText))))), ResponseMeta.builder().build());
    }

    private static LspRefactorings over(Fake fake, Predicate<String> unsaved) {
        return new LspRefactorings(fake, CallerIdentity.editor("lsp-test"), new LspEdits(uri -> null, unsaved));
    }

    private static JsonNode cursor() {
        return JSON.createObjectNode().put("line", 3).put("character", 4);
    }

    private static List<JsonNode> offeredAt(Fake fake, Predicate<String> asked) throws Exception {
        List<Object> actions = new ArrayList<>();
        over(fake, uri -> false).offered(URI, FILE, cursor(), cursor(), asked, actions);
        return actions.stream().map(a -> (JsonNode) JSON.valueToTree(a)).toList();
    }

    @Test
    @DisplayName("a request at a method names every refactoring that applies to methods as a command with its arguments and stages none: the element kind is one call, no staging call is made")
    void theRefactoringsThatApplyAtAMethodAreOfferedWithoutStagingAny() throws Exception {
        Fake fake = new Fake();
        fake.staged.put("inline", editing("inlined"));
        fake.staged.put("hierarchy", editing("pulled up"));

        List<JsonNode> actions = offeredAt(fake, kind -> true);

        assertEquals(List.of("get_at_position"), fake.tools, "the element kind is asked once and nothing is staged by a request");
        List<String> titles = actions.stream().map(a -> a.path("title").asText()).toList();
        assertTrue(titles.contains("Inline method"), titles.toString());
        assertTrue(titles.contains("Pull member up"), titles.toString());
        assertFalse(titles.contains("Inline variable"), "a variable's refactoring is not offered on a method: " + titles);
        JsonNode inline = actions.stream().filter(a -> "Inline method".equals(a.path("title").asText())).findFirst().orElseThrow();
        assertEquals("refactor.inline", inline.path("kind").asText());
        assertFalse(inline.has("edit"), "nothing is staged until the person picks the entry");
        assertEquals(LspRefactorings.COMMAND, inline.path("command").path("command").asText());
        JsonNode pick = inline.path("command").path("arguments").path(0);
        assertEquals("inline.method", pick.path("id").asText());
        assertEquals(URI, pick.path("uri").asText());
        assertEquals(3, pick.path("line").asInt());
        assertEquals(4, pick.path("column").asInt());
        assertEquals(3, pick.path("endLine").asInt());
        assertEquals(4, pick.path("endColumn").asInt());
        assertEquals(0, pick.path("inputs").size(), "an entry that asks nothing carries no question");
        JsonNode visibility = actions.stream().filter(a -> "Change method visibility".equals(a.path("title").asText())).findFirst().orElseThrow();
        JsonNode ask = visibility.path("command").path("arguments").path(0);
        assertEquals(LspRefactorings.COMMAND, visibility.path("command").path("command").asText());
        assertEquals("signature.visibility", ask.path("id").asText());
        assertEquals("visibility", ask.path("inputs").path(0).path("name").asText());
        assertEquals(4, ask.path("inputs").path(0).path("choices").size(), "the four visibilities are the answers to choose from");
        assertFalse(visibility.has("edit"), "nothing is staged until the person has answered");
    }

    @Test
    @DisplayName("only the kinds the editor asked for are offered, and the request still stages nothing")
    void onlyTheAskedKindsAreOffered() throws Exception {
        Fake fake = new Fake();

        List<JsonNode> actions = offeredAt(fake, kind -> kind.equals("refactor.inline"));

        assertEquals(List.of("Inline method"), actions.stream().map(a -> a.path("title").asText()).toList());
        assertEquals(List.of("get_at_position"), fake.tools, "a kind the editor did not ask for costs no call, and an offered one none either");
    }

    @Test
    @DisplayName("a selection is offered the extractions with its range in the arguments, and the request stages none of them")
    void aSelectionIsOfferedTheExtractionsWithItsRange() throws Exception {
        Fake fake = new Fake();
        fake.element = null;
        List<Object> actions = new ArrayList<>();
        JsonNode end = JSON.createObjectNode().put("line", 5).put("character", 9);

        over(fake, uri -> false).offered(URI, FILE, cursor(), end, kind -> true, actions);

        List<JsonNode> offered = actions.stream().map(a -> (JsonNode) JSON.valueToTree(a)).toList();
        assertEquals(List.of("Extract to local variable", "Extract to method"), offered.stream().map(a -> a.path("title").asText()).toList());
        JsonNode pick = offered.get(0).path("command").path("arguments").path(0);
        assertEquals("extract.variable", pick.path("id").asText());
        assertEquals(5, pick.path("endLine").asInt());
        assertEquals(9, pick.path("endColumn").asInt());
        assertEquals(List.of("get_at_position"), fake.tools, "no extraction is staged by the request");
    }

    @Test
    @DisplayName("when the engine cannot say what is at the cursor nothing is offered and no refactoring is staged")
    void nothingIsOfferedWhereTheEngineSaysNothing() throws Exception {
        Fake fake = new Fake();
        fake.element = null;

        assertTrue(offeredAt(fake, kind -> true).isEmpty());
        assertEquals(List.of("get_at_position"), fake.tools);
    }

    @Test
    @DisplayName("a refactoring that needed answers is staged with them and comes back as the workspace edit")
    void aPromptedRefactoringIsStagedWithTheAnswersGiven() throws Exception {
        Fake fake = new Fake();
        fake.staged.put("change_method_signature", editing("private"));
        ObjectNode params = JSON.createObjectNode().put("id", "signature.visibility").put("uri", URI).put("line", 3).put("column", 4);
        params.putObject("inputs").put("visibility", "private");

        JsonNode edit = JSON.valueToTree(over(fake, uri -> false).stage(params));

        assertEquals("private", edit.path("changes").path(URI).path(0).path("newText").asText());
        assertEquals(List.of("get_at_position", "change_method_signature"), fake.tools, "one look at the place, then the staging, once");
        ObjectNode sent = fake.calls.get(fake.tools.indexOf("change_method_signature"));
        assertEquals("private", sent.path("visibility").asText(), "the person's answer reaches the tool under the asked name");
        assertEquals("change_signature", sent.path("kind").asText());
        assertFalse(sent.path("auto_apply").asBoolean(true));
    }

    @Test
    @DisplayName("an entry that asks nothing is staged once when it is picked, and the answer is its workspace edit")
    void anEntryThatAsksNothingIsStagedOnceWhenPicked() throws Exception {
        Fake fake = new Fake();
        fake.staged.put("inline", editing("inlined"));
        ObjectNode picked = JSON.createObjectNode().put("id", "inline.method").put("uri", URI).put("line", 3).put("column", 4);
        picked.putArray("inputs");

        JsonNode edit = JSON.valueToTree(over(fake, uri -> false).stage(picked));

        assertEquals("inlined", edit.path("changes").path(URI).path(0).path("newText").asText());
        assertEquals(1, fake.tools.stream().filter("inline"::equals).count(), "staged once: " + fake.tools);
        ObjectNode sent = fake.calls.get(fake.tools.indexOf("inline"));
        assertFalse(sent.path("auto_apply").asBoolean(true), "it is staged, never applied");
        assertTrue(sent.path("edits").asBoolean(), "as edits the editor applies itself");
        assertEquals("method", sent.path("kind").asText());
        assertEquals(FILE, sent.path("filePath").asText());
    }

    @Test
    @DisplayName("a selection's extraction is staged with the range it was picked for, and needs no element at the cursor")
    void aPickedExtractionCarriesItsRange() throws Exception {
        Fake fake = new Fake();
        fake.element = null;
        fake.staged.put("extract", editing("extracted"));
        ObjectNode picked = JSON.createObjectNode().put("id", "extract.variable").put("uri", URI).put("line", 3).put("column", 4)
            .put("endLine", 5).put("endColumn", 9);
        picked.putArray("inputs");

        JsonNode edit = JSON.valueToTree(over(fake, uri -> false).stage(picked));

        assertEquals("extracted", edit.path("changes").path(URI).path(0).path("newText").asText());
        ObjectNode sent = fake.calls.get(fake.tools.indexOf("extract"));
        assertEquals(3, sent.path("startLine").asInt());
        assertEquals(4, sent.path("startColumn").asInt());
        assertEquals(5, sent.path("endLine").asInt());
        assertEquals(9, sent.path("endColumn").asInt());
        assertFalse(sent.path("auto_apply").asBoolean(true));
    }

    @Test
    @DisplayName("picking an entry that is not offered at that place is refused with a sentence that names it, and nothing is staged")
    void pickingAnEntryThatIsNotOfferedThereIsRefused() {
        Fake fake = new Fake();
        fake.element = "Type";
        fake.staged.put("inline", editing("inlined"));
        ObjectNode picked = JSON.createObjectNode().put("id", "inline.method").put("uri", URI).put("line", 3).put("column", 4);
        picked.putArray("inputs");

        String reason = assertThrows(IllegalArgumentException.class, () -> over(fake, u -> false).stage(picked)).getMessage();

        assertTrue(reason.contains("Inline method") && reason.contains("not offered"), reason);
        assertEquals(List.of("get_at_position"), fake.tools, "a refused pick stages nothing");
    }

    @Test
    @DisplayName("staging is refused, with the reason, when an answer is missing, the id is unknown, the engine refuses, or the file has unsaved text")
    void stagingIsRefusedWithAReason() {
        Fake fake = new Fake();
        ObjectNode missing = JSON.createObjectNode().put("id", "signature.visibility").put("uri", URI);
        missing.putObject("inputs");
        ObjectNode unknown = JSON.createObjectNode().put("id", "no.such").put("uri", URI);
        ObjectNode answered = JSON.createObjectNode().put("id", "signature.visibility").put("uri", URI);
        answered.putObject("inputs").put("visibility", "public");

        assertTrue(assertThrows(IllegalArgumentException.class, () -> over(fake, u -> false).stage(missing)).getMessage().contains("Make the method which visibility?"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> over(fake, u -> false).stage(unknown)).getMessage().contains("no.such"));
        assertTrue(assertThrows(IllegalStateException.class, () -> over(fake, u -> false).stage(answered)).getMessage().contains("not here"),
            "the engine's own reason is carried");
        assertTrue(assertThrows(IllegalStateException.class, () -> over(fake, u -> true).stage(answered)).getMessage().contains("unsaved"));
        assertEquals(List.of("get_at_position", "change_method_signature"), fake.tools,
            "an answer-less, unknown or unsaved request never reaches a tool; the one answered pick looks at the place once and stages once");
    }
}
