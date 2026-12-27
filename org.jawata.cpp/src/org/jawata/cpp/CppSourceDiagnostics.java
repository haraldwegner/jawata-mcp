package org.jawata.cpp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.Diagnostic;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.SourceDiagnostics;

/**
 * C++'s answer to get_diagnostics: one file's errors and warnings, and the sweep over every file, both made from the compile check
 * of {@link CppBuildVerdict} (clangd's diagnostics), turned into the rows the tool reads.
 */
final class CppSourceDiagnostics implements SourceDiagnostics {

    private final CppBuildVerdict verdict;

    CppSourceDiagnostics(CppBuildVerdict verdict) {
        this.verdict = verdict;
    }

    @Override
    public Optional<List<Row>> inFile(LoadedWorkspace workspace, Path file) {
        Path path = file.toAbsolutePath().normalize();
        if (!isHeld(workspace, path) || !Files.exists(path)) {
            return Optional.empty();
        }
        List<Row> rows = new ArrayList<>();
        for (Diagnostic diagnostic : verdict.diagnosticsIn(path.toString())) {
            Row row = rowOf(diagnostic);
            if (row != null) {
                rows.add(row);
            }
        }
        return Optional.of(rows);
    }

    @Override
    public void inEveryFile(LoadedWorkspace workspace, FileVisitor visitor) {
        List<String> keys = new ArrayList<>();
        for (var info : workspace.projects()) {
            keys.add(info.key());
        }
        List<Diagnostic> all = verdict.diagnostics(BuildScope.of(keys.toArray(new String[0])), new NullProgressMonitor());
        Map<String, List<Row>> byFile = new TreeMap<>();
        for (Diagnostic diagnostic : all) {
            if (diagnostic.filePath() == null) {
                continue;
            }
            Row row = rowOf(diagnostic);
            if (row != null) {
                byFile.computeIfAbsent(diagnostic.filePath(), key -> new ArrayList<>()).add(row);
            }
        }
        for (Map.Entry<String, List<Row>> entry : byFile.entrySet()) {
            if (!visitor.visit(Path.of(entry.getKey()), entry.getValue())) {
                break;
            }
        }
    }

    /** Whether a loaded project's root holds the file. */
    private static boolean isHeld(LoadedWorkspace workspace, Path path) {
        for (var info : workspace.projects()) {
            if (path.startsWith(info.root().toAbsolutePath().normalize())) {
                return true;
            }
        }
        return false;
    }

    /** One diagnostic as a row, or null when its severity is neither an error nor a warning. Lines count from zero in a row. */
    private static Row rowOf(Diagnostic diagnostic) {
        String severity = switch (diagnostic.severity()) {
            case ERROR -> "error";
            case WARNING -> "warning";
            default -> null;
        };
        if (severity == null) {
            return null;
        }
        return new Row(Math.max(0, diagnostic.line() - 1), null, null, severity, diagnostic.message(), null, null);
    }
}
