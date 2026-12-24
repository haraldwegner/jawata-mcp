package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.SymbolHit;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** The rows search_symbols renders from a typed hit: the keys, their order, and which keys a null component leaves out. */
class SearchSymbolsRowsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final List<String> ALL_KEYS = List.of("name", "kind", "filePath", "binary", "line", "column",
        "qualifiedName", "package", "signature", "type", "containingType", "containingTypeQualified");

    /** A navigation that answers the given hits and nothing else. */
    static final class StubNavigation implements SymbolNavigation {
        private final List<SymbolHit> rows;

        StubNavigation(List<SymbolHit> rows) {
            this.rows = rows;
        }

        @Override
        public String language() {
            return "x";
        }

        @Override
        public List<SymbolHit> search(SymbolQuery query) {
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

    private static JsonNode query() {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("query", "Order*");
        return node;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rowsOf(SymbolHit hit) {
        SearchSymbolsTool tool = new SearchSymbolsTool(() -> null, (file, key) -> List.of(new StubNavigation(List.of(hit))));
        ToolResponse response = tool.execute(query());
        return (List<Map<String, Object>>) ((Map<String, Object>) response.getData()).get("results");
    }

    @Test
    void aHitWithEveryComponentRendersEveryKeyInOrder() {
        SymbolHit hit = new SymbolHit("Calculator", "Class", "src/Calculator.java", false, 12, 4,
            "com.example.Calculator", "com.example", "add(int,int)", "int", "Calc", "com.example.Calc");

        List<Map<String, Object>> rows = rowsOf(hit);

        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals(ALL_KEYS, new ArrayList<>(row.keySet()), "the keys, in this order");
        assertEquals("Calculator", row.get("name"));
        assertEquals("Class", row.get("kind"));
        assertEquals("src/Calculator.java", row.get("filePath"));
        assertEquals(false, row.get("binary"));
        assertEquals(12, row.get("line"));
        assertEquals(4, row.get("column"));
        assertEquals("com.example.Calculator", row.get("qualifiedName"));
        assertEquals("com.example", row.get("package"));
        assertEquals("add(int,int)", row.get("signature"));
        assertEquals("int", row.get("type"));
        assertEquals("Calc", row.get("containingType"));
        assertEquals("com.example.Calc", row.get("containingTypeQualified"));
    }

    @Test
    void aHitWithOnlyNameAndKindRendersExactlyThoseTwoKeys() {
        SymbolHit hit = new SymbolHit("Calculator", "Class", null, null, null, null, null, null, null, null, null, null);

        List<Map<String, Object>> rows = rowsOf(hit);

        assertEquals(1, rows.size());
        assertEquals(List.of("name", "kind"), new ArrayList<>(rows.get(0).keySet()));
    }

    @Test
    void aBinaryHitRendersBinaryTrue() {
        SymbolHit hit = new SymbolHit("Calculator", "Class", null, true, null, null, null, null, null, null, null, null);

        List<Map<String, Object>> rows = rowsOf(hit);

        assertEquals(1, rows.size());
        assertTrue((Boolean) rows.get(0).get("binary"), "a binary hit renders binary true");
    }
}
