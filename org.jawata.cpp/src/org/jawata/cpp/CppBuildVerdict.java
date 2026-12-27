package org.jawata.cpp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.Diagnostic;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The C++ build verdict: the one compile check of the language, answered by clangd's diagnostics of the loaded projects. Each
 * project keeps one checker (its CppBuild over its session, its include graph and its units) for as long as its session lives.
 */
final class CppBuildVerdict implements BuildVerdict {

    private static final Duration ANSWER = Duration.ofSeconds(60);

    private final CppWorkspace workspace;
    private final Map<String, Holder> holders = new HashMap<>();
    private final Map<String, Set<Path>> remembered = new HashMap<>();

    CppBuildVerdict(CppWorkspace workspace) {
        this.workspace = workspace;
    }

    /** One project's checker, rebuilt when its session changes. */
    private static final class Holder {
        final ClangdSession session;
        final IncludeGraph graph;
        final CppBuild build;
        final List<Path> units;

        Holder(ClangdSession session, List<Path> units, Path root) {
            this.session = session;
            this.units = units;
            this.graph = new IncludeGraph();
            this.build = new CppBuild(session, graph, ANSWER, root);
        }
    }

    /** The units the last check of this project asked clangd about, in order; empty when none. */
    synchronized List<Path> lastCompiled(String projectKey) {
        Holder held = holders.get(projectKey);
        return held == null ? List.of() : held.build.lastCompiled();
    }

    @Override
    public synchronized Map<String, Set<SourceProblem>> problemsIn(List<String> files) {
        Map<String, Set<SourceProblem>> answer = new LinkedHashMap<>();
        for (String file : files) {
            Path path = absolute(file);
            Optional<String> owner = keyHolding(path);
            if (owner.isEmpty() || !Files.exists(path)) {
                continue;
            }
            answer.put(file, problemsOf(owner.get(), path));
        }
        return answer;
    }

    /** Nothing to do here: every check reads the files from the disk again, so the model is never stale. */
    @Override
    public void settle(List<String> files) {
    }

    @Override
    public Optional<String> describeCreated(String file) {
        return Optional.empty();
    }

    @Override
    public synchronized BuildScope owned() {
        List<String> keys = new ArrayList<>();
        for (var info : workspace.projects()) {
            keys.add(info.key());
        }
        return BuildScope.of(keys.toArray(new String[0]));
    }

    @Override
    public synchronized Rebuild rebuildAfter(List<String> changedFiles) {
        List<Path> changed = new ArrayList<>();
        for (String file : changedFiles) {
            changed.add(absolute(file));
        }
        List<String> keys = new ArrayList<>();
        for (var info : workspace.projects()) {
            Path root = info.root();
            if (changed.stream().anyMatch(path -> path.startsWith(root))) {
                keys.add(info.key());
                try {
                    Holder held = holder(info.key());
                    remembered.put(info.key(), new LinkedHashSet<>(held.graph.affected(changed, held.units)));
                } catch (RuntimeException e) {
                    // the project's error row is answered by errors and diagnostics, which read the same holder
                }
            }
        }
        return new Rebuild(BuildScope.of(keys.toArray(new String[0])), BuildKind.INCREMENTAL);
    }

    @Override
    public synchronized List<Diagnostic> errors(BuildScope scope, IProgressMonitor monitor) {
        List<Diagnostic> errors = new ArrayList<>();
        for (Diagnostic row : diagnostics(scope, monitor)) {
            if (row.severity() == Diagnostic.Severity.ERROR) {
                errors.add(row);
            }
        }
        return errors;
    }

    @Override
    public synchronized List<Diagnostic> diagnostics(BuildScope scope, IProgressMonitor monitor) {
        List<Diagnostic> rows = new ArrayList<>();
        for (String key : scope.projects()) {
            try {
                Holder held = holder(key);
                List<Path> toCheck = unitsToCheck(key, held.units);
                CppBuild.Result result = held.build.check(toCheck);
                for (Path unit : toCheck) {
                    for (CppBuild.Problem problem : result.problems().get(unit)) {
                        rows.add(rowOf(unit, problem, key));
                    }
                }
            } catch (RuntimeException e) {
                rows.add(projectError(key, e));
            }
        }
        return rows;
    }

    /**
     * The diagnostics of one file. A unit of a loaded project's compile database answers the rows clangd gives for the
     * unit itself, read from the disk. A header the editor holds open answers the rows clangd published for exactly the
     * version the editor holds, every row of that header only, never the rows of the units that include it. A header the
     * editor does not hold answers none, and so does a file no loaded project holds or that is not on the disk.
     *
     * @param file the file asked about
     * @return the rows of the file, each with the file's own path; a failure of the project is one error row
     */
    @Override
    public synchronized List<Diagnostic> diagnosticsIn(String file) {
        Path path = absolute(file);
        Optional<String> owner = keyHolding(path);
        if (owner.isEmpty() || !Files.exists(path)) {
            return List.of();
        }
        String key = owner.get();
        try {
            Holder held = holder(key);
            if (!held.units.contains(path)) {
                return heldHeaderRows(held.session, path, key);
            }
            List<Path> toCheck = List.of(path);
            CppBuild.Result result = held.build.check(toCheck);
            List<Diagnostic> rows = new ArrayList<>();
            for (Path unit : toCheck) {
                for (CppBuild.Problem problem : result.problems().get(unit)) {
                    rows.add(rowOf(unit, problem, key));
                }
            }
            return rows;
        } catch (RuntimeException e) {
            return List.of(projectError(key, e));
        }
    }

    /**
     * The rows of a header the editor holds open: the diagnostics clangd published for the held version, one row per
     * problem, each with the header's own path. When clangd gives no publish of that version within the bound, one
     * error row says so. A header the editor does not hold has no rows.
     *
     * @param session the project's clangd session
     * @param header the absolute path of the header
     * @param key the key of the project that holds the header
     * @return the rows of the header, empty when the editor does not hold it
     */
    private static List<Diagnostic> heldHeaderRows(ClangdSession session, Path header, String key) {
        Optional<ClangdSession.Held> held = session.heldDocument(header);
        if (held.isEmpty()) {
            return List.of();
        }
        JsonNode publish = session.diagnosticsOf(held.get(), ANSWER);
        List<CppBuild.Problem> problems = publish == null
            ? List.of(new CppBuild.Problem(header, 1, 0, 0, "clangd gave no answer for " + header + " within "
                + ANSWER.toSeconds() + " s."))
            : CppBuild.problemsOf(header, publish);
        List<Diagnostic> rows = new ArrayList<>();
        for (CppBuild.Problem problem : problems) {
            rows.add(rowOf(header, problem, key));
        }
        return rows;
    }

    /** The checker of one project, made from its session and its compile database the first time it is asked. */
    private Holder holder(String key) {
        Path root = workspace.project(key)
            .orElseThrow(() -> new IllegalStateException("the project is not loaded"))
            .root();
        ClangdSession session = workspace.session(key)
            .orElseThrow(() -> new IllegalStateException("its clangd is no longer running"));
        Holder held = holders.get(key);
        if (held != null && held.session == session) {
            return held;
        }
        Path database = databaseFolder(root).resolve("compile_commands.json");
        List<Path> units;
        try {
            units = CompileDatabase.read(database).units();
        } catch (RuntimeException e) {
            throw new IllegalStateException("its compile database cannot be read: " + e.getMessage(), e);
        }
        Holder fresh = new Holder(session, units, root);
        holders.put(key, fresh);
        remembered.remove(key);
        return fresh;
    }

    /** The units a read checks: the ones a rebuild remembered, in database order, or every unit when none was remembered. */
    private List<Path> unitsToCheck(String key, List<Path> units) {
        Set<Path> affected = remembered.remove(key);
        if (affected == null) {
            return units;
        }
        List<Path> checked = new ArrayList<>();
        for (Path unit : units) {
            if (affected.contains(unit)) {
                checked.add(unit);
            }
        }
        return checked;
    }

    /** The problems of one file: a unit's own errors, or a header's errors as its includers report them. */
    private Set<SourceProblem> problemsOf(String key, Path path) {
        Set<SourceProblem> problems = new LinkedHashSet<>();
        try {
            Holder held = holder(key);
            if (held.units.contains(path)) {
                for (CppBuild.Problem problem : held.build.check(List.of(path)).problems().get(path)) {
                    if (problem.severity() == 1) {
                        problems.add(new SourceProblem((problem.line() + 1) + ": " + problem.message(), false));
                    }
                }
            } else {
                List<Path> includers = affectedUnitsOf(held, path);
                CppBuild.Result result = held.build.check(includers);
                for (Path unit : includers) {
                    for (CppBuild.Problem problem : result.problems().get(unit)) {
                        if (problem.severity() == 1) {
                            problems.add(new SourceProblem(unit.getFileName() + ":" + (problem.line() + 1) + ": "
                                + problem.message(), false));
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            problems.add(new SourceProblem("project " + key + ": " + e.getMessage(), false));
        }
        return problems;
    }

    /** The units a header change reaches through the recorded include graph, in database order. */
    private static List<Path> affectedUnitsOf(Holder held, Path header) {
        return new ArrayList<>(held.graph.affected(List.of(header), held.units));
    }

    private static Diagnostic rowOf(Path unit, CppBuild.Problem problem, String key) {
        return new Diagnostic(unit.toString(), problem.line() + 1, problem.message(), severityOf(problem.severity()), key,
            Diagnostic.TestScope.CROSS_CUTTING, Diagnostic.Detail.NONE);
    }

    private static Diagnostic projectError(String key, RuntimeException e) {
        return new Diagnostic(null, -1, "project " + key + ": " + e.getMessage(), Diagnostic.Severity.ERROR, key,
            Diagnostic.TestScope.CROSS_CUTTING, Diagnostic.Detail.NONE);
    }

    private static Diagnostic.Severity severityOf(int clangdSeverity) {
        return switch (clangdSeverity) {
            case 1 -> Diagnostic.Severity.ERROR;
            case 2 -> Diagnostic.Severity.WARNING;
            default -> Diagnostic.Severity.INFO;
        };
    }

    /** The key of the loaded project whose root holds the path, when one does. */
    private Optional<String> keyHolding(Path path) {
        for (var info : workspace.projects()) {
            if (path.startsWith(info.root())) {
                return Optional.of(info.key());
            }
        }
        return Optional.empty();
    }

    /** The folder that holds the project's compile database: its root, or its build folder when the root has none. */
    private static Path databaseFolder(Path root) {
        return Files.isRegularFile(root.resolve("compile_commands.json")) ? root : root.resolve("build");
    }

    private static Path absolute(String file) {
        return Path.of(file).toAbsolutePath().normalize();
    }
}
