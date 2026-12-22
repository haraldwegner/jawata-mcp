package org.jawata.mcp.tools;

import com.fasterxml.jackson.databind.JsonNode;
import org.jawata.mcp.models.ToolResponse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Sprint 16b/A (v1.1.1) — parametric reference/navigation front door, collapsing
 * find_references / find_implementations / find_method_references by {@code kind}.
 * Read-only; delegates self-validate their position/symbol inputs.
 */
public class FindRefsTool extends WorkspaceTool<org.jawata.spi.lang.LoadedWorkspace> {

    /** This tool only searches or reads (28i finding 15): its answer names what it searched. */
    @Override
    public boolean stampsWhatItSearched(com.fasterxml.jackson.databind.JsonNode arguments) {
        return true;
    }

    private static final List<String> KINDS = List.of("references", "implementations", "method_references");

    /** The navigations the languages offer now, read at each call. */
    private final Supplier<List<org.jawata.spi.lang.SymbolNavigation>> navigations;

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER = new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * @param workspace   the neutral workspace, read at call time
     * @param navigations the navigations of the languages, in board order, read at each call
     */
    public FindRefsTool(Supplier<? extends org.jawata.spi.lang.LoadedWorkspace> workspace,
            Supplier<List<org.jawata.spi.lang.SymbolNavigation>> navigations) {
        super(workspace);
        this.navigations = navigations;
    }

    /** The languages whose navigations answer some reference kind, in board order. */
    @Override
    public java.util.Set<String> languages() {
        java.util.Set<String> languages = new java.util.LinkedHashSet<>();
        for (org.jawata.spi.lang.SymbolNavigation navigation : navigations.get()) {
            if (!navigation.referenceKinds().isEmpty()) {
                languages.add(navigation.language());
            }
        }
        return languages;
    }

    @Override
    public boolean routedThroughProviders() {
        return true;
    }

    @Override
    public String getName() {
        return "find_references";
    }

    @Override
    public String getDescription() {
        return """
            Find references to a symbol.

            USAGE: find_references(kind="<kind>", ...)
            - references: all references.
            - implementations: implementations/subtypes of a type or method.
            - method_references: `Foo::bar` expressions only (calls: get_call_hierarchy direction=incoming).
            Address by filePath + ZERO-BASED line/column, or symbol="pkg.Type", "pkg.Type#member",
            "pkg.Type#method(int)". fields=[...] trims rows.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        Map<String, Object> kind = new LinkedHashMap<>();
        kind.put("type", "string");
        kind.put("enum", KINDS);
        kind.put("description", "Which search.");
        properties.put("kind", kind);
        properties.put("filePath", Map.of("type", "string", "description", "Source file."));
        properties.put("line", Map.of("type", "integer", "description", "Zero-based line."));
        properties.put("column", Map.of("type", "integer", "description", "Zero-based column."));
        properties.put("symbol", Map.of("type", "string", "description",
            "FQN instead of a position."));
        properties.put("scope", Map.of("type", "string", "enum", List.of("workspace", "project"),
            "description", "With symbol; project needs projectKey."));
        properties.put("query", Map.of("type", "string", "description",
            "Alias for symbol."));
        properties.put("maxResults", Map.of("type", "integer", "description", "Result cap."));
        properties.put("fields",
            org.jawata.mcp.tools.shared.FieldsProjection.schemaProperty("result"));
        schema.put("properties", properties);
        schema.put("required", List.of("kind"));
        return withProjectKey(schema);
    }

    @Override
    protected ToolResponse executeWithWorkspace(org.jawata.spi.lang.LoadedWorkspace workspace, JsonNode arguments) {
        String kind = getStringParam(arguments, "kind");
        if (kind == null || kind.isBlank()) {
            return ToolResponse.invalidParameter("kind", "kind is required; one of " + KINDS);
        }
        // v2.8.1 (dogfood 2026-07-11): the pre-2.8.1 description advertised
        // `query`, but no delegate consumed it — honor it as a symbol alias.
        // Explicit `symbol` wins on conflict.
        String symbol = getStringParam(arguments, "symbol");
        String query = getStringParam(arguments, "query");
        if ((symbol == null || symbol.isBlank()) && query != null && !query.isBlank()
                && arguments instanceof com.fasterxml.jackson.databind.node.ObjectNode obj) {
            obj.put("symbol", query);
        }
        if (!KINDS.contains(kind)) {
            return ToolResponse.invalidParameter("kind", "Unknown kind '" + kind + "'. Allowed: " + KINDS);
        }
        org.jawata.spi.lang.SymbolNavigation.ReferenceKind asked = null;
        for (org.jawata.spi.lang.SymbolNavigation.ReferenceKind candidate : org.jawata.spi.lang.SymbolNavigation.ReferenceKind.values()) {
            if (candidate.name().toLowerCase(java.util.Locale.ROOT).equals(kind)) {
                asked = candidate;
            }
        }
        List<org.jawata.spi.lang.SymbolNavigation> answering = new java.util.ArrayList<>();
        for (org.jawata.spi.lang.SymbolNavigation navigation : navigations.get()) {
            if (navigation.referenceKinds().contains(asked)) {
                answering.add(navigation);
            }
        }
        if (answering.isEmpty()) {
            return ToolResponse.invalidParameter("kind", "No bound language answers kind '" + kind + "'.");
        }
        Map<String, Object> handed = MAPPER.convertValue(arguments,
            new com.fasterxml.jackson.core.type.TypeReference<java.util.LinkedHashMap<String, Object>>() {});
        ToolResponse firstRefusal = null;
        for (org.jawata.spi.lang.SymbolNavigation navigation : answering) {
            ToolResponse response = NavigationAnswers.toResponse(navigation.references(asked, handed));
            if (response.isSuccess()) {
                return response;
            }
            if (firstRefusal == null) {
                firstRefusal = response;
            }
        }
        return firstRefusal;
    }
}
