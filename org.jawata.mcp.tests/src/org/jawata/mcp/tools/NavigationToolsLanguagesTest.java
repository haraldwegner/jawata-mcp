package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.NavigationAnswer;
import org.jawata.spi.lang.SymbolNavigation.ReferenceKind;
import org.jawata.spi.lang.SymbolNavigation.SymbolHit;
import org.jawata.spi.lang.SymbolNavigation.SymbolQuery;
import org.junit.jupiter.api.Test;

/** The neutral search tool: its languages, its routing, and the language column it adds when more than one language answers. */
class NavigationToolsLanguagesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A navigation with plain rows; it records every query it was asked. */
    static final class StubNavigation implements SymbolNavigation {
        private final String language;
        private final List<SymbolHit> rows;
        final List<SymbolQuery> asked = new ArrayList<>();

        StubNavigation(String language, List<SymbolHit> rows) {
            this.language = language;
            this.rows = rows;
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public List<SymbolHit> search(SymbolQuery query) {
            asked.add(query);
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
        public NavigationAnswer references(ReferenceKind kind, Map<String, Object> arguments) {
            throw new UnsupportedOperationException("not used by these tests");
        }
    }

    private static SymbolHit row(String name, boolean binary) {
        Map<String, Object> fields = new java.util.LinkedHashMap<>();
        fields.put("name", name);
        fields.put("kind", "Class");
        fields.put("binary", binary);
        return new SymbolHit(fields);
    }

    private static JsonNode query(String projectKey) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("query", "Order*");
        if (projectKey != null) {
            node.put("projectKey", projectKey);
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> results(ToolResponse response) {
        return (List<Map<String, Object>>) ((Map<String, Object>) response.getData()).get("results");
    }

    @Test
    void aToolWithNoAnsweringNavigationIsRoutedAndNotApplicable() {
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, List::of);

        assertTrue(tool.languages().isEmpty(), "no navigation answers, so no language is named");
        assertTrue(tool.routedThroughProviders(), "the search tool is routed through the providers");

        Optional<ToolApplicability.Held> held = new ToolApplicability(() -> BoundLanguages.over(new EngineWhiteboard(), null))
            .judge(tool, MAPPER.createObjectNode());
        assertTrue(held.isPresent(), "a routed tool with no answering language is judged, not run");
        ToolResponse refusal = held.get().refusal(tool).orElseThrow();
        assertEquals("NOT_APPLICABLE", refusal.getError().getCode());
        assertEquals("NO_ANSWERING_LANGUAGE", ((Map<?, ?>) refusal.getData()).get("reason"));
    }

    @Test
    void languagesAreTheLanguagesOfTheAnsweringNavigationsInOrder() {
        StubNavigation x = new StubNavigation("x", List.of(row("A", false)));
        StubNavigation y = new StubNavigation("y", List.of(row("B", false)));
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, () -> List.of(x, y));

        assertEquals(Set.of("x", "y"), tool.languages());
    }

    @Test
    void aSingleNavigationAddsNoLanguageKeyToItsRows() {
        StubNavigation only = new StubNavigation("x", List.of(row("A", false), row("B", false)));
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, () -> List.of(only));

        List<Map<String, Object>> rows = results(tool.execute(query(null)));

        assertEquals(2, rows.size());
        for (Map<String, Object> r : rows) {
            assertFalse(r.containsKey("language"), "one language answering adds no language key: " + r);
        }
        assertEquals(List.of("name", "kind", "binary"), new ArrayList<>(rows.get(0).keySet()),
            "the stub's own key order is kept");
    }

    @Test
    void twoNavigationsEachAddTheirLanguageAsTheFirstKeyAndKeepTheNavigationOrder() {
        StubNavigation x = new StubNavigation("x", List.of(row("A", false)));
        StubNavigation y = new StubNavigation("y", List.of(row("B", false)));
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, () -> List.of(x, y));

        List<Map<String, Object>> rows = results(tool.execute(query(null)));

        assertEquals(2, rows.size());
        assertEquals("x", rows.get(0).get("language"));
        assertEquals("language", new ArrayList<>(rows.get(0).keySet()).get(0), "language is the first key");
        assertEquals("y", rows.get(1).get("language"));
        assertEquals("language", new ArrayList<>(rows.get(1).keySet()).get(0), "language is the first key");
    }

    @Test
    void aBinaryRowSortsAfterASourceRowOfTheSameSearch() {
        StubNavigation only = new StubNavigation("x", List.of(row("BinaryOne", true), row("SourceOne", false)));
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, () -> List.of(only));

        List<Map<String, Object>> rows = results(tool.execute(query(null)));

        assertEquals("SourceOne", rows.get(0).get("name"), "the source row comes first");
        assertEquals("BinaryOne", rows.get(1).get("name"), "the binary row sorts after it");
    }

    @Test
    void theProjectKeyOfTheCallReachesTheNavigationQuery() {
        StubNavigation only = new StubNavigation("x", List.of(row("A", false)));
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, () -> List.of(only));

        tool.execute(query("p1"));

        assertEquals(1, only.asked.size());
        assertEquals("p1", only.asked.get(0).projectKey());
    }
}
