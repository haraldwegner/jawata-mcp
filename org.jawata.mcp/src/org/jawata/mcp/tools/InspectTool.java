package org.jawata.mcp.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.jawata.core.IJdtService;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Sprint 16b/A (v1.1.1) — parametric front door over the nine read-only
 * structural-inspection {@code get_*} tools. Flat schema + per-kind docs; the
 * narrow delegates self-validate. No discriminator collision in this family.
 *
 * <p>Replaces {@code get_type_hierarchy} / {@code get_document_symbols} /
 * {@code get_type_members} / {@code get_classpath_info} /
 * {@code get_project_structure} / {@code get_type_usage_summary} /
 * {@code get_complexity_metrics} / {@code get_dependency_graph} /
 * {@code get_di_registrations}.</p>
 */
public class InspectTool extends AbstractTool {

    /** This tool only searches or reads (28i finding 15): its answer names what it searched. */
    @Override
    public boolean stampsWhatItSearched(com.fasterxml.jackson.databind.JsonNode arguments) {
        return true;
    }

    private static final List<String> KINDS = List.of(
        "type_hierarchy", "document_symbols", "type_members", "classpath",
        "project_structure", "type_usage", "complexity", "dependency_graph",
        "di_registrations", "source", "landmarks", "suite_policy", "impacted_tests");

    /**
     * Sprint 28g S10-9 — the impacted-test selection, supplied by the application once
     * {@code run_tests} exists. A hook and not a constructor argument because this door is built
     * from a JDT supplier alone in thirteen places, and because the selection belongs to
     * {@code run_tests}: this door only reads it. Null until wired, and then the kind says so.
     */
    private volatile java.util.function.Function<JsonNode, ToolResponse> impactedTests;

    /** Wire the selection this door reads; called once by the application. */
    public void setImpactedTests(java.util.function.Function<JsonNode, ToolResponse> selection) {
        this.impactedTests = selection;
    }

    private final GetTypeHierarchyTool typeHierarchy;
    private final GetDocumentSymbolsTool documentSymbols;
    private final GetTypeMembersTool typeMembers;
    private final GetClasspathInfoTool classpath;
    private final GetProjectStructureTool projectStructure;
    private final GetTypeUsageSummaryTool typeUsage;
    private final GetComplexityMetricsTool complexity;
    private final GetDependencyGraphTool dependencyGraph;
    private final GetDiRegistrationsTool diRegistrations;

    public InspectTool(Supplier<IJdtService> serviceSupplier) {
        super(serviceSupplier);
        this.typeHierarchy = new GetTypeHierarchyTool(serviceSupplier);
        this.documentSymbols = new GetDocumentSymbolsTool(serviceSupplier);
        this.typeMembers = new GetTypeMembersTool(serviceSupplier);
        this.classpath = new GetClasspathInfoTool(serviceSupplier);
        this.projectStructure = new GetProjectStructureTool(serviceSupplier);
        this.typeUsage = new GetTypeUsageSummaryTool(serviceSupplier);
        this.complexity = new GetComplexityMetricsTool(serviceSupplier);
        this.dependencyGraph = new GetDependencyGraphTool(serviceSupplier);
        this.diRegistrations = new GetDiRegistrationsTool(serviceSupplier);
    }

    @Override
    public String getName() {
        return "inspect";
    }

    @Override
    public String getDescription() {
        return """
            Read-only structural inspection.

            USAGE: inspect(kind="<kind>", ...)
            - type_hierarchy, type_members, type_usage: typeName.
            - document_symbols, complexity: filePath.
            - classpath, project_structure, di_registrations: no params.
            - dependency_graph: scope, name.
            - landmarks: most-referenced types; limit (default 20). CHECK `ready`: false means
              still ranking (not empty) - ask again.
            - source: typeName. A workspace type answers with its members and their lines first; typeName
              "pkg.Type#member" gives that member's source; whole=true pages the whole type (maxChars/offset).
              JDK and jar types are paged.
            - suite_policy: accepted test aborts from build/expected-aborts.<os>.
            - impacted_tests: tests a change reaches; symbols[] or diff/range, forScope. Needs coverage
              recorded with attribution=true.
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
        kind.put("description", "What to inspect.");
        properties.put("kind", kind);

        properties.put("typeName", Map.of("type", "string", "description", "Type name."));
        properties.put("filePath", Map.of("type", "string", "description", "Source file."));
        properties.put("scope", Map.of("type", "string", "description", "dependency_graph: e.g. package or class."));
        properties.put("name", Map.of("type", "string", "description", "dependency_graph: entity name."));
        properties.put("limit", Map.of("type", "integer", "description", "landmarks: default 20."));
        properties.put("maxChars", Map.of("type", "integer", "description",
            "source: page size (default " + org.jawata.mcp.tools.shared.LibrarySource.DEFAULT_MAX_CHARS + ")."));
        properties.put("offset", Map.of("type", "integer", "description", "source: character offset of the page."));
        properties.put("whole", Map.of("type", "boolean", "description", "source: true reads the whole type, not its member list."));
        properties.put("symbols", Map.of("type", "array", "items", Map.of("type", "string"),
            "description", "impacted_tests: changed symbols (default: from git diff)."));
        properties.put("diff", Map.of("type", "string", "enum", List.of("worktree", "staged", "range"),
            "description", "impacted_tests: default worktree."));
        properties.put("range", Map.of("type", "string", "description", "diff=range: e.g. HEAD~1..HEAD."));
        properties.put("forScope", Map.of("type", "string", "description",
            "impacted_tests: whole-suite (default) or package:com.foo."));

        schema.put("properties", properties);
        schema.put("required", List.of("kind"));
        return withProjectKey(schema);
    }

    @Override
    protected ToolResponse executeWithService(IJdtService service, JsonNode arguments) {
        String kind = getStringParam(arguments, "kind");
        if (kind == null || kind.isBlank()) {
            return ToolResponse.invalidParameter("kind", "kind is required; one of " + KINDS);
        }
        return switch (kind) {
            case "type_hierarchy"    -> relocatingType(service, arguments,
                                            typeHierarchy.executeWithService(service, arguments));
            case "document_symbols"  -> documentSymbols.executeWithService(service, arguments);
            case "type_members"      -> relocatingType(service, arguments,
                                            typeMembers.executeWithService(service, arguments));
            case "classpath"         -> classpath.executeWithService(service, arguments);
            case "project_structure" -> projectStructure.executeWithService(service, arguments);
            case "type_usage"        -> relocatingType(service, arguments,
                                            typeUsage.executeWithService(service, arguments));
            case "complexity"        -> complexity.executeWithService(service, arguments);
            case "dependency_graph"  -> dependencyGraph.executeWithService(service, arguments);
            case "di_registrations"  -> diRegistrations.executeWithService(service, arguments);
            case "source"            -> libSource(service, arguments);
            case "landmarks"         -> landmarks(service, arguments);
            case "suite_policy"      -> suitePolicy(service, arguments);
            case "impacted_tests"    -> impactedTests(arguments);
            default -> ToolResponse.invalidParameter("kind",
                "Unknown kind '" + kind + "'. Allowed: " + KINDS);
        };
    }

    /**
     * Sprint 24 (D2) — a stale {@code typeName} on a type-kind inspection repairs itself.
     *
     * <p>The plan's Stage-2 wiring list named "inspect type kinds" among the sites that must
     * answer a moved-or-renamed name with the correction in the SAME response, not a dead-end
     * "Type not found". They were the one listed group left unwired in v2.13.0 — an agent
     * whose memory of a type was one move stale got a bare miss from exactly the tools D4's
     * landmarks steer it toward, and paid the second search D2 exists to eliminate. Sprint-24
     * audit (T2.4).</p>
     *
     * <p>Only upgrades a genuine not-found — any other outcome (a real hierarchy, a different
     * error) passes through untouched — and, like every relocate site, the correction is
     * reported, never acted on.</p>
     */
    private ToolResponse relocatingType(IJdtService service, JsonNode arguments, ToolResponse result) {
        if (result.isSuccess() || result.getError() == null
                || !"SYMBOL_NOT_FOUND".equals(result.getError().getCode())) {
            return result;
        }
        String typeName = getStringParam(arguments, "typeName");
        if (typeName == null || typeName.isBlank()) {
            return result;
        }
        ToolResponse relocated = org.jawata.mcp.tools.shared.ResolveOrRelocate.miss(
            service, typeName, "workspace");
        // Prefer the relocation ONLY when it actually found the type elsewhere; a plain
        // not-found from the relocator is no better than the one we already have.
        boolean isRelocation = relocated.getError() != null
            && org.jawata.mcp.tools.shared.ResolveOrRelocate.RELOCATED
                .equals(relocated.getError().getCode());
        return isRelocation ? relocated : result;
    }

    /**
     * Sprint 24 (D4) — the workspace's landmarks: the types everything else
     * leans on, most-referenced first. What a human knows from having worked
     * here; a fresh agent otherwise searches its way to them every session.
     */
    private ToolResponse landmarks(IJdtService service, JsonNode arguments) {
        int limit = getIntParam(arguments, "limit", 20);
        limit = Math.min(Math.max(limit, 1), 200);
        try {
            org.jawata.mcp.tools.shared.Landmarks.Ranking ranking =
                org.jawata.mcp.tools.shared.Landmarks.of(service, limit);
            List<Map<String, Object>> found = ranking.landmarks();
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("landmarks", found);
            data.put("count", found.size());
            data.put("ready", ranking.ready());
            if (!ranking.ready()) {
                // mcp#41: the ranking is O(source types) index searches and took ~7 minutes
                // on a 2,646-source workspace — past every client's timeout, so the call
                // never answered at all. It now answers immediately and says it is working.
                //
                // The counts are here because an unqualified "not ready" is unactionable: a
                // caller cannot tell a workspace that needs ten more seconds from one that
                // needs ten more minutes, and the ratio is the only thing that distinguishes
                // them.
                data.put("examined", ranking.examined());
                data.put("total", ranking.total());
                return ToolResponse.success(data,
                    org.jawata.mcp.models.ResponseMeta.builder()
                        .returnedCount(0)
                        .steering("Landmarks are being ranked (" + ranking.examined() + " of "
                            + ranking.total() + " source types). ONE ranking runs per"
                            + " workspace however many callers ask, so asking again costs"
                            + " nothing and joins it. Meanwhile search_symbols answers"
                            + " immediately.")
                        .build());
            }
            return ToolResponse.success(data, org.jawata.mcp.models.ResponseMeta.builder()
                .returnedCount(found.size())
                .steering("These are the workspace's load-bearing types. Address them by name "
                    + "(symbol=/typeName=) — no search needed.")
                .build());
        } catch (Exception e) {
            return ToolResponse.internalError(e);
        }
    }

    /**
     * Sprint 28g S10-9 — the impacted-test selection, read. Answers from the one selection
     * {@code run_tests} owns; when this resident never wired it the refusal says so rather than
     * answering with an empty list, which would read as "no test is impacted".
     */
    private ToolResponse impactedTests(JsonNode arguments) {
        java.util.function.Function<JsonNode, ToolResponse> selection = impactedTests;
        if (selection == null) {
            return ToolResponse.invalidParameter("kind",
                "impacted_tests is not available on this resident: the impacted-test selection was"
                    + " never wired to this door. This is NOT an answer that no test is impacted.");
        }
        return selection.apply(arguments);
    }

    /**
     * Sprint 28g D41 — the suite's accepted aborts as data. A READ, so it lives on this read-only
     * door: a hired Claude is refused {@code run_tests} outright in plan mode, and the policy must
     * be answerable by the seat that is asked about it.
     */
    private ToolResponse suitePolicy(IJdtService service, JsonNode arguments) {
        String projectKey = getStringParam(arguments, "projectKey");
        org.jawata.core.LoadedProject project;
        if (projectKey != null && !projectKey.isBlank()) {
            project = service.getProject(projectKey).orElse(null);
            if (project == null) {
                return ToolResponse.invalidParameter("projectKey",
                    "Unknown projectKey '" + projectKey + "'. Use project(action=list).");
            }
        } else {
            project = service.allProjects().stream().findFirst().orElseThrow();
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("projectKey", project.projectKey());
        data.putAll(org.jawata.mcp.coverage.SuitePolicy.read(project.projectRoot()));
        return ToolResponse.success(data);
    }

    /**
     * Sprint 23 (D8) — source by FQN, origin always declared.
     *
     * <p>28h-bugfixes 2e W8 (D13 item 4): a type's source is asked for to change or check one member of it, and whole types read
     * this way were paid for on every later turn. So a type of the workspace answers first with its members and their lines, as
     * {@code kind=type_members} lists them; named with one of its members ({@code pkg.Type#member}) it answers with that member's
     * source alone; and its whole source is paged only when the call says {@code whole=true}, or when it is so short that the list
     * would save nothing. A type of the JDK or of a jar is paged as before.</p>
     */
    private ToolResponse libSource(IJdtService service, JsonNode arguments) {
        String named = getStringParam(arguments, "typeName");
        if (named == null || named.isBlank()) {
            return ToolResponse.invalidParameter("typeName",
                "kind=source needs typeName (a fully-qualified type name).");
        }
        int hash = named.indexOf('#');
        String typeName = hash < 0 ? named : named.substring(0, hash);
        String member = hash < 0 ? "" : named.substring(hash + 1).replaceFirst("\\(.*$", "").strip();
        try {
            // mcp#23: the reply is PAGED. A whole JDK type can be ~100K
            // characters, which the clients refuse outright — a correct answer
            // nobody can receive. The default is transport-realistic and the
            // caller can page or widen it.
            int maxChars = getIntParam(arguments, "maxChars",
                org.jawata.mcp.tools.shared.LibrarySource.DEFAULT_MAX_CHARS);
            int offset = getIntParam(arguments, "offset", 0);
            boolean whole = arguments.path("whole").asBoolean(false);
            Map<String, Object> result = org.jawata.mcp.tools.shared.LibrarySource.sourceOf(service, typeName, maxChars, offset, whole);
            if (result == null) {
                return ToolResponse.symbolNotFound(
                    "Type '" + typeName + "' resolves in no loaded project.");
            }
            boolean ofTheWorkspace = "workspace-source".equals(result.get("origin"));
            if (!member.isEmpty() && ofTheWorkspace) {
                // the member is cut out of the whole source, which is asked for here and never leaves the engine
                Map<String, Object> all = org.jawata.mcp.tools.shared.LibrarySource.sourceOf(service, typeName, Integer.MAX_VALUE, 0, true);
                return memberAlone(service, typeName, member, maxChars, all);
            }
            if (!member.isEmpty()) {
                result.put("note", "One member is read alone only for a type of the workspace; this is the type's source, paged.");
            }
            if (Boolean.TRUE.equals(result.remove(org.jawata.mcp.tools.shared.LibrarySource.MEMBERS_FIRST))) {
                result.putAll(membersListed(service, typeName));
                result.put("hint", "These are the type's members with their lines (line and endLine, 0-based), not its source. One member:"
                    + " inspect(kind=source, typeName=\"" + typeName + "#<member>\"). Lines of the file: files(action=read, path, offset=<line>,"
                    + " limit=<endLine minus line plus 1>). The whole type: inspect(kind=source, typeName=…, whole=true).");
            }
            return ToolResponse.success(result,
                org.jawata.mcp.models.ResponseMeta.builder().build());
        } catch (Exception e) {
            return ToolResponse.internalError(e);
        }
    }

    /**
     * The lists {@code kind=type_members} answers for a type (methods, fields, nestedTypes), each member with its first and last line;
     * empty where that kind cannot answer for the type.
     */
    private Map<String, Object> membersListed(IJdtService service, String typeName) {
        ToolResponse listed = typeMembers.executeWithService(service,
            com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("typeName", typeName));
        Map<String, Object> lists = new LinkedHashMap<>();
        if (listed.isSuccess() && listed.getData() instanceof Map<?, ?> data) {
            for (String key : List.of("methods", "fields", "nestedTypes")) {
                if (data.get(key) != null) {
                    lists.put(key, data.get(key));
                }
            }
        }
        return lists;
    }

    /**
     * The answer for a workspace type named with one of its members: the whole lines of every member of that name (overloads together)
     * cut out of {@code all}, the type's whole source; or, where the type declares none of that name, a refusal naming what it declares.
     */
    private ToolResponse memberAlone(IJdtService service, String typeName, String member, int maxChars, Map<String, Object> all) {
        String source = String.valueOf(all.remove("source"));
        List.of("offset", "returnedChars", "truncated", "hint").forEach(all::remove);
        List<Map<?, ?>> declared = new java.util.ArrayList<>();
        for (Object list : membersListed(service, typeName).values()) {
            if (list instanceof List<?> entries) {
                entries.stream().filter(Map.class::isInstance).forEach(entry -> declared.add((Map<?, ?>) entry));
            }
        }
        List<Map<?, ?>> wanted = declared.stream()
            .filter(one -> member.equals(one.get("name")) && one.get("line") instanceof Integer && one.get("endLine") instanceof Integer).toList();
        if (wanted.isEmpty()) {
            return ToolResponse.symbolNotFound("Type '" + typeName + "' declares no member named '" + member + "'. It declares: "
                + String.join(", ", declared.stream().map(one -> String.valueOf(one.get("name"))).distinct().toList()));
        }
        List<String> lines = List.of(source.split("\n", -1));
        StringBuilder text = new StringBuilder();
        for (Map<?, ?> one : wanted) {
            int from = (Integer) one.get("line");
            int to = Math.min((Integer) one.get("endLine") + 1, lines.size());
            if (from < to) {
                text.append(text.length() == 0 ? "" : "\n\n").append(String.join("\n", lines.subList(from, to)));
            }
        }
        all.put("members", wanted);
        if (text.length() > maxChars) {
            all.put("truncated", true);
            all.put("hint", "This member is " + text.length() + " characters, longer than maxChars; read its lines with files(action=read,"
                + " path, offset=<line>, limit=<endLine minus line plus 1>), or raise maxChars.");
            text.setLength(maxChars);
        }
        all.put("returnedChars", text.length());
        all.put("source", text.toString());
        return ToolResponse.success(all, org.jawata.mcp.models.ResponseMeta.builder().build());
    }
}
