package org.jawata.mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Search for types, methods, fields by name pattern.
 * Uses JDT SearchEngine for fast indexed search.
 */
public class SearchSymbolsTool extends WorkspaceTool<org.jawata.spi.lang.LoadedWorkspace> {

    /** This tool only searches or reads (28i finding 15): its answer names what it searched. */
    @Override
    public boolean stampsWhatItSearched(com.fasterxml.jackson.databind.JsonNode arguments) {
        return true;
    }

    private static final Logger log = LoggerFactory.getLogger(SearchSymbolsTool.class);

    /** The navigations the languages offer now, read at each call. */
    private final java.util.function.BiFunction<String, String, List<org.jawata.spi.lang.SymbolNavigation>> navigations;

    /**
     * @param workspace   the neutral workspace, read at call time
     * @param navigations the answering navigations of the languages, in board order, asked with (file, projectKey) at each call
     */
    public SearchSymbolsTool(Supplier<? extends org.jawata.spi.lang.LoadedWorkspace> workspace,
            java.util.function.BiFunction<String, String, List<org.jawata.spi.lang.SymbolNavigation>> navigations) {
        super(workspace);
        this.navigations = navigations;
    }

    @Override
    public java.util.Set<String> languages() {
        java.util.Set<String> languages = new java.util.LinkedHashSet<>();
        for (org.jawata.spi.lang.SymbolNavigation navigation : navigations.apply(null, null)) {
            languages.add(navigation.language());
        }
        return languages;
    }

    @Override
    public boolean routedThroughProviders() {
        return true;
    }

    @Override
    public String getName() {
        return "search_symbols";
    }

    @Override
    public String getDescription() {
        return """
            Search for types, methods, fields by name pattern.
            Supports glob patterns: * (any chars), ? (single char)

            USAGE: search_symbols(query="*Service", kind="Class")
            OUTPUT: List of matching symbols with locations

            EXAMPLES:
            - search_symbols(query="Order*") - classes starting with Order
            - search_symbols(query="*Repository", kind="Interface")
            - search_symbols(query="get*", kind="Method")

            PAGINATION: Use offset parameter for large result sets
            PROJECTION: fields=["name","filePath","line"] keeps only those keys per row

            IMPORTANT: Requires load_project to be called first.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Map.of(
            "query", Map.of(
                "type", "string",
                "description", "Search pattern - supports * and ? wildcards"
            ),
            "kind", Map.of(
                "type", "string",
                "description", "Filter by kind: Class, Interface, Enum, Method, Field"
            ),
            "maxResults", Map.of(
                "type", "integer",
                "description", "Max results to return (default 50)"
            ),
            "offset", Map.of(
                "type", "integer",
                "description", "Skip first N results for pagination"
            ),
            "fields", org.jawata.mcp.tools.shared.FieldsProjection.schemaProperty("results")
        ));
        schema.put("required", List.of("query"));
        return withProjectKey(schema);
    }

    @Override
    protected ToolResponse executeWithWorkspace(org.jawata.spi.lang.LoadedWorkspace workspace, JsonNode arguments) {
        String query = getStringParam(arguments, "query");
        if (query == null || query.isBlank()) {
            return ToolResponse.invalidParameter("query", "Required parameter missing");
        }

        String kind = getStringParam(arguments, "kind");
        int maxResults = getIntParam(arguments, "maxResults", 50);
        int offset = getIntParam(arguments, "offset", 0);

        // Sprint 23 (C13 decision B): per-row projection, validated up front.
        List<String> fields;
        try {
            fields = org.jawata.mcp.tools.shared.FieldsProjection.parse(arguments);
        } catch (IllegalArgumentException e) {
            return ToolResponse.invalidParameter("fields", e.getMessage());
        }

        // Validate and cap values
        maxResults = Math.min(Math.max(maxResults, 1), 1000);
        offset = Math.max(offset, 0);

        try {
            // Each navigation answers its own rows, in its own search order; the rows of all of them join in board order.
            String rawProjectKey = getStringParam(arguments, "projectKey");
            final String projectKey = rawProjectKey != null && !rawProjectKey.isBlank() ? rawProjectKey : null;
            int window = offset + maxResults + 10;
            List<org.jawata.spi.lang.SymbolNavigation> answering = navigations.apply(null, projectKey);
            boolean several = answering.size() > 1;
            List<Map<String, Object>> results = new ArrayList<>();
            org.jawata.spi.lang.NavigationRefused firstRefused = null;
            int answeredCount = 0;
            for (org.jawata.spi.lang.SymbolNavigation navigation : answering) {
                List<Map<String, Object>> rows = new ArrayList<>();
                try {
                    for (org.jawata.spi.lang.SymbolNavigation.SymbolHit hit
                            : navigation.search(new org.jawata.spi.lang.SymbolNavigation.SymbolQuery(query, kind, window, projectKey))) {
                        rows.add(rowOf(hit));
                    }
                } catch (org.jawata.spi.lang.NavigationRefused refused) {
                    if (firstRefused == null) {
                        firstRefused = refused;
                    }
                    continue;
                }
                answeredCount++;
                for (Map<String, Object> row : dedupeBySymbolIdentity(rows)) {
                    if (several) {
                        Map<String, Object> stamped = new LinkedHashMap<>();
                        stamped.put("language", navigation.language());
                        stamped.putAll(row);
                        results.add(stamped);
                    } else {
                        results.add(row);
                    }
                }
            }

            if (firstRefused != null && answeredCount == 0) {
                return NavigationAnswers.toResponse(firstRefused);
            }

            // v2.8.1 (dogfood 2026-07-11): project-source results rank before
            // binary-classpath results — a Class search for "*Tool" on jawata-mcp
            // itself listed JavacTool/JShellTool above the project's own classes.
            // List.sort is stable: JDT relevance order survives within partitions.
            results.sort(java.util.Comparator.comparingInt(r ->
                Boolean.TRUE.equals(r.get("binary")) ? 1 : 0));

            int total = results.size();
            List<Map<String, Object>> page = offset >= total
                ? List.of()
                : results.subList(offset, Math.min(offset + maxResults, total));

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("query", query);
            if (kind != null) data.put("kind", kind);
            data.put("results", org.jawata.mcp.tools.shared.FieldsProjection.project(page, fields));
            // mcp#20: WHICH line. This tool reports the offset of the NAME TOKEN the search
            // engine matched; inspect(kind=document_symbols) reports JDT's declaration range,
            // which begins at the doc comment and is therefore higher up the file by however
            // long the javadoc is. Both were correct and both shipped under `line`, so a reader
            // reconciling the two had no way to know they answer different questions. The
            // degradation stamp's first rule, applied to a coordinate: a value is never bare.
            data.put("lineAnchor", "name");
            data.put("pagination", Map.of(
                "offset", offset,
                "returned", page.size(),
                "hasMore", offset + page.size() < total
            ));

            return ToolResponse.success(data, ResponseMeta.builder()
                .returnedCount(page.size())
                .truncated(page.size() == maxResults)
                .steering(searchSteering(query, page, total,
                    address -> resolvesAnywhere(address, projectKey)))
                .suggestedNextTools(List.of(
                    "get_at_position(kind=symbol) at a result location for detailed info",
                    "inspect(kind=type_members) for type results",
                    "find_references to see all usages"
                ))
                .build());

        } catch (Exception e) {
            log.error("Error searching symbols: {}", e.getMessage(), e);
            return ToolResponse.internalError(e);
        }
    }

    /**
     * The whole steering line for one search — the three things a page can be.
     *
     * <p>It was two: empty, or found. mcp#25 is the third, and it hid between them. A bare-name
     * query falls back to a substring retry, which matches JDK and dependency types by the
     * dozen — so a workspace containing nothing of that name answers with a full, plausible
     * page and the D11 redirect never fires. Measured in the v3.9.0 dogfood:
     * {@code query="Order"} returned <b>32</b> rows, every one a classpath binary
     * ({@code ByteOrder}, {@code SortOrder}, …), while the truly-empty query on the same run
     * correctly redirected. <b>The successful-looking answer was the misleading one.</b></p>
     *
     * <p>The redirect is APPENDED rather than substituted, because both facts are true at once
     * and nothing here can tell which the caller wanted: a JDK type IS the address it teaches,
     * AND this workspace holds no source of that name. Intent is not on the wire, so the line
     * states what it saw and lets the reader take the half that applies.</p>
     *
     * <p>NON-EMPTY is required before the all-binary test, and that is not defensive:
     * {@code allMatch} is vacuously TRUE on an empty page, which would append the redirect to
     * the D11 line that already carries it and say the same thing twice.</p>
     */
    static String searchSteering(String query, List<Map<String, Object>> page, int total,
                                 java.util.function.Predicate<String> resolver) {
        String found = total == 0
            ? emptyResultSteering(query)
            : teachTheAddress(query, page, resolver);
        if (!onlyClasspathBinaries(page)) {
            return found;
        }
        String elsewhere = org.jawata.mcp.models.WorkspaceIdentity.elsewhereHint();
        if (elsewhere == null) {
            return found;
        }
        String binaryOnly = "Every match for '" + query + "' is a CLASSPATH BINARY — this"
            + " workspace declares no source of that name. " + elsewhere;
        return found == null || found.isBlank() ? binaryOnly : found + " " + binaryOnly;
    }

    /**
     * Every row on the page came from a jar, jmod or the JDK image — nothing from source.
     *
     * <p>Empty is excluded deliberately; see {@link #searchSteering}. The flag itself is set in
     * {@code createSymbolInfo}, so this reads a fact the row already publishes rather than
     * re-deriving one.</p>
     */
    private static boolean onlyClasspathBinaries(List<Map<String, Object>> page) {
        return !page.isEmpty()
            && page.stream().allMatch(row -> Boolean.TRUE.equals(row.get("binary")));
    }

    /**
     * Sprint 28a (D11) — an empty result from one of several jawata servers must say
     * WHERE it looked. Without this, "results: []" from the wrong workspace reads as
     * "the symbol does not exist" — the agent's next move should be the OTHER
     * workspace's server, and the steering line is where that redirect lives.
     */
    public static String emptyResultSteering(String query) {
        String elsewhere = org.jawata.mcp.models.WorkspaceIdentity.elsewhereHint();
        if (elsewhere == null) {
            return null;
        }
        return "No match for '" + query + "' HERE. " + elsewhere;
    }

    /**
     * Sprint 24 (D3) — <b>a search teaches its own address</b>. When the caller
     * named an exact symbol and we found it, tell them how to go STRAIGHT there
     * next time: the FQN is the stable memory key, and a found symbol should
     * become remembered knowledge instead of a search repeated every session.
     *
     * <p>Only on an EXACT-name hit (no wildcards in the query, a row whose name
     * IS the query) — a wildcard sweep has no single address to teach. Returns
     * null otherwise, which leaves the central steering in place.</p>
     */
    public static String teachTheAddress(String query, List<Map<String, Object>> page) {
        return teachTheAddress(query, page, address -> true);
    }

    /**
     * @param resolvable proves the address actually resolves before we hand it over. We do
     *                   not teach a key we have not tried in the lock: an anonymous class's
     *                   member ({@code Outer$1#add}) has a perfectly good qualified name and
     *                   no way to address it, and teaching it would send the agent straight
     *                   into a "SYMBOL_RELOCATED — it appears to have moved" about a symbol
     *                   that never moved. Silence is the honest answer when there is no key.
     */
    public static String teachTheAddress(String query, List<Map<String, Object>> page,
                                         java.util.function.Predicate<String> resolvable) {
        if (query.indexOf('*') >= 0 || query.indexOf('?') >= 0) {
            return null;
        }
        for (Map<String, Object> row : page) {
            if (!query.equals(row.get("name"))) {
                continue;
            }
            String address = addressOf(row);
            // Better to teach NOTHING than an address that opens nothing — but an exact hit
            // we cannot address (a member of an anonymous class, say) must not silence the
            // NEXT exact hit, which may be the very one the caller was looking for.
            if (address == null || !resolvable.test(address)) {
                continue;
            }
            return "Address this directly next time: symbol=\"" + address + "\" — the name is "
                + "the stable key (it survives file moves; a position does not), and every "
                + "reading tool and whole-symbol refactoring (rename_symbol, extract, "
                + "find_references, get_call_hierarchy, …) accepts it. Or feed this row's "
                + "line/column straight to a refactoring tool — both are ZERO-BASED, no "
                + "arithmetic. Remember it instead of searching again.";
        }
        return null;
    }

    /**
     * Does this address resolve through the very path we are about to tell the agent to use? True when any navigation's
     * definition answers it; a navigation that throws counts as not resolving.
     */
    private boolean resolvesAnywhere(String address, String projectKey) {
        for (org.jawata.spi.lang.SymbolNavigation navigation : navigations.apply(null, projectKey)) {
            try {
                if (navigation.definition(address, projectKey).isPresent()) {
                    return true;
                }
            } catch (RuntimeException e) {
                log.debug("teach-line check: '{}' does not resolve: {}", address, e.getMessage());
            }
        }
        return false;
    }

    /** The row of one typed hit. */
    private static Map<String, Object> rowOf(org.jawata.spi.lang.SymbolNavigation.SymbolHit hit) {
        Map<String, Object> row = new LinkedHashMap<>();
        putIfPresent(row, "name", hit.name());
        putIfPresent(row, "kind", hit.kind());
        putIfPresent(row, "filePath", hit.filePath());
        putIfPresent(row, "binary", hit.binary());
        putIfPresent(row, "line", hit.line());
        putIfPresent(row, "column", hit.column());
        putIfPresent(row, "qualifiedName", hit.qualifiedName());
        putIfPresent(row, "package", hit.packageName());
        putIfPresent(row, "signature", hit.signature());
        putIfPresent(row, "type", hit.type());
        putIfPresent(row, "containingType", hit.containingType());
        putIfPresent(row, "containingTypeQualified", hit.containingTypeQualified());
        return row;
    }

    private static void putIfPresent(Map<String, Object> row, String key, Object value) {
        if (value != null) {
            row.put(key, value);
        }
    }

    /**
     * The name an agent can actually address this row by — or null if there is none.
     *
     * <p>For a member this MUST be the declaring type's FULLY QUALIFIED name.
     * {@code containingType} carries the SIMPLE name (it is for display), and building the
     * key from it taught {@code symbol="Calculator#add"} — which resolves to nothing, and
     * whose first use came back as a misleading "it appears to have moved". A tool that
     * hands an agent a key must hand it one that opens the door: this codebase's own rule,
     * recorded after the last time it was broken, and broken again here until the Sprint-24
     * audit. See KeyTeachingAndLandmarksTest#theTaughtMemberAddressResolves.</p>
     */
    private static String addressOf(Map<String, Object> row) {
        Object qualified = row.get("qualifiedName");
        if (qualified != null) {
            return String.valueOf(qualified);
        }
        Object declaringType = row.get("containingTypeQualified");
        return declaringType != null ? declaringType + "#" + row.get("name") : null;
    }

    /**
     * v1.7.1 (bug #2): collapse cache-path duplicates. Groups results by
     * {@code (kind, qualifiedName)} (or {@code (kind, containingType#name)}
     * for methods/fields, which have no FQN). Within each group:
     * <ul>
     *   <li>If at least one entry has both {@code line} and {@code column} →
     *       keep only the coordinate-bearing entries; drop binary-classpath
     *       hits that lack source coordinates.</li>
     *   <li>If no entry has coordinates → keep one degraded entry; agents
     *       still get a hit without duplication.</li>
     * </ul>
     */
    static List<Map<String, Object>> dedupeBySymbolIdentity(List<Map<String, Object>> results) {
        Map<String, List<Map<String, Object>>> groups = new java.util.LinkedHashMap<>();
        for (Map<String, Object> r : results) {
            String key = identityKey(r);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        List<Map<String, Object>> deduped = new ArrayList<>(results.size());
        for (List<Map<String, Object>> group : groups.values()) {
            if (group.size() == 1) {
                deduped.add(group.get(0));
                continue;
            }
            boolean anyWithCoords = false;
            for (Map<String, Object> r : group) {
                if (hasCoordinates(r)) {
                    anyWithCoords = true;
                    break;
                }
            }
            if (anyWithCoords) {
                // v2.8.1: the source-scope-first fetch can deliver the same
                // source hit twice (source pass + full-scope top-up) — keep
                // distinct coordinate-bearing entries only.
                List<Map<String, Object>> kept = new ArrayList<>();
                for (Map<String, Object> r : group) {
                    if (hasCoordinates(r) && !kept.contains(r)) {
                        kept.add(r);
                    }
                }
                deduped.addAll(kept);
            } else {
                // No coordinate-bearing entry — keep one degraded representative.
                deduped.add(group.get(0));
            }
        }
        return deduped;
    }

    static boolean hasCoordinates(Map<String, Object> r) {
        return r.containsKey("line") && r.containsKey("column");
    }

    private static String identityKey(Map<String, Object> r) {
        String kind = String.valueOf(r.get("kind"));
        Object qn = r.get("qualifiedName");
        if (qn != null) return kind + "::" + qn;
        Object containing = r.get("containingType");
        Object name = r.get("name");
        if (containing != null && name != null) return kind + "::" + containing + "#" + name;
        // Last resort — same name, same file is "same symbol". For unidentifiable
        // entries this prevents false-positive merging across different files.
        Object fp = r.get("filePath");
        return kind + "::" + name + "@" + fp;
    }

}
