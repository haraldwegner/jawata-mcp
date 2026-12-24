package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import org.jawata.spi.lang.SourceDiagnostics;

class CppSourceDiagnosticsTest {

    private static final String BROKEN = "int broken = \"text\";";

    private static Path squareOf(SampleCopy copy) {
        return copy.root().resolve("src/square.cpp").toAbsolutePath().normalize();
    }

    @Test
    void theProviderAnswersAPerFileCheck() {
        assertTrue(new CppProvider().diagnostics(null).isPresent(), "no per-file check from the provider");
    }

    @Test
    void aHeaderOpenedBesideAPlantedUnitHoldsNoRowOfItsOwnAndTheUnitHoldsItsError() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path circle = copy.root().resolve("src/circle.cpp").toAbsolutePath().normalize();
        Path shape = copy.root().resolve("include/geometry/shape.hpp").toAbsolutePath().normalize();
        Files.writeString(circle, Files.readString(circle) + "\nint planted = undeclared_name;\n");
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            SourceDiagnostics diagnostics = provider.diagnostics(null).orElseThrow();
            List<SourceDiagnostics.Row> shapeRows = diagnostics.inFile(workspace, shape).orElse(List.of());
            assertTrue(shapeRows.stream().noneMatch(r -> r.message().contains("undeclared") || r.message().contains("cstddef")),
                "the header holds a row of another file: " + shapeRows);
            List<SourceDiagnostics.Row> circleRows = diagnostics.inFile(workspace, circle).orElseThrow();
            assertTrue(circleRows.stream().anyMatch(r -> "error".equals(r.severity()) && r.message().contains("undeclared")),
                "no error row for circle.cpp: " + circleRows);
        } finally {
            if (workspace instanceof AutoCloseable closeable) {
                closeable.close();
            }
            copy.delete();
        }
    }

    @Test
    void aTypeErrorAppendedToSquareCppIsOneErrorRowOnItsOwnLine() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path square = squareOf(copy);
        Files.writeString(square, Files.readString(square) + "\n" + BROKEN + "\n");
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            SourceDiagnostics diagnostics = provider.diagnostics(null).orElseThrow();
            Optional<List<SourceDiagnostics.Row>> rows = diagnostics.inFile(workspace, square);
            assertTrue(rows.isPresent(), "no answer for square.cpp");
            List<SourceDiagnostics.Row> errors = new ArrayList<>();
            for (SourceDiagnostics.Row row : rows.get()) {
                if ("error".equals(row.severity())) {
                    errors.add(row);
                }
            }
            assertFalse(errors.isEmpty(), "no error row for square.cpp: " + rows.get());
            int expected = Files.readAllLines(square).indexOf(BROKEN);
            assertTrue(expected >= 0, "the broken line is not in square.cpp");
            assertTrue(errors.stream().anyMatch(r -> r.line() == expected),
                "no error row on line " + expected + ": " + rows.get());
        } finally {
            if (workspace instanceof AutoCloseable closeable) {
                closeable.close();
            }
            copy.delete();
        }
    }

    @Test
    void aCleanUnitAnswersAnEmptyListNotAnAbsentAnswer() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            SourceDiagnostics diagnostics = provider.diagnostics(null).orElseThrow();
            Path standalone = copy.root().resolve("src/standalone.cpp").toAbsolutePath().normalize();
            Optional<List<SourceDiagnostics.Row>> rows = diagnostics.inFile(workspace, standalone);
            assertTrue(rows.isPresent(), "no answer for standalone.cpp");
            assertTrue(rows.get().stream().noneMatch(r -> "error".equals(r.severity())),
                "a clean unit holds an error row: " + rows.get());
        } finally {
            if (workspace instanceof AutoCloseable closeable) {
                closeable.close();
            }
            copy.delete();
        }
    }

    @Test
    void aFileNoProjectHoldsAnswersAbsent() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        SampleCopy other = SampleCopy.fresh();
        other.writeCompileDatabase();
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            SourceDiagnostics diagnostics = provider.diagnostics(null).orElseThrow();
            Path foreign = squareOf(other);
            assertEquals(Optional.empty(), diagnostics.inFile(workspace, foreign),
                "a file no project holds must be absent");
            Path missing = copy.root().resolve("src/missing.cpp").toAbsolutePath().normalize();
            assertEquals(Optional.empty(), diagnostics.inFile(workspace, missing),
                "a missing file must be absent");
        } finally {
            if (workspace instanceof AutoCloseable closeable) {
                closeable.close();
            }
            copy.delete();
            other.delete();
        }
    }

    @Test
    void aSweepVisitsTheBrokenFileAndOnlyFilesWithRows() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path square = squareOf(copy);
        Files.writeString(square, Files.readString(square) + "\n" + BROKEN + "\n");
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            SourceDiagnostics diagnostics = provider.diagnostics(null).orElseThrow();
            Map<Path, List<SourceDiagnostics.Row>> visited = new LinkedHashMap<>();
            diagnostics.inEveryFile(workspace, (path, rows) -> {
                visited.put(path, rows);
                return true;
            });
            assertTrue(visited.containsKey(square), "the sweep did not visit square.cpp: " + visited.keySet());
            assertTrue(visited.get(square).stream().anyMatch(r -> "error".equals(r.severity())),
                "square.cpp was visited without an error row");
            for (Map.Entry<Path, List<SourceDiagnostics.Row>> entry : visited.entrySet()) {
                assertFalse(entry.getValue().isEmpty(), "a file with no rows was visited: " + entry.getKey());
            }
        } finally {
            if (workspace instanceof AutoCloseable closeable) {
                closeable.close();
            }
            copy.delete();
        }
    }

    @Test
    void aSweepStopsWhenTheVisitorSaysEnough() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path square = squareOf(copy);
        Files.writeString(square, Files.readString(square) + "\n" + BROKEN + "\n");
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            SourceDiagnostics diagnostics = provider.diagnostics(null).orElseThrow();
            int[] visits = {0};
            diagnostics.inEveryFile(workspace, (path, rows) -> {
                visits[0]++;
                return false;
            });
            assertEquals(1, visits[0], "the sweep did not stop at the first visit");
        } finally {
            if (workspace instanceof AutoCloseable closeable) {
                closeable.close();
            }
            copy.delete();
        }
    }
}
