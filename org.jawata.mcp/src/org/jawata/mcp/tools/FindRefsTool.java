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
    private final java.util.function.BiFunction<String, String, List<org.jawata.spi.lang.SymbolNavigation>> navigations;

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER = new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * @param workspace   the neutral workspace, read at call time
     * @param navigations the navigations of the languages, in board order, read at each call
     */
    public FindRefsTool(Supplier<? extends org.jawata.spi.lang.LoadedWorkspace> workspace,
            java.util.function.BiFunction<String, String, List<org.jawata.spi.lang.SymbolNavigation>> navigations) {
        super(workspace);
        this.navigations = navigations;
    }

    /** The languages whose navigations answer some reference kind, in board order. */
    @Override
    public java.util.Set<String> languages() {
        java.util.Set<String> languages = new java.util.LinkedHashSet<>();
        for (org.jawata.spi.lang.SymbolNavigation navigation : navigations.apply(null, null)) {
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
        String filePath = blankToNull(getStringParam(arguments, "filePath"));
        String projectKey = blankToNull(getStringParam(arguments, "projectKey"));
        List<org.jawata.spi.lang.SymbolNavigation> answering = new java.util.ArrayList<>();
        for (org.jawata.spi.lang.SymbolNavigation navigation : navigations.apply(filePath, projectKey)) {
            if (navigation.referenceKinds().contains(asked)) {
                answering.add(navigation);
            }
        }
        if (answering.isEmpty()) {
            return ToolResponse.invalidParameter("kind", "No bound language answers kind '" + kind + "'.");
        }
        java.util.List<String> fields;
        try {
            fields = org.jawata.mcp.tools.shared.FieldsProjection.parse(arguments);
        } catch (IllegalArgumentException e) {
            return ToolResponse.invalidParameter("fields", e.getMessage());
        }
        String named = symbol != null && !symbol.isBlank() ? symbol : (query != null && !query.isBlank() ? query : null);
        org.jawata.spi.lang.SymbolAddress address = named != null
            ? new org.jawata.spi.lang.SymbolAddress.Named(named)
            : new org.jawata.spi.lang.SymbolAddress.At(filePath, intArg(arguments, "line", -1), intArg(arguments, "column", -1));
        Integer maxResults = arguments.hasNonNull("maxResults") ? arguments.get("maxResults").asInt() : null;
        org.jawata.spi.lang.ReferenceScope scope = new org.jawata.spi.lang.ReferenceScope(
            blankToNull(getStringParam(arguments, "scope")), projectKey, maxResults);
        java.util.List<org.jawata.spi.lang.SymbolNavigation> answered = new java.util.ArrayList<>();
        java.util.List<org.jawata.spi.lang.SymbolRefs> answers = new java.util.ArrayList<>();
        org.jawata.spi.lang.NavigationRefused firstRefused = null;
        for (org.jawata.spi.lang.SymbolNavigation navigation : answering) {
            try {
                answers.add(navigation.references(asked, address, scope));
                answered.add(navigation);
            } catch (org.jawata.spi.lang.NavigationRefused refused) {
                if (firstRefused == null) {
                    firstRefused = refused;
                }
            }
        }
        if (answers.isEmpty()) {
            return NavigationAnswers.toResponse(firstRefused);
        }
        boolean multiple = answered.size() > 1;
        java.util.List<Map<String, Object>> rows = new java.util.ArrayList<>();
        int total = 0;
        boolean truncated = false;
        for (int i = 0; i < answers.size(); i++) {
            org.jawata.spi.lang.SymbolRefs refs = answers.get(i);
            String language = answered.get(i).language();
            total += refs.total();
            truncated |= refs.truncated();
            for (org.jawata.spi.lang.SymbolRef ref : refs.rows()) {
                rows.add(renderRow(kind, ref, multiple ? language : null));
            }
        }
        org.jawata.spi.lang.SymbolRefs.Subject subject = answers.get(0).subject();
        List<Map<String, Object>> projected = org.jawata.mcp.tools.shared.FieldsProjection.project(rows, fields);
        Map<String, Object> data = new LinkedHashMap<>();
        List<String> suggested;
        if (kind.equals("implementations")) {
            put(data, "symbol", subject.symbol());
            put(data, "isInterface", subject.isInterface());
            put(data, "method", subject.method());
            data.put("totalImplementations", rows.size());
            data.put("implementations", projected);
            suggested = List.of("inspect(kind=type_hierarchy) for full inheritance chain", "find_references to see all usages",
                "inspect(kind=type_members) to see members of an implementation");
        } else if (kind.equals("method_references")) {
            put(data, "methodName", subject.method());
            put(data, "declaringType", subject.declaringType());
            data.put("totalMethodReferences", rows.size());
            data.put("methodReferences", projected);
            suggested = List.of("find_references for all references including regular calls",
                "get_call_hierarchy(direction=incoming) to see all callers");
        } else {
            put(data, "symbol", subject.symbol());
            put(data, "symbolKind", subject.symbolKind());
            put(data, "containingType", subject.containingType());
            data.put("lineBase", 0);
            data.put("totalReferences", total);
            data.put("returnedReferences", rows.size());
            put(data, "overloadsSearched", subject.overloadsSearched());
            data.put("references", projected);
            if (!subject.skippedFiles().isEmpty()) {
                data.put("skippedFiles", subject.skippedFiles());
                data.put("skippedNote", skippedNote(subject.skippedFiles()));
            }
            suggested = List.of("go_to_definition to see the symbol definition", "inspect(kind=type_hierarchy) for type symbols");
        }
        return ToolResponse.success(data, org.jawata.mcp.models.ResponseMeta.builder()
            .totalCount(total)
            .returnedCount(rows.size())
            .truncated(truncated)
            .suggestedNextTools(suggested)
            .build());
    }

    private static Map<String, Object> renderRow(String kind, org.jawata.spi.lang.SymbolRef ref, String language) {
        Map<String, Object> row = new LinkedHashMap<>();
        put(row, "language", language);
        if (kind.equals("implementations")) {
            put(row, "method", ref.method());
            put(row, "name", ref.name());
            put(row, "qualifiedName", ref.qualifiedName());
            put(row, "kind", ref.kind());
            put(row, "filePath", ref.filePath());
            put(row, "line", ref.line());
            put(row, "column", ref.column());
        } else if (kind.equals("method_references")) {
            put(row, "filePath", ref.filePath());
            put(row, "unresolved", ref.unresolved());
            put(row, "unresolvedReason", ref.unresolvedReason());
            put(row, "offset", ref.offset());
            put(row, "length", ref.length());
            put(row, "line", ref.line());
            put(row, "column", ref.column());
            put(row, "context", ref.context());
        } else {
            put(row, "filePath", ref.filePath());
            put(row, "line", ref.line());
            put(row, "column", ref.column());
            put(row, "endLine", ref.endLine());
            put(row, "endColumn", ref.endColumn());
            put(row, "context", ref.context());
            put(row, "resolved", ref.resolved());
            put(row, "unresolvedReason", ref.unresolvedReason());
            put(row, "referenceKind", ref.referenceKind());
        }
        return row;
    }

    private static String skippedNote(List<String> skipped) {
        String first = String.join(", ", skipped.subList(0, Math.min(5, skipped.size())));
        return "The compiler library failed on " + skipped.size() + " file(s); their uses are not in this answer: " + first + ".";
    }

    private static void put(Map<String, Object> target, String key, Object value) {
        if (value != null) {
            target.put(key, value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static int intArg(JsonNode arguments, String name, int fallback) {
        JsonNode node = arguments.get(name);
        return node == null || node.isNull() ? fallback : node.asInt(fallback);
    }
}
