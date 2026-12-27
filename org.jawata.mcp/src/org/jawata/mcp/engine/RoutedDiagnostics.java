package org.jawata.mcp.engine;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.SourceDiagnostics;

/**
 * The per-file check the diagnostics port answers when two or more bound languages answer it: a file goes to the part whose
 * project root holds it, and a sweep visits the parts in turn until the visitor says it has enough.
 */
final class RoutedDiagnostics implements SourceDiagnostics {

    /** One language's workspace and its own per-file check. */
    record Part(LoadedWorkspace workspace, SourceDiagnostics checks) {
    }

    private final List<Part> parts;

    RoutedDiagnostics(List<Part> parts) {
        this.parts = List.copyOf(parts);
    }

    @Override
    public Optional<List<SourceDiagnostics.Row>> inFile(LoadedWorkspace workspace, Path file) {
        Path absolute = file.toAbsolutePath().normalize();
        Optional<Part> part = parts.stream().filter(p -> RoutedTests.holdsFile(p.workspace(), absolute)).findFirst();
        if (part.isEmpty()) {
            return Optional.empty();
        }
        return part.get().checks().inFile(workspaceFor(part.get(), workspace), file);
    }

    @Override
    public void inEveryFile(LoadedWorkspace workspace, SourceDiagnostics.FileVisitor visitor) {
        boolean[] stopped = {false};
        SourceDiagnostics.FileVisitor stopAll = (file, rows) -> {
            if (stopped[0]) {
                return false;
            }
            boolean goOn = visitor.visit(file, rows);
            if (!goOn) {
                stopped[0] = true;
            }
            return goOn;
        };
        for (Part part : parts) {
            if (stopped[0]) {
                return;
            }
            part.checks().inEveryFile(workspaceFor(part, workspace), stopAll);
        }
    }

    /** The workspace the part is handed: its own, unless the caller gave a combined workspace, which is then narrowed to the part. */
    private static LoadedWorkspace workspaceFor(Part part, LoadedWorkspace given) {
        return given instanceof CombinedWorkspace ? part.workspace() : given;
    }
}
