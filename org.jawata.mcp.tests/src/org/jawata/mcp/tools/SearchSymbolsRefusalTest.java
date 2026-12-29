package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.NavigationRefused;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.SymbolHit;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** The neutral search tool answers a refused navigation with the refusal, not with an internal error. */
class SearchSymbolsRefusalTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String INDEXING_MESSAGE = "C++ project is indexing, 5 of 6 files; ask again when it is done.";

    /** A navigation that refuses every search, or throws the given exception, or answers the given rows. */
    static final class StubNavigation implements SymbolNavigation {
        private final String language;
        private final NavigationRefused refusal;
        private final RuntimeException thrown;
        private final List<SymbolHit> rows;
        final List<SymbolQuery> asked = new ArrayList<>();

        StubNavigation(String language, NavigationRefused refusal, RuntimeException thrown, List<SymbolHit> rows) {
            this.language = language;
            this.refusal = refusal;
            this.thrown = thrown;
            this.rows = rows;
        }

        static StubNavigation refusing(String language, NavigationRefused refusal) {
            return new StubNavigation(language, refusal, null, List.of());
        }

        static StubNavigation answering(String language, List<SymbolHit> rows) {
            return new StubNavigation(language, null, null, rows);
        }

        static StubNavigation throwing(String language, RuntimeException thrown) {
            return new StubNavigation(language, null, thrown, List.of());
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public List<SymbolHit> search(SymbolQuery query) {
            asked.add(query);
            if (refusal != null) {
                throw refusal;
            }
            if (thrown != null) {
                throw thrown;
            }
            return rows;
        }

        @Override
        public Optional<SymbolHit> definition(String address, String projectKey) {
            return Optional.empty();
        }

        @Override
        public Set<ReferenceKind> referenceKinds() {
            return Set.of();
        }

        @Override
        public org.jawata.spi.lang.SymbolRefs references(ReferenceKind kind, org.jawata.spi.lang.SymbolAddress at,
                org.jawata.spi.lang.ReferenceScope scope) {
            throw new UnsupportedOperationException("not used by these tests");
        }
    }

    private static NavigationRefused indexing() {
        return new NavigationRefused("PROJECT_LOADING", INDEXING_MESSAGE, "Call health_check to monitor loading status.", null, null);
    }

    private static SymbolHit row(String name) {
        return new SymbolHit(name, "Class", null, false, null, null, null, null, null, null, null, null);
    }

    private static JsonNode query() {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("query", "Order*");
        return node;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> results(ToolResponse response) {
        return (List<Map<String, Object>>) ((Map<String, Object>) response.getData()).get("results");
    }

    @Test
    void aSoleRefusingNavigationAnswersItsRefusal() {
        StubNavigation x = StubNavigation.refusing("x", indexing());
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, (file, key) -> List.of(x));

        ToolResponse response = tool.execute(query());

        assertFalse(response.isSuccess(), "a refused search is not a success");
        assertEquals("PROJECT_LOADING", response.getError().getCode());
        assertEquals(INDEXING_MESSAGE, response.getError().getMessage());
    }

    @Test
    void aRefusingNavigationBesideAnAnsweringOneGivesOnlyTheAnsweringRows() {
        StubNavigation x = StubNavigation.refusing("x", indexing());
        StubNavigation y = StubNavigation.answering("y", List.of(row("B")));
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, (file, key) -> List.of(x, y));

        ToolResponse response = tool.execute(query());

        assertTrue(response.isSuccess(), "one navigation answered, so the search succeeds");
        List<Map<String, Object>> rows = results(response);
        assertEquals(1, rows.size(), "exactly the answering navigation's row: " + rows);
        assertEquals("B", rows.get(0).get("name"));
        assertEquals("y", rows.get(0).get("language"), "the answering navigation's language key is carried");
    }

    @Test
    void twoRefusingNavigationsAnswerTheFirstRefusal() {
        NavigationRefused second = new NavigationRefused("PROJECT_LOADING", "second project is indexing.", "wait.", null, null);
        StubNavigation x = StubNavigation.refusing("x", indexing());
        StubNavigation y = StubNavigation.refusing("y", second);
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, (file, key) -> List.of(x, y));

        ToolResponse response = tool.execute(query());

        assertFalse(response.isSuccess(), "every navigation refused, so the search is not a success");
        assertEquals("PROJECT_LOADING", response.getError().getCode());
        assertEquals(INDEXING_MESSAGE, response.getError().getMessage(), "the first refusal's message, not the second's");
    }

    @Test
    void aProjectNotLoadedRefusalDoesNotDecideWhenAnotherNavigationRefusesWithAHint() {
        NavigationRefused cpp = new NavigationRefused("PROJECT_NOT_LOADED", "No C++ project is loaded.", "Add one with project(action=add).", null, null);
        NavigationRefused java = new NavigationRefused("SYMBOL_NOT_FOUND", "no such symbol", "workspace 'x' has it, in project 'y'", null, null);
        StubNavigation x = StubNavigation.refusing("cpp", cpp);
        StubNavigation y = StubNavigation.refusing("java", java);
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, (file, key) -> List.of(x, y));

        ToolResponse response = tool.execute(query());

        assertFalse(response.isSuccess());
        assertEquals("SYMBOL_NOT_FOUND", response.getError().getCode());
        assertEquals("workspace 'x' has it, in project 'y'", response.getError().getHint());
    }

    @Test
    void twoProjectNotLoadedRefusalsKeepTheFirst() {
        NavigationRefused first = new NavigationRefused("PROJECT_NOT_LOADED", "No C++ project is loaded.", "first hint", null, null);
        NavigationRefused second = new NavigationRefused("PROJECT_NOT_LOADED", "No Java project is loaded.", "second hint", null, null);
        StubNavigation x = StubNavigation.refusing("cpp", first);
        StubNavigation y = StubNavigation.refusing("java", second);
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, (file, key) -> List.of(x, y));

        ToolResponse response = tool.execute(query());

        assertFalse(response.isSuccess());
        assertEquals("PROJECT_NOT_LOADED", response.getError().getCode());
        assertEquals("first hint", response.getError().getHint());
    }

    @Test
    void aNavigationThrowingAnUnexpectedExceptionStillGivesInternalError() {
        StubNavigation x = StubNavigation.throwing("x", new IllegalStateException("boom"));
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, (file, key) -> List.of(x));

        ToolResponse response = tool.execute(query());

        assertFalse(response.isSuccess());
        assertEquals("INTERNAL_ERROR", response.getError().getCode());
    }
}
