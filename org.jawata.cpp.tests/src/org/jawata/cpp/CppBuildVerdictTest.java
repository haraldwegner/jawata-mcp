package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.Diagnostic;
import org.jawata.spi.lang.BuildVerdict.SourceProblem;

class CppBuildVerdictTest {

    private static CppWorkspace workspaceOf(SampleCopy copy) {
        CppWorkspace workspace = new CppWorkspace(() -> System.getenv("PATH"));
        workspace.addProjectAt(copy.root());
        return workspace;
    }

    private static Path fileOf(SampleCopy copy, String relative) {
        return copy.root().resolve(relative).toAbsolutePath().normalize();
    }

    private static List<Path> sampleUnits(SampleCopy copy) {
        return CompileDatabase.read(copy.root().resolve("build").resolve("compile_commands.json")).units();
    }

    @Test
    void aCleanUnitHasNoProblemsAndAPathThatDoesNotExistHasNoEntry() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            CppBuildVerdict verdict = new CppBuildVerdict(workspace);
            Path square = fileOf(copy, "src/square.cpp");
            String missing = copy.root().resolve("src/missing.cpp").toString();
            Map<String, Set<SourceProblem>> answer = verdict.problemsIn(List.of(square.toString(), missing));
            assertEquals(Set.of(), answer.get(square.toString()));
            assertFalse(answer.containsKey(missing));
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aTypeErrorInSquareCppGivesProblemsWithClangdsTextAndALinePrefix() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path square = fileOf(copy, "src/square.cpp");
        Files.writeString(square, Files.readString(square) + "\nint broken = \"text\";\n");
        CppWorkspace workspace = workspaceOf(copy);
        try {
            CppBuildVerdict verdict = new CppBuildVerdict(workspace);
            Set<SourceProblem> problems = verdict.problemsIn(List.of(square.toString())).get(square.toString());
            assertTrue(!problems.isEmpty(), "no problem for square.cpp");
            assertTrue(problems.stream().allMatch(p -> p.message().matches("(?s)\\d+: .+")),
                "a problem without the line prefix: " + problems);
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void anErrorInUtilHppIsReportedOnItsIncludersAndStandaloneStaysClean() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path util = fileOf(copy, "include/geometry/util.hpp");
        Path standalone = fileOf(copy, "src/standalone.cpp");
        Files.writeString(util, Files.readString(util) + "\nint hdrBroken = \"text\";\n");
        CppWorkspace workspace = workspaceOf(copy);
        try {
            CppBuildVerdict verdict = new CppBuildVerdict(workspace);
            Set<SourceProblem> onHeader = verdict.problemsIn(List.of(util.toString())).get(util.toString());
            assertTrue(!onHeader.isEmpty(), "no problem for util.hpp");
            assertTrue(onHeader.stream().allMatch(p -> p.message().matches("(?s)(report|square|circle)\\.cpp:\\d+: .+")),
                "a header problem not named by an includer: " + onHeader);
            assertEquals(Set.of(), verdict.problemsIn(List.of(standalone.toString())).get(standalone.toString()));
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aRebuildAfterANarrowChangeChecksExactlyTheAffectedUnits() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path standalone = fileOf(copy, "src/standalone.cpp");
        Path shape = fileOf(copy, "include/geometry/shape.hpp");
        Path circle = fileOf(copy, "src/circle.cpp");
        Path report = fileOf(copy, "src/report.cpp");
        Path square = fileOf(copy, "src/square.cpp");
        CppWorkspace workspace = workspaceOf(copy);
        try {
            CppBuildVerdict verdict = new CppBuildVerdict(workspace);
            String key = workspace.projects().get(0).key();
            BuildScope scope = BuildScope.of(key);
            verdict.diagnostics(scope, null);
            assertEquals(sampleUnits(copy), verdict.lastCompiled(key));

            var rebuild = verdict.rebuildAfter(List.of(standalone.toString()));
            assertEquals(BuildKind.INCREMENTAL, rebuild.kind());
            assertEquals(List.of(key), rebuild.scope().projects());
            verdict.errors(scope, null);
            assertEquals(List.of(standalone), verdict.lastCompiled(key));

            verdict.rebuildAfter(List.of(shape.toString()));
            verdict.errors(scope, null);
            assertEquals(List.of(circle, report, square), verdict.lastCompiled(key));
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void errorsHoldTheErrorOfTheEditedUnitWithItsLineAndProjectAndNoOtherUnit() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path square = fileOf(copy, "src/square.cpp");
        Files.writeString(square, Files.readString(square) + "\nint broken = \"text\";\n");
        CppWorkspace workspace = workspaceOf(copy);
        try {
            CppBuildVerdict verdict = new CppBuildVerdict(workspace);
            String key = workspace.projects().get(0).key();
            BuildScope scope = BuildScope.of(key);
            List<Diagnostic> errors = verdict.errors(scope, null);
            List<Diagnostic> all = verdict.diagnostics(scope, null);
            assertTrue(errors.stream().anyMatch(d -> d.filePath().equals(square.toString()) && d.line() >= 1
                && key.equals(d.project()) && d.severity() == Diagnostic.Severity.ERROR), "no error row for square: " + errors);
            assertTrue(errors.stream().allMatch(d -> d.filePath().equals(square.toString())),
                "an error row for another unit: " + errors);
            assertTrue(all.containsAll(errors), "an error row missing from diagnostics");
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void ownedNamesTheLoadedProjectKey() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            CppBuildVerdict verdict = new CppBuildVerdict(workspace);
            assertEquals(BuildScope.of(workspace.projects().get(0).key()), verdict.owned());
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aHeaderAnswersNoRowAndTheUnitHoldingThePlantedErrorAnswersItsOwn() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path circle = fileOf(copy, "src/circle.cpp");
        Path shape = fileOf(copy, "include/geometry/shape.hpp");
        Files.writeString(circle, Files.readString(circle) + "\nint planted = undeclared_name;\n");
        CppWorkspace workspace = workspaceOf(copy);
        try {
            CppBuildVerdict verdict = new CppBuildVerdict(workspace);
            assertEquals(List.of(), verdict.diagnosticsIn(shape.toString()), "a header answers no row of its own");
            List<Diagnostic> rows = verdict.diagnosticsIn(circle.toString());
            assertTrue(rows.stream().anyMatch(d -> d.filePath().equals(circle.toString()) && d.message().contains("undeclared")),
                "no error row for circle.cpp: " + rows);
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aHeaderTheEditorHoldsAnswersItsOwnPlantedErrorRow() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path shape = fileOf(copy, "include/geometry/shape.hpp");
        String disk = Files.readString(shape);
        String buffer = disk + (disk.endsWith("\n") ? "" : "\n") + "int planted = undeclared_name;\n";
        int plantedLine = buffer.split("\n").length;
        CppWorkspace workspace = workspaceOf(copy);
        try {
            String key = workspace.projects().get(0).key();
            assertTrue(workspace.session(key).orElseThrow().editorOpen(shape, buffer, 1), "the editor opens shape.hpp");
            List<Diagnostic> rows = new CppBuildVerdict(workspace).diagnosticsIn(shape.toString());
            assertTrue(rows.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR && d.filePath().equals(shape.toString())
                    && d.line() == plantedLine && d.message().contains("undeclared")),
                "no error row for the planted line " + plantedLine + " of shape.hpp: " + rows);
            assertTrue(rows.stream().allMatch(d -> shape.toString().equals(d.filePath())), "a row of another file: " + rows);
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void settleOfAFileNoProjectHoldsDoesNotThrow() {
        CppBuildVerdict verdict = new CppBuildVerdict(new CppWorkspace(() -> System.getenv("PATH")));
        assertDoesNotThrow(() -> verdict.settle(List.of("/no/such/file")));
    }

    @Test
    void aProjectWhoseSessionIsGoneAnswersOneErrorRowNamingIt() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            CppBuildVerdict verdict = new CppBuildVerdict(workspace);
            String key = workspace.projects().get(0).key();
            verdict.diagnostics(BuildScope.of(key), null);
            workspace.removeProject(key);
            List<Diagnostic> rows = verdict.errors(BuildScope.of(key), null);
            assertEquals(1, rows.size(), "rows: " + rows);
            assertEquals(Diagnostic.Severity.ERROR, rows.get(0).severity());
            assertTrue(rows.get(0).message().contains(key), rows.get(0).message());
        } finally {
            workspace.close();
            copy.delete();
        }
    }
}
