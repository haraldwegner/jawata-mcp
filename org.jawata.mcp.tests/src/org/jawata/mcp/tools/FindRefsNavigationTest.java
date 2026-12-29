package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.NavigationRefused;
import org.jawata.spi.lang.ReferenceScope;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.ReferenceKind;
import org.jawata.spi.lang.SymbolRef;
import org.jawata.spi.lang.SymbolRefs;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** The neutral find_references: its languages, its routing, and how one call is handed to the navigations that answer by its place. */
class FindRefsNavigationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<ReferenceKind> REFS = Set.of(ReferenceKind.REFERENCES);
    private static final SymbolRefs.Subject SUBJECT =
        new SymbolRefs.Subject("a.B#c", "method", "a.B", null, null, null, null, List.of());

    /** A navigation with a canned typed answer or a canned refusal; it records every kind, address and scope it was asked. */
    static final class StubNavigation implements SymbolNavigation {
        private final String language;
        private final Set<ReferenceKind> kinds;
        private final SymbolRefs answer;
        private final NavigationRefused refusal;
        final List<ReferenceKind> askedKinds = new ArrayList<>();
        final List<SymbolAddress> askedAddresses = new ArrayList<>();
        final List<ReferenceScope> askedScopes = new ArrayList<>();

        StubNavigation(String language, Set<ReferenceKind> kinds, SymbolRefs answer, NavigationRefused refusal) {
            this.language = language;
            this.kinds = kinds;
            this.answer = answer;
            this.refusal = refusal;
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public List<SymbolHit> search(SymbolQuery query) {
            return List.of();
        }

        @Override
        public Optional<SymbolHit> definition(String address, String projectKey) {
            return Optional.empty();
        }

        @Override
        public Set<ReferenceKind> referenceKinds() {
            return kinds;
        }

        @Override
        public SymbolRefs references(ReferenceKind kind, SymbolAddress at, ReferenceScope scope) {
            askedKinds.add(kind);
            askedAddresses.add(at);
            askedScopes.add(scope);
            if (refusal != null) {
                throw refusal;
            }
            return answer;
        }
    }

    private static StubNavigation answering(String language, SymbolRefs answer) {
        return new StubNavigation(language, REFS, answer, null);
    }

    private static StubNavigation refusing(String language, NavigationRefused refusal) {
        return new StubNavigation(language, REFS, null, refusal);
    }

    private static NavigationRefused refused(String code) {
        return new NavigationRefused(code, "refused " + code, null, null, null);
    }

    private static SymbolRefs answer(List<SymbolRef> rows, int total, boolean truncated) {
        return new SymbolRefs(rows, total, truncated, SUBJECT);
    }

    /** A reference row with a context, resolved, and a reference kind; every other component is null. */
    private static SymbolRef refRow(String file, int line, int column) {
        return new SymbolRef(file, line, column, null, null, "ctx", "call", true, null, null, null, null, null, null, null, null);
    }

    private static List<SymbolNavigation> nav(SymbolNavigation... navigations) {
        return List.of(navigations);
    }

    private static FindRefsTool toolWith(SymbolNavigation... navigations) {
        List<SymbolNavigation> board = List.of(navigations);
        return new FindRefsTool(() -> null, (file, key) -> board);
    }

    private static ObjectNode args(String kind) {
        ObjectNode node = MAPPER.createObjectNode();
        if (kind != null) {
            node.put("kind", kind);
        }
        return node;
    }

    private static JsonNode call(String kind, String query) {
        ObjectNode node = args(kind);
        if (query != null) {
            node.put("query", query);
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(ToolResponse response) {
        return (Map<String, Object>) response.getData();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rowsOf(ToolResponse response, String key) {
        return (List<Map<String, Object>>) data(response).get(key);
    }

    private static List<String> nextToolsOf(ToolResponse response) {
        JsonNode next = MAPPER.valueToTree(response.getMeta()).get("suggestedNextTools");
        List<String> tools = new ArrayList<>();
        for (JsonNode tool : next) {
            tools.add(tool.asText());
        }
        return tools;
    }

    @Test
    void noAnsweringNavigationMakesTheToolRoutedAndNotApplicable() {
        FindRefsTool tool = new FindRefsTool(() -> null, (file, key) -> List.of());

        assertTrue(tool.languages().isEmpty(), "no navigation answers, so no language is named");
        assertTrue(tool.routedThroughProviders(), "the find tool is routed through the providers");

        Optional<ToolApplicability.Held> held = new ToolApplicability(() -> BoundLanguages.over(new EngineWhiteboard(), null))
            .judge(tool, MAPPER.createObjectNode());
        assertTrue(held.isPresent(), "a routed tool with no answering language is judged, not run");
        ToolResponse refusal = held.get().refusal(tool).orElseThrow();
        assertEquals("NOT_APPLICABLE", refusal.getError().getCode());
        assertEquals("NO_ANSWERING_LANGUAGE", ((Map<?, ?>) refusal.getData()).get("reason"));
    }

    @Test
    void languagesAreThoseOfTheNavigationsThatAnswerAReferenceKind() {
        StubNavigation silent = new StubNavigation("a", Set.of(), null, null);
        StubNavigation answering = answering("b", answer(List.of(), 0, false));

        assertEquals(Set.of("b"), toolWith(silent, answering).languages());
    }

    @Test
    void theCallsFilePathAndProjectKeyReachTheFunction() {
        StubNavigation navigation = answering("java", answer(List.of(), 0, false));
        List<String> files = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        FindRefsTool tool = new FindRefsTool(() -> null, (file, key) -> {
            files.add(file);
            keys.add(key);
            return nav(navigation);
        });
        ObjectNode node = args("references");
        node.put("filePath", "F.java");
        node.put("line", 1);
        node.put("column", 2);
        node.put("projectKey", "p1");

        tool.execute(node);

        assertTrue(files.contains("F.java"), "the call's file reaches the function: " + files);
        assertTrue(keys.contains("p1"), "the call's projectKey reaches the function: " + keys);
    }

    @Test
    void onlyTheNavigationTheFunctionGivesForTheFileIsAsked() {
        StubNavigation first = answering("first", new SymbolRefs(List.of(refRow("A.java", 1, 1)), 1, false, SUBJECT));
        StubNavigation second = answering("second", new SymbolRefs(List.of(refRow("B.java", 2, 2)), 1, false, SUBJECT));
        FindRefsTool tool = new FindRefsTool(() -> null,
            (file, key) -> "B.java".equals(file) ? nav(second) : nav(first, second));
        ObjectNode node = args("references");
        node.put("filePath", "B.java");
        node.put("line", 2);
        node.put("column", 2);

        ToolResponse response = tool.execute(node);

        assertTrue(first.askedKinds.isEmpty(), "the first navigation is not asked for B.java");
        assertEquals(List.of(ReferenceKind.REFERENCES), second.askedKinds);
        assertEquals("B.java", rowsOf(response, "references").get(0).get("filePath"));

        StubNavigation firstAgain = answering("first", new SymbolRefs(List.of(refRow("A.java", 1, 1)), 1, false, SUBJECT));
        StubNavigation secondAgain = answering("second", new SymbolRefs(List.of(refRow("B.java", 2, 2)), 1, false, SUBJECT));
        FindRefsTool reversed = new FindRefsTool(() -> null,
            (file, key) -> "B.java".equals(file) ? nav(secondAgain) : nav(secondAgain, firstAgain));

        ToolResponse reversedResponse = reversed.execute(node);

        assertTrue(firstAgain.askedKinds.isEmpty(), "the same holds when the board is bound the other way");
        assertEquals("B.java", rowsOf(reversedResponse, "references").get(0).get("filePath"));
    }

    @Test
    void withNoFileAndNoProjectKeyEveryNavigationIsAskedAndTheRowsMergeInNavigationOrder() {
        StubNavigation first = answering("first", answer(List.of(refRow("A.java", 1, 1)), 1, false));
        StubNavigation second = answering("second", answer(List.of(refRow("B.java", 2, 2), refRow("B.java", 3, 3)), 3, true));
        FindRefsTool tool = new FindRefsTool(() -> null, (file, key) -> nav(first, second));

        ToolResponse response = tool.execute(args("references"));

        assertEquals(List.of(ReferenceKind.REFERENCES), first.askedKinds);
        assertEquals(List.of(ReferenceKind.REFERENCES), second.askedKinds);
        List<Map<String, Object>> rows = rowsOf(response, "references");
        assertEquals(3, rows.size());
        assertEquals("first", rows.get(0).get("language"));
        assertEquals("second", rows.get(1).get("language"));
        assertEquals("second", rows.get(2).get("language"));
        assertEquals("language", rows.get(0).keySet().iterator().next(), "language is the first key of a merged row");
        assertEquals(4, data(response).get("totalReferences"), "the totals are added");
        assertTrue(response.getMeta().getTruncated(), "truncated when either navigation is truncated");
    }

    @Test
    void withOneAnsweringNavigationTheRowsCarryNoLanguageKey() {
        StubNavigation only = answering("java", answer(List.of(refRow("A.java", 1, 1)), 1, false));

        ToolResponse response = toolWith(only).execute(args("references"));

        assertFalse(rowsOf(response, "references").get(0).containsKey("language"),
            "a single answering navigation adds no language key");
    }

    @Test
    void aSymbolOrItsQueryAliasMakesANamedAddress() {
        StubNavigation bySymbol = answering("java", answer(List.of(), 0, false));
        ObjectNode withSymbol = args("references");
        withSymbol.put("symbol", "a.B#c");

        toolWith(bySymbol).execute(withSymbol);

        assertEquals(new SymbolAddress.Named("a.B#c"), bySymbol.askedAddresses.get(0));

        StubNavigation byQuery = answering("java", answer(List.of(), 0, false));

        toolWith(byQuery).execute(call("references", "a.B#c"));

        assertEquals(new SymbolAddress.Named("a.B#c"), byQuery.askedAddresses.get(0));
    }

    @Test
    void aFilePositionMakesAnAtAddressAndAMissingLineAndColumnAreMinusOne() {
        StubNavigation positioned = answering("java", answer(List.of(), 0, false));
        ObjectNode withPosition = args("references");
        withPosition.put("filePath", "F.java");
        withPosition.put("line", 3);
        withPosition.put("column", 4);

        toolWith(positioned).execute(withPosition);

        assertEquals(new SymbolAddress.At("F.java", 3, 4), positioned.askedAddresses.get(0));

        StubNavigation fileOnly = answering("java", answer(List.of(), 0, false));
        ObjectNode withFileOnly = args("references");
        withFileOnly.put("filePath", "F.java");

        toolWith(fileOnly).execute(withFileOnly);

        assertEquals(new SymbolAddress.At("F.java", -1, -1), fileOnly.askedAddresses.get(0));
    }

    @Test
    void scopeProjectKeyAndMaxResultsReachTheScopeAsGivenAndAreNullWhenAbsent() {
        StubNavigation given = answering("java", answer(List.of(), 0, false));
        ObjectNode withAll = args("references");
        withAll.put("symbol", "a.B#c");
        withAll.put("scope", "project");
        withAll.put("projectKey", "p");
        withAll.put("maxResults", 7);

        toolWith(given).execute(withAll);

        assertEquals(new ReferenceScope("project", "p", 7), given.askedScopes.get(0));

        StubNavigation absent = answering("java", answer(List.of(), 0, false));
        ObjectNode bare = args("references");
        bare.put("symbol", "a.B#c");

        toolWith(absent).execute(bare);

        assertEquals(new ReferenceScope(null, null, null), absent.askedScopes.get(0));
    }

    @Test
    void aRefusalOfTheOnlyAskedNavigationComesBackAsAnErrorWithItsCodeAndMessage() {
        StubNavigation refuses = refusing("java", new NavigationRefused("NOT_FOUND", "no such symbol", "try a name", null, null));

        ToolResponse response = toolWith(refuses).execute(call("references", "a.B#c"));

        assertFalse(response.isSuccess());
        assertEquals("NOT_FOUND", response.getError().getCode());
        assertEquals("no such symbol", response.getError().getMessage());
    }

    @Test
    void whenOneNavigationRefusesTheRowsOfTheSuccessComeBack() {
        StubNavigation refuses = refusing("first", refused("FIRST"));
        StubNavigation succeeds = answering("second", answer(List.of(refRow("B.java", 2, 2)), 1, false));

        ToolResponse response = toolWith(refuses, succeeds).execute(call("references", "a.B#c"));

        assertTrue(response.isSuccess());
        assertEquals("B.java", rowsOf(response, "references").get(0).get("filePath"));
    }

    @Test
    void whenEveryNavigationRefusesTheFirstRefusalIsAnswered() {
        StubNavigation first = refusing("first", refused("FIRST"));
        StubNavigation second = refusing("second", refused("SECOND"));

        ToolResponse response = toolWith(first, second).execute(call("references", "a.B#c"));

        assertFalse(response.isSuccess());
        assertEquals("FIRST", response.getError().getCode());
    }

    @Test
    void aProjectNotLoadedRefusalDoesNotDecideWhenAnotherNavigationRefusesWithAHint() {
        StubNavigation cpp = refusing("cpp", new NavigationRefused("PROJECT_NOT_LOADED", "No C++ project is loaded.", "Add one with project(action=add).", null, null));
        StubNavigation java = refusing("java", new NavigationRefused("SYMBOL_NOT_FOUND", "no such symbol", "workspace 'x' has it, in project 'y'", null, null));

        ToolResponse response = toolWith(cpp, java).execute(call("references", "a.B#c"));

        assertFalse(response.isSuccess());
        assertEquals("SYMBOL_NOT_FOUND", response.getError().getCode());
        assertEquals("workspace 'x' has it, in project 'y'", response.getError().getHint());
    }

    @Test
    void twoProjectNotLoadedRefusalsKeepTheFirst() {
        StubNavigation first = refusing("cpp", new NavigationRefused("PROJECT_NOT_LOADED", "No C++ project is loaded.", "first hint", null, null));
        StubNavigation second = refusing("java", new NavigationRefused("PROJECT_NOT_LOADED", "No Java project is loaded.", "second hint", null, null));

        ToolResponse response = toolWith(first, second).execute(call("references", "a.B#c"));

        assertFalse(response.isSuccess());
        assertEquals("PROJECT_NOT_LOADED", response.getError().getCode());
        assertEquals("first hint", response.getError().getHint());
    }

    @Test
    void theReferencesAnswerRendersItsKeysInOrderAndLeavesOutNullOnes() {
        SymbolRefs.Subject subject = new SymbolRefs.Subject("a.B#c", "method", null, 2, null, null, null, List.of("X.java"));
        StubNavigation navigation = answering("java", new SymbolRefs(List.of(refRow("A.java", 1, 1)), 1, false, subject));

        ToolResponse response = toolWith(navigation).execute(call("references", "a.B#c"));

        assertEquals(List.of("symbol", "symbolKind", "lineBase", "totalReferences", "returnedReferences", "overloadsSearched",
            "references", "skippedFiles", "skippedNote"), List.copyOf(data(response).keySet()));
        assertEquals(0, data(response).get("lineBase"));
        assertEquals(1, data(response).get("returnedReferences"));
        assertEquals("The compiler library failed on 1 file(s); their uses are not in this answer: X.java.",
            data(response).get("skippedNote"));
        assertEquals(List.of("filePath", "line", "column", "context", "resolved", "referenceKind"),
            List.copyOf(rowsOf(response, "references").get(0).keySet()));
    }

    @Test
    void theImplementationsAnswerRendersItsKeysInOrderAndItsRowKeys() {
        SymbolRefs.Subject subject = new SymbolRefs.Subject("a.I", "interface", null, null, true, "m", null, List.of());
        SymbolRef impl = new SymbolRef("B.java", 4, 5, null, null, null, null, null, null, null, null, null,
            "m", "B", "a.B", "class");
        StubNavigation navigation = new StubNavigation("java", Set.of(ReferenceKind.IMPLEMENTATIONS),
            new SymbolRefs(List.of(impl), 1, false, subject), null);

        ToolResponse response = toolWith(navigation).execute(call("implementations", "a.I"));

        assertEquals(List.of("symbol", "isInterface", "method", "totalImplementations", "implementations"),
            List.copyOf(data(response).keySet()));
        assertEquals(1, data(response).get("totalImplementations"));
        assertEquals(List.of("method", "name", "qualifiedName", "kind", "filePath", "line", "column"),
            List.copyOf(rowsOf(response, "implementations").get(0).keySet()));
    }

    @Test
    void theMethodReferencesAnswerRendersItsKeysInOrderAndItsRowKeys() {
        SymbolRefs.Subject subject = new SymbolRefs.Subject("a.B#m()", "method", null, null, null, "m", "a.B", List.of());
        SymbolRef use = new SymbolRef("C.java", 6, 7, null, null, "ctx", null, null, null, false, 10, 4, null, null, null, null);
        StubNavigation navigation = new StubNavigation("java", Set.of(ReferenceKind.METHOD_REFERENCES),
            new SymbolRefs(List.of(use), 1, false, subject), null);

        ToolResponse response = toolWith(navigation).execute(call("method_references", "a.B#m()"));

        assertEquals(List.of("methodName", "declaringType", "totalMethodReferences", "methodReferences"),
            List.copyOf(data(response).keySet()));
        assertEquals("m", data(response).get("methodName"));
        assertEquals(List.of("filePath", "unresolved", "offset", "length", "line", "column", "context"),
            List.copyOf(rowsOf(response, "methodReferences").get(0).keySet()));
    }

    @Test
    void fieldsTrimsEveryRowToTheNamedKeys() {
        StubNavigation navigation = answering("java", answer(List.of(refRow("A.java", 1, 1)), 1, false));
        ObjectNode node = args("references");
        node.put("symbol", "a.B#c");
        node.putArray("fields").add("filePath").add("line");

        ToolResponse response = toolWith(navigation).execute(node);

        assertEquals(List.of("filePath", "line"), List.copyOf(rowsOf(response, "references").get(0).keySet()));
    }

    @Test
    void anInvalidFieldsIsAParameterErrorForFields() {
        StubNavigation navigation = answering("java", answer(List.of(refRow("A.java", 1, 1)), 1, false));
        ObjectNode node = args("references");
        node.put("symbol", "a.B#c");
        node.put("fields", "filePath");

        ToolResponse response = toolWith(navigation).execute(node);

        assertEquals("INVALID_PARAMETER", response.getError().getCode());
        assertTrue(response.getError().getMessage().contains("fields"), response.getError().getMessage());
    }

    @Test
    void theMetaCarriesTheTotalTheRowsTheTruncationAndTheReferencesNextTools() {
        StubNavigation navigation = answering("java", answer(List.of(refRow("A.java", 1, 1), refRow("A.java", 2, 2)), 9, true));

        ToolResponse response = toolWith(navigation).execute(call("references", "a.B#c"));

        assertEquals(9, response.getMeta().getTotalCount());
        assertEquals(2, response.getMeta().getReturnedCount());
        assertTrue(response.getMeta().getTruncated());
        assertEquals(List.of("go_to_definition to see the symbol definition", "inspect(kind=type_hierarchy) for type symbols"),
            nextToolsOf(response));
    }

    @Test
    void theImplementationsMetaCarriesItsNextTools() {
        SymbolRefs.Subject subject = new SymbolRefs.Subject("a.I", "interface", null, null, true, null, null, List.of());
        StubNavigation navigation = new StubNavigation("java", Set.of(ReferenceKind.IMPLEMENTATIONS),
            new SymbolRefs(List.of(), 0, false, subject), null);

        ToolResponse response = toolWith(navigation).execute(call("implementations", "a.I"));

        assertEquals(List.of("inspect(kind=type_hierarchy) for full inheritance chain", "find_references to see all usages",
            "inspect(kind=type_members) to see members of an implementation"), nextToolsOf(response));
    }

    @Test
    void theMethodReferencesMetaCarriesItsNextTools() {
        SymbolRefs.Subject subject = new SymbolRefs.Subject("a.B#m()", "method", null, null, null, "m", "a.B", List.of());
        StubNavigation navigation = new StubNavigation("java", Set.of(ReferenceKind.METHOD_REFERENCES),
            new SymbolRefs(List.of(), 0, false, subject), null);

        ToolResponse response = toolWith(navigation).execute(call("method_references", "a.B#m()"));

        assertEquals(List.of("find_references for all references including regular calls",
            "get_call_hierarchy(direction=incoming) to see all callers"), nextToolsOf(response));
    }

    @Test
    void anUnknownKindIsAParameterErrorWithTheOldText() {
        StubNavigation navigation = answering("java", answer(List.of(), 0, false));

        ToolResponse response = toolWith(navigation).execute(call("bogus", "a.B#c"));

        assertEquals("INVALID_PARAMETER", response.getError().getCode());
        assertTrue(response.getError().getMessage().contains(
            "Unknown kind 'bogus'. Allowed: [references, implementations, method_references]"),
            "the message: " + response.getError().getMessage());
        assertTrue(navigation.askedKinds.isEmpty(), "no navigation is asked for an unknown kind");
    }

    @Test
    void aBlankKindIsAParameterError() {
        StubNavigation navigation = answering("java", answer(List.of(), 0, false));

        ToolResponse response = toolWith(navigation).execute(call(null, "a.B#c"));

        assertEquals("INVALID_PARAMETER", response.getError().getCode());
        assertTrue(response.getError().getMessage().contains("kind is required"), response.getError().getMessage());
    }

    @Test
    void aKindNoNavigationAnswersIsAParameterErrorNamingTheKind() {
        StubNavigation implementsOnly = new StubNavigation("java", Set.of(ReferenceKind.IMPLEMENTATIONS),
            answer(List.of(), 0, false), null);

        ToolResponse response = toolWith(implementsOnly).execute(call("references", "a.B#c"));

        assertEquals("INVALID_PARAMETER", response.getError().getCode());
        assertTrue(response.getError().getMessage().contains("references"), response.getError().getMessage());
    }
}
