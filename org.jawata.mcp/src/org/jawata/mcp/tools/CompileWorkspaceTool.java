package org.jawata.mcp.tools;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.Diagnostic;
import org.jawata.spi.lang.LoadedWorkspace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Sprint 12 (v1.6.0) — {@code compile_workspace}: trigger an incremental
 * build over every loaded project in the workspace and return aggregated
 * problem markers.
 *
 * <p>Closes the {@code refactor → compile → fix} loop the agent previously
 * had to drive via per-file {@code get_diagnostics} (incomplete: misses
 * cascading errors in untouched files and project-level errors like broken
 * {@code Require-Bundle} or unresolved Tycho deps) or shelling out to
 * Maven / Gradle (slow, suffers classpath drift between IDE and CLI).</p>
 *
 * <p>Reads the rows of the language's {@link BuildVerdict} after the build —
 * the one place the host's problem markers are read (Sprint 28k E10b) — not
 * AST reconcile. The incremental builder writes project-level problems — Java
 * compiler errors, classpath errors, manifest errors — that AST reconcile alone
 * misses.</p>
 */
public class CompileWorkspaceTool extends WorkspaceTool<LoadedWorkspace> {

    /** This tool only searches or reads (28i finding 15): its answer names what it searched. */
    @Override
    public boolean stampsWhatItSearched(com.fasterxml.jackson.databind.JsonNode arguments) {
        return true;
    }

    private static final Logger log = LoggerFactory.getLogger(CompileWorkspaceTool.class);

    /** The host's reconciler, which refreshes and builds; read at call time (28k E6). */
    private final Supplier<Reconciler> reconciler;

    /** The language's compile check, read at call time: the one place the problem and task rows come from (28k E10b). */
    private final Supplier<BuildVerdict> verdict;

    /** The languages whose compile check is bound, read at call time (35a M4). */
    private final Supplier<List<String>> languages;

    /**
     * @param workspace  the language's loaded workspace
     * @param verdict    the language's compile check
     * @param reconciler the host's way to refresh and build
     */
    public CompileWorkspaceTool(Supplier<? extends LoadedWorkspace> workspace, Supplier<BuildVerdict> verdict,
            Supplier<Reconciler> reconciler) {
        this(workspace, verdict, reconciler, () -> List.of("java"));
    }

    /**
     * @param workspace  the language's loaded workspace
     * @param verdict    the language's compile check
     * @param reconciler the host's way to refresh and build
     * @param languages  the names of the bound languages whose compile check is bound, read at each call (35a M4)
     */
    public CompileWorkspaceTool(Supplier<? extends LoadedWorkspace> workspace, Supplier<BuildVerdict> verdict,
            Supplier<Reconciler> reconciler, Supplier<List<String>> languages) {
        super(workspace);
        this.verdict = verdict;
        this.reconciler = reconciler;
        this.languages = languages;
    }

    @Override
    public String getName() {
        return "compile_workspace";
    }

    /** The languages come from the providers whose compile check is bound, read at each call (35a M4, spec D2), not a fixed name. */
    @Override
    public java.util.Set<String> languages() {
        return new java.util.LinkedHashSet<>(languages.get());
    }

    /** The languages come from the providers, so a call where none has a compile check is refused as not applicable, not run. */
    @Override
    public boolean routedThroughProviders() {
        return true;
    }

    /**
     * A GATE: this tool's answer is evidence a claim was verified (S9a M1).
     *
     * <p>Declared here rather than held as a name in {@code learn/}, which is where it
     * lived in three byte-identical sets at once. See {@link Tool#isGate()}.</p>
     */
    @Override
    public boolean isGate() {
        return true;
    }

    @Override
    public String getDescription() {
        return """
            Build all loaded projects (or projectKey) and return compiler and project-level problems. Errors are a
            normal result. Use clean=true after a signature-shape change.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("minSeverity", Map.of(
            "type", "string",
            "enum", List.of("ERROR", "WARNING"),
            "description", "Default ERROR."));
        properties.put("includeTaskMarkers", Map.of(
            "type", "boolean",
            "description", "Include TODO/FIXME."));
        properties.put("clean", Map.of(
            "type", "boolean",
            "description", "Clean build first (default false)."));
        properties.put("scope", Map.of(
            "type", "string",
            "enum", List.of("main", "test", "both"),
            "description", "Main or test sources (default both)."));
        properties.put("summary", Map.of(
            "type", "boolean",
            "description", "Counts only."));
        properties.put("limit", Map.of(
            "type", "integer",
            "description", "Max diagnostics (default 100); counts are always full."));
        properties.put("offset", Map.of(
            "type", "integer",
            "description", "Skip N."));
        schema.put("properties", properties);
        return withProjectKey(schema);
    }

    /** v2.7.1: default page size — mirrors find_quality_issue's v2.6.1 cap. */
    private static final int DEFAULT_DIAGNOSTICS_LIMIT = 100;

    private static final Set<String> VALID_SCOPES = Set.of("main", "test", "both");

    @Override
    protected ToolResponse executeWithWorkspace(LoadedWorkspace service, JsonNode arguments) {
        String minSeverityRaw = getStringParam(arguments, "minSeverity", "ERROR");
        boolean includeTaskMarkers = getBooleanParam(arguments, "includeTaskMarkers", false);
        boolean cleanFirst = getBooleanParam(arguments, "clean", false);
        String scope = getStringParam(arguments, "scope", "both");

        if (!VALID_SCOPES.contains(scope)) {
            return ToolResponse.invalidParameter("scope",
                "Must be 'main', 'test', or 'both'; got '" + scope + "'");
        }

        Diagnostic.Severity minSeverity;
        switch (minSeverityRaw.toUpperCase()) {
            case "ERROR" -> minSeverity = Diagnostic.Severity.ERROR;
            case "WARNING" -> minSeverity = Diagnostic.Severity.WARNING;
            default -> {
                return ToolResponse.invalidParameter("minSeverity",
                    "Must be 'ERROR' or 'WARNING'; got '" + minSeverityRaw + "'");
            }
        }

        // WorkspaceTool already validated `projectKey` if present (the dropped-versus-typo answers are its own) and narrowed the
        // workspace to that one project, so the projects it lists are the ones to build.
        Collection<LoadedWorkspace.ProjectInfo> projects = service.projects();

        try {
            int errorCount = 0;
            int warningCount = 0;
            List<Map<String, Object>> diagnostics = new ArrayList<>();
            Map<String, Integer> errorsByFile = new java.util.TreeMap<>();
            // Sprint 28k (E6, C1 architect F1): ONE rebuild over the selected projects; only what the host's
            // reconciler answers as built is counted, and every other selected project is named below.
            List<String> names = projects.stream().map(LoadedWorkspace.ProjectInfo::buildName).toList();
            Set<String> built;
            try {
                built = reconciler.get().rebuild(new BuildScope(names),
                    cleanFirst ? BuildKind.CLEAN_FULL : BuildKind.FULL, new NullProgressMonitor());
            } catch (Exception e) {
                log.warn("Build failed: {}", e.getMessage(), e);
                built = Set.of();
            }
            int compiled = built.size();
            List<Map<String, Object>> notBuilt = new ArrayList<>();
            // Sprint 28k (E10b): the compile check exists once — the problem and task rows come from the language's verdict,
            // read here after the build, instead of this tool sweeping the host's markers itself.
            BuildVerdict language = verdict.get();
            BuildScope selected = new BuildScope(names);
            Map<String, List<Diagnostic>> problemRows = byProject(language.diagnostics(selected, new NullProgressMonitor()));
            Map<String, List<Diagnostic>> taskRows = includeTaskMarkers
                ? byProject(language.tasks(selected, new NullProgressMonitor())) : Map.of();

            for (LoadedWorkspace.ProjectInfo loaded : projects) {
                String buildName = loaded.buildName();
                if (!built.contains(buildName)) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("project", loaded.key());
                    row.put("problem", "the host's reconciler did not build it (its build failed, or the host does not hold it)");
                    row.put("remedy", "read the server log for the build failure, then refresh_workspace");
                    notBuilt.add(row);
                }
                // Pick up any filesystem changes the agent / user made
                // since the project was loaded — without this, an
                // incremental build won't see new or edited source files
                // (Eclipse-linked folders need an explicit refreshLocal
                // to repopulate the resource tree). We use FULL_BUILD
                // because INCREMENTAL_BUILD's delta tracking lags fresh
                // refreshLocal additions in Tycho-test-style headless
                // Equinox runtimes — and a full build over a workspace
                // already loaded into memory is fast enough that the
                // simpler / more reliable mode wins.
                //
                // Sprint 14 (bugs.md #8): when clean=true, CLEAN_BUILD
                // precedes FULL_BUILD so JDT discards its incremental
                // compile cache. Required when a record's canonical
                // constructor shape changes (or any other signature edit
                // that the incremental builder would skip recompiling
                // consumers for).
                // Sprint 28k (E6): the host refreshed and built above — headless as described here,
                // Eclipse through its own build.
                //
                // Continue collecting markers whatever was built — partial results are still useful.

                for (Diagnostic row : problemRows.getOrDefault(buildName, List.of())) {
                    if (row.severity().compareTo(minSeverity) < 0) continue;
                    if (!inScope(row.scope(), scope)) continue;
                    diagnostics.add(describe(row, loaded, service));
                    if (row.severity() == Diagnostic.Severity.ERROR) {
                        errorCount++;
                        // 28h-bugfixes H27 (b), (f): each file's errors by its absolute path, over every row and not only the page, so a
                        // hire's check counts only the files it claimed and a commit names the files that do not compile
                        if (row.filePath() != null) {
                            errorsByFile.merge(java.nio.file.Path.of(row.filePath()).toAbsolutePath().normalize().toString().replace('\\', '/'),
                                1, Integer::sum);
                        }
                    } else if (row.severity() == Diagnostic.Severity.WARNING) warningCount++;
                }

                for (Diagnostic task : taskRows.getOrDefault(buildName, List.of())) {
                    if (!inScope(task.scope(), scope)) continue;
                    diagnostics.add(describe(task, loaded, service));
                }
            }

            // v2.7.1 (dogfood 2026-07-10): a classpath-broken workspace produced
            // 17,383 diagnostics in one 4.25 MB response — unconsumable for any
            // MCP client. Bound the array the same way find_quality_issue was
            // bounded in v2.6.1: summary → counts only; otherwise page with
            // limit/offset. The counts always reflect the FULL set.
            int total = diagnostics.size();
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("operation", "compile_workspace");
            data.put("projectsCompiled", compiled);
            // jawata-mcp#4 (Sprint 27a Stage 8): an UNBUILDABLE project may
            // contribute zero compile markers because the builder refused to
            // run — a green gate that never looked. Say so loudly and count
            // each such project as an error, so 0/0 always means "compiled
            // clean" and never "could not compile".
            List<LoadedWorkspace.ProblemInfo> unbuildable = service.problems();
            if (!unbuildable.isEmpty() || !notBuilt.isEmpty()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                for (var p : unbuildable) {
                    rows.add(p.describe());
                }
                rows.addAll(notBuilt);
                data.put("couldNotCompile", rows);
                data.put("couldNotCompileWarning", "The project(s) above CANNOT be"
                    + " built — their compile results here are vacuous, not clean."
                    + " Fix each per its remedy, then refresh_workspace.");
                errorCount += unbuildable.size() + notBuilt.size();
            }
            data.put("errorCount", errorCount);
            data.put("warningCount", warningCount);
            if (!errorsByFile.isEmpty()) {
                data.put("errorsByFile", errorsByFile);
            }

            if (getBooleanParam(arguments, "summary", false)) {
                Map<String, Integer> byProject = new LinkedHashMap<>();
                for (Map<String, Object> d : diagnostics) {
                    byProject.merge(String.valueOf(d.get("sourceProject")), 1, Integer::sum);
                }
                data.put("summary", true);
                data.put("count", total);
                data.put("byProject", byProject);
                return ToolResponse.success(data, ResponseMeta.builder()
                    .totalCount(total)
                    .returnedCount(0)
                    .build());
            }

            int offset = Math.max(0, getIntParam(arguments, "offset", 0));
            int limit = getIntParam(arguments, "limit", DEFAULT_DIAGNOSTICS_LIMIT);
            if (limit <= 0) {
                limit = DEFAULT_DIAGNOSTICS_LIMIT;
            }
            int from = Math.min(offset, total);
            int to = Math.min(from + limit, total);
            List<Map<String, Object>> page = new ArrayList<>(diagnostics.subList(from, to));
            boolean truncated = to < total || from > 0;
            data.put("count", total);
            data.put("offset", offset);
            data.put("limit", limit);
            data.put("returnedCount", page.size());
            data.put("truncated", truncated);
            data.put("diagnostics", page);
            if (truncated) {
                data.put("hint", "showing diagnostics " + from + "–" + to + " of " + total
                    + " — use summary:true for counts only, or offset/limit to page");
            }

            return ToolResponse.success(data, ResponseMeta.builder()
                .totalCount(total)
                .returnedCount(page.size())
                .build());
        } catch (Exception e) {
            log.warn("compile_workspace threw unexpectedly: {}", e.getMessage(), e);
            return ToolResponse.internalError(e);
        }
    }

    /**
     * jawata-mcp#9, fixed for real (Sprint 28 Stage 3): main-vs-test comes
     * from the MODEL — the {@code test} attribute the importer records on
     * every source entry — read through
     * {@link org.jawata.core.project.SourceRootClassifier}. No path
     * convention, no name pattern.
     *
     * <p>What stood here before, and why it could not work: a
     * {@code src/main}/{@code src/test} path match (says nothing about flat
     * PDE-bundle layouts), a {@code projectName.endsWith(".tests")} check that
     * was UNREACHABLE live — loaded projects are named
     * {@code jawata-<dir>-<session>}, never by bundle name, so the branch had
     * a green unit test feeding it hand-written names and never fired in any
     * real workspace — and a {@code .java} catch-all that then swept every
     * flat-layout file into MAIN. Result: {@code scope=main} returned
     * jawata's own test bundles and {@code scope=test} returned nothing.</p>
     *
     * <p>Cross-cutting resources (under no source root) stay visible in both
     * scopes — except in a project whose every source root is test code,
     * which IS the test half, manifests included (the pinned C8-F4 semantics,
     * now derived from the model instead of a name).</p>
     */
    private static boolean inScope(Diagnostic.TestScope where, String scope) {
        if ("both".equals(scope)) return true;
        return switch (where) {
            case CROSS_CUTTING -> true;
            case TEST -> "test".equals(scope);
            case MAIN -> "main".equals(scope);
        };
    }

    /** The rows grouped by the project they are in, in order; a row naming no project is kept under "null" so it is not lost. */
    static Map<String, List<Diagnostic>> byProject(List<Diagnostic> rows) {
        Map<String, List<Diagnostic>> grouped = new LinkedHashMap<>();
        for (Diagnostic row : rows) {
            grouped.computeIfAbsent(String.valueOf(row.project()), k -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    static Map<String, Object> describe(Diagnostic row, LoadedWorkspace.ProjectInfo loaded, LoadedWorkspace service) {
        Map<String, Object> entry = new LinkedHashMap<>();
        if (row.filePath() != null) {
            entry.put("filePath", service.display(java.nio.file.Path.of(row.filePath())));
        }
        if (row.line() > 0) entry.put("line", row.line() - 1); // markers are 1-based; tools are 0-based
        if (row.detail().charStart() >= 0) entry.put("charStart", row.detail().charStart());
        if (row.detail().charEnd() >= 0) entry.put("charEnd", row.detail().charEnd());
        entry.put("severity", row.severity().name());
        entry.put("message", row.message());
        entry.put("sourceProject", loaded.key());
        return entry;
    }
}
