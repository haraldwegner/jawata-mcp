package org.jawata.mcp.tools.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.FindRefsTool;
import org.jawata.mcp.tools.SearchSymbolsTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Golden answers of the unchanged search and find-references tools, without meta, captured before the navigation port exists. A golden
 * file that is absent is written from today's answer and the test fails, so the next run compares.
 */
class SymbolNavigationGoldenTest {

    private static final String FOLDER = "symbol-navigation-goldens";
    private final ObjectMapper mapper = new ObjectMapper();

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private static ObjectNode args(Object... keyValues) {
        ObjectNode node = new ObjectMapper().createObjectNode();
        for (int i = 0; i < keyValues.length; i += 2) {
            String key = (String) keyValues[i];
            Object value = keyValues[i + 1];
            if (value instanceof Integer number) {
                node.put(key, number);
            } else {
                node.put(key, (String) value);
            }
        }
        return node;
    }

    private String canonical(ToolResponse response, String root) throws IOException {
        ObjectNode node = mapper.createObjectNode();
        node.put("success", response.isSuccess());
        node.set("data", mapper.valueToTree(response.getData()));
        if (response.getError() != null) {
            node.set("error", mapper.valueToTree(response.getError()));
        }
        sortPagination(node);
        return mapper.writeValueAsString(node).replace(root, "<root>");
    }

    /**
     * Sorts the keys of every "pagination" object: SearchSymbolsTool builds it with Map.of, whose iteration order is randomised per
     * Java process. Every other object keeps its order, which the golden files compare.
     */
    private static void sortPagination(com.fasterxml.jackson.databind.JsonNode node) {
        if (node instanceof ObjectNode object) {
            if (object.get("pagination") instanceof ObjectNode pagination) {
                java.util.TreeMap<String, com.fasterxml.jackson.databind.JsonNode> sorted = new java.util.TreeMap<>();
                pagination.fields().forEachRemaining(field -> sorted.put(field.getKey(), field.getValue()));
                pagination.removeAll();
                sorted.forEach((key, value) -> pagination.set(key, value));
            }
            object.fields().forEachRemaining(field -> sortPagination(field.getValue()));
        } else if (node instanceof com.fasterxml.jackson.databind.node.ArrayNode array) {
            for (com.fasterxml.jackson.databind.JsonNode child : array) {
                sortPagination(child);
            }
        }
    }

    /** The golden answer of a case read from the source folder, or null while that case has no golden file. */
    private static String golden(String name) throws IOException {
        Path file = goldenFolderInSource().resolve(name + ".json");
        return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
    }

    /** The source folder of the golden files, found from the working directory upward to the folder that holds org.jawata.mcp.tests. */
    private static Path goldenFolderInSource() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("org.jawata.mcp.tests"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("the repository root holding org.jawata.mcp.tests was not found from the working directory");
        }
        return dir.resolve("org.jawata.mcp.tests").resolve("test-resources").resolve(FOLDER);
    }

    /**
     * The hits of search-method in the order of (filePath, line, column): equal hits come back in an order the search engine does not
     * fix between runs. Every other case is returned as it is, so it still compares exactly as captured.
     */
    private String inHitOrder(String name, String json) throws IOException {
        if (!name.equals("search-method")) {
            return json;
        }
        ObjectNode root = (ObjectNode) mapper.readTree(json);
        if (root.get("data") instanceof ObjectNode data && data.get("results") instanceof com.fasterxml.jackson.databind.node.ArrayNode results) {
            List<com.fasterxml.jackson.databind.JsonNode> rows = new ArrayList<>();
            results.forEach(rows::add);
            rows.sort(java.util.Comparator.<com.fasterxml.jackson.databind.JsonNode, String>comparing(r -> r.path("filePath").asText())
                    .thenComparingInt(r -> r.path("line").asInt())
                    .thenComparingInt(r -> r.path("column").asInt()));
            com.fasterxml.jackson.databind.node.ArrayNode sorted = mapper.createArrayNode();
            sorted.addAll(rows);
            data.set("results", sorted);
        }
        return mapper.writeValueAsString(root);
    }

    @Test
    void searchAndReferencesResponsesAreByteIdenticalWithoutMeta() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        String root = helper.getFixturePath("simple-maven").toString();
        SearchSymbolsTool search = org.jawata.mcp.tools.JavaNavigationTools.search(() -> service);
        FindRefsTool refs = org.jawata.mcp.tools.JavaNavigationTools.refs(() -> service);

        Map<String, Supplier<ToolResponse>> cases = new LinkedHashMap<>();
        cases.put("search-exact-class", () -> search.execute(args("query", "Calculator")));
        cases.put("search-wildcard-class", () -> search.execute(args("query", "Calc*", "kind", "Class")));
        cases.put("search-method", () -> search.execute(args("query", "add", "kind", "Method")));
        cases.put("search-field", () -> search.execute(args("query", "*", "kind", "Field")));
        cases.put("search-no-match", () -> search.execute(args("query", "NoSuchSymbolXyz")));
        cases.put("search-paged", () -> search.execute(args("query", "Calc*", "maxResults", 1, "offset", 1)));
        cases.put("refs-by-symbol", () -> refs.execute(args("kind", "references", "symbol", "com.example.Calculator")));
        cases.put("refs-by-position", () -> refs.execute(args("kind", "references",
                "filePath", root + "/src/main/java/com/example/Calculator.java", "line", 5, "column", 14)));
        cases.put("refs-overloaded-method", () -> refs.execute(args("kind", "references", "symbol", "com.example.Calculator#add")));
        cases.put("refs-implementations", () -> refs.execute(args("kind", "implementations", "symbol", "com.example.Calculator")));
        cases.put("refs-method-references", () -> refs.execute(args("kind", "method_references", "symbol", "com.example.Calculator#add")));
        cases.put("refs-unknown-kind", () -> refs.execute(args("kind", "bogus", "symbol", "com.example.Calculator")));
        cases.put("refs-file-no-project", () -> refs.execute(args("kind", "references",
                "filePath", "/tmp/no-project-here/Nothing.java", "line", 1, "column", 1)));
        cases.put("refs-unknown-symbol", () -> refs.execute(args("kind", "references", "symbol", "com.example.MissingType")));
        cases.put("refs-unknown-project-key", () -> refs.execute(args("kind", "references",
                "symbol", "com.example.Calculator", "projectKey", "no-such-project")));

        // One search whose answer is discarded: the first search of a process builds the index, and the order of its matches
        // can differ from the order of a settled index (run 3 of the golden test differed on search-method only).
        search.execute(args("query", "Calculator"));
        Path folder = goldenFolderInSource();
        List<String> written = new ArrayList<>();
        List<String> differs = new ArrayList<>();
        StringBuilder diagnosis = new StringBuilder();
        for (Map.Entry<String, Supplier<ToolResponse>> entry : cases.entrySet()) {
            String actual = canonical(entry.getValue().get(), root);
            String expected = golden(entry.getKey());
            if (expected == null) {
                Files.createDirectories(folder);
                Files.writeString(folder.resolve(entry.getKey() + ".json"), actual, StandardCharsets.UTF_8);
                written.add(entry.getKey() + ".json");
            } else if (!inHitOrder(entry.getKey(), expected).equals(inHitOrder(entry.getKey(), actual))) {
                differs.add(entry.getKey());
                int at = 0;
                while (at < expected.length() && at < actual.length() && expected.charAt(at) == actual.charAt(at)) {
                    at++;
                }
                diagnosis.append("\n[").append(entry.getKey()).append("] first difference at character ").append(at)
                        .append("\n golden: ").append(expected.substring(Math.max(0, at - 150), Math.min(expected.length(), at + 250)))
                        .append("\n actual: ").append(actual.substring(Math.max(0, at - 150), Math.min(actual.length(), at + 250)));
            }
        }
        if (!written.isEmpty()) {
            fail("captured; run again: " + written);
        }
        assertEquals(List.of(), differs, "answers differ from the golden files: " + differs + diagnosis);
    }
}
