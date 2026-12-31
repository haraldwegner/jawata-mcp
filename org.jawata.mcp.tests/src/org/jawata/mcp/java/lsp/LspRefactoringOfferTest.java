package org.jawata.mcp.java.lsp;

import static org.jawata.mcp.java.lsp.LspSession.columnOf;
import static org.jawata.mcp.java.lsp.LspSession.lineOf;
import static org.jawata.mcp.java.lsp.LspSession.onName;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2d, decision 18 (Sprint 28i Stage 25): the element kind the offer rests on is read only from the field {@code kind} of the engine's
 * own answer, and the extract refactorings are entries of the {@link RefactoringCatalogue}, offered through the same path as the others, not a
 * second staging path of {@code LspCodeActions}.
 */
class LspRefactoringOfferTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @Test
    @DisplayName("extract variable and extract method are entries of the catalogue, and over the real tools a selection is offered both and applying their edits extracts")
    void anExtractIsOfferedAndAppliedThroughTheCatalogue() throws Exception {
        assertTrue(RefactoringCatalogue.byId("extract.variable").map(entry -> entry.tool().equals("extract")).orElse(false), "extract.variable is not in the catalogue");
        assertTrue(RefactoringCatalogue.byId("extract.method").map(entry -> entry.tool().equals("extract")).orElse(false), "extract.method is not in the catalogue");
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "refactor-offer-test");
        Path file = helper.getFixturePath("simple-maven").resolve("src/main/java/com/example/Calculator.java");
        String text = Files.readString(file);
        int line = lineOf(text, "lastResult = a + b;");
        int expression = columnOf(text, "lastResult = a + b;", "a + b", 0);
        int statement = columnOf(text, "lastResult = a + b;", "lastResult", 0);

        Map<String, Object> variableAsk = new HashMap<>(LspSession.at(file, line, expression));
        variableAsk.put("range", Map.of("start", Map.of("line", line, "character", expression), "end", Map.of("line", line, "character", expression + "a + b".length())));
        variableAsk.put("context", Map.of("diagnostics", List.of()));
        Map<String, Object> methodAsk = new HashMap<>(LspSession.at(file, line, statement));
        methodAsk.put("range", Map.of("start", Map.of("line", line, "character", statement), "end", Map.of("line", line, "character", statement + "lastResult = a + b;".length())));
        methodAsk.put("context", Map.of("diagnostics", List.of()));

        JsonNode forExpression = session.ask("textDocument/codeAction", variableAsk);
        JsonNode forStatement = session.ask("textDocument/codeAction", methodAsk);

        JsonNode variable = null;
        for (JsonNode action : forExpression) {
            if ("Extract to local variable".equals(action.path("title").asText())) {
                variable = action;
            }
        }
        JsonNode method = null;
        for (JsonNode action : forStatement) {
            if ("Extract to method".equals(action.path("title").asText())) {
                method = action;
            }
        }
        assertTrue(variable != null, "no 'Extract to local variable' in " + forExpression);
        assertTrue(method != null, "no 'Extract to method' in " + forStatement);
        assertEquals("refactor.extract", variable.path("kind").asText());
        assertFalse(variable.has("edit") || method.has("edit"), "a request stages nothing: the edit comes when the entry is picked");
        @SuppressWarnings("unchecked")
        Map<String, Object> pickVariable = JSON.convertValue(variable.path("command").path("arguments").path(0), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> pickMethod = JSON.convertValue(method.path("command").path("arguments").path(0), Map.class);
        String afterVariable = JavaLanguageServerRenameTest.applied(text, session.ask("jawata/refactor/stage", pickVariable).path("changes").path(file.toUri().toString()));
        assertFalse(afterVariable.contains("lastResult = a + b;"), afterVariable);
        assertTrue(afterVariable.contains(" = a + b;"), "the expression was not put into a local variable:\n" + afterVariable);
        String afterMethod = JavaLanguageServerRenameTest.applied(text, session.ask("jawata/refactor/stage", pickMethod).path("changes").path(file.toUri().toString()));
        assertTrue(afterMethod.contains("extracted("), "the statement was not put into a method:\n" + afterMethod);
    }

    @Test
    @DisplayName("LspCodeActions holds no call of the extract tool of its own: the extractions are staged through the catalogue entries only")
    void theCodeActionsClassHoldsNoExtractCallOfItsOwn() throws Exception {
        Path root = null;
        for (Path candidate = Path.of("").toAbsolutePath(); candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve("org.jawata.mcp/src"))) {
                root = candidate;
                break;
            }
        }
        assertTrue(root != null, "the production sources are missing: looked for org.jawata.mcp/src under " + Path.of("").toAbsolutePath() + " and each folder above it");
        String source = Files.readString(root.resolve("org.jawata.mcp/src/org/jawata/mcp/java/lsp/LspCodeActions.java"));
        String code = source.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " ");
        java.util.regex.Pattern call = java.util.regex.Pattern.compile("callTool\\(\\s*\"extract\"");

        assertTrue(call.matcher("tools.callTool(\"extract\", arguments, caller);").find(), "CONTROL: the scan does not see a call that is there");
        assertFalse(call.matcher("// tools.callTool(\"extract\", a, c)\n/* callTool(\"extract\") */".replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " ")).find(),
            "CONTROL: the scan takes a comment for a call");
        assertFalse(call.matcher(code).find(), "LspCodeActions still calls the extract tool itself");
    }

    @Test
    @DisplayName("over the real tools a cursor on a method name is offered the method refactorings, on a local variable the variable ones, on the package line none")
    void theElementUnderTheCursorDecidesWhatIsOffered() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "refactor-offer-test");
        Path helperFile = helper.getFixturePath("simple-maven").resolve("src/main/java/com/example/SharedHelper.java");
        Path holder = helper.getFixturePath("simple-maven").resolve("src/main/java/com/example/TempHolder.java");
        String helperText = Files.readString(helperFile);
        String holderText = Files.readString(holder);
        List<Map<String, Object>> asks = new ArrayList<>();
        for (Map<String, Object> position : List.of(onName(helperFile, helperText, "public int value()", "value"),
            onName(holder, holderText, "int basePrice", "basePrice"),
            LspSession.at(holder, 0, 0))) {
            Map<String, Object> ask = new HashMap<>(position);
            ask.put("range", Map.of("start", position.get("position"), "end", position.get("position")));
            ask.put("context", Map.of("diagnostics", List.of()));
            asks.add(ask);
        }
        List<List<String>> titles = new ArrayList<>();
        for (Map<String, Object> ask : asks) {
            List<String> offered = new ArrayList<>();
            session.ask("textDocument/codeAction", ask).forEach(action -> offered.add(action.path("title").asText()));
            titles.add(offered);
        }

        assertTrue(titles.get(0).contains("Inline method") && !titles.get(0).contains("Inline variable"), "on a method name: " + titles.get(0));
        assertTrue(titles.get(1).contains("Inline variable") && !titles.get(1).contains("Inline method"), "on a local variable: " + titles.get(1));
        assertTrue(titles.get(2).isEmpty(), "where the engine names no element (the package line) nothing is offered: " + titles.get(2));
    }

    @Test
    @DisplayName("moving a class is offered at the name of the top-level type only: inside its body, where the engine also answers the type, it is not")
    void theMoveOfAClassIsOfferedAtItsNameOnly() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "refactor-offer-test");
        Path holder = helper.getFixturePath("simple-maven").resolve("src/main/java/com/example/TempHolder.java");
        String holderText = Files.readString(holder);
        Map<String, Object> inBody = new HashMap<>(LspSession.at(holder, lineOf(holderText, "private final int quantity") + 1, 0));
        inBody.put("range", Map.of("start", inBody.get("position"), "end", inBody.get("position")));
        inBody.put("context", Map.of("diagnostics", List.of()));
        Map<String, Object> onName = new HashMap<>(onName(holder, holderText, "class TempHolder", "TempHolder"));
        onName.put("range", Map.of("start", onName.get("position"), "end", onName.get("position")));
        onName.put("context", Map.of("diagnostics", List.of()));
        List<String> insideTitles = new ArrayList<>();
        session.ask("textDocument/codeAction", inBody).forEach(action -> insideTitles.add(action.path("title").asText()));
        List<String> nameTitles = new ArrayList<>();
        session.ask("textDocument/codeAction", onName).forEach(action -> nameTitles.add(action.path("title").asText()));

        assertTrue(nameTitles.contains("Move class to another package"), "at the type's name: " + nameTitles);
        assertFalse(insideTitles.contains("Move class to another package"), "inside the body: " + insideTitles);
    }

    @Test
    @DisplayName("the element kind is read only from the field kind of the answer: Method, Type, Field and LocalVariable map to their refactorings, the other kinds and any other field offer none")
    void theElementKindIsReadOnlyFromTheKindField() throws Exception {
        String[] answer = {null};
        List<String> tools = new ArrayList<>();
        ToolCalls fake = new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                tools.add(name);
                if ("get_at_position".equals(name)) {
                    String[] said = answer[0].split("=");
                    return ToolResponse.success(Map.of(said[0], said[1]), ResponseMeta.builder().build());
                }
                return ToolResponse.success(Map.of("applied", false, "edits", List.of(Map.of("filePath", Path.of("/work/src/Foo.java").toAbsolutePath().toString(),
                    "edits", List.of(Map.of("line", 3, "column", 4, "endLine", 3, "endColumn", 9, "newText", "x"))))), ResponseMeta.builder().build());
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
        LspRefactorings refactorings = new LspRefactorings(fake, CallerIdentity.editor("refactor-offer-test"), new LspEdits(uri -> null, uri -> false));
        String file = Path.of("/work/src/Foo.java").toAbsolutePath().toString();
        String uri = Path.of(file).toUri().toString();
        JsonNode cursor = JSON.createObjectNode().put("line", 3).put("character", 4);
        String[][] table = {
            {"kind=Method", "Inline method"}, {"kind=Type", "Replace singleton with an ordinary class"}, {"kind=Field", "Pull member up"},
            {"kind=LocalVariable", "Inline variable"}, {"kind=Package", ""}, {"kind=TypeParameter", ""}, {"kind=Unknown", ""},
            {"symbolKind=Method", ""}, {"elementKind=Method", ""}};

        for (String[] row : table) {
            answer[0] = row[0];
            List<Object> actions = new ArrayList<>();
            refactorings.offered(uri, file, cursor, cursor, kind -> true, actions);
            List<String> offered = actions.stream().map(a -> ((JsonNode) JSON.valueToTree(a)).path("title").asText()).toList();
            if (row[1].isEmpty()) {
                assertTrue(offered.isEmpty(), row[0] + " offered " + offered);
            } else {
                assertTrue(offered.contains(row[1]), row[0] + " did not offer '" + row[1] + "': " + offered);
            }
        }
    }
}
