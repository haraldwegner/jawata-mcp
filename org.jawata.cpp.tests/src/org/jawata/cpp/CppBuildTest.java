package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class CppBuildTest {

    private static final Duration ANSWER = Duration.ofSeconds(60);

    private static ClangdSession realSession(SampleCopy copy) {
        ClangdInstall install = ClangdInstall.find(System.getenv("PATH")).install();
        if (install == null || install.major() < 20) {
            fail("no clangd >= 20 on the machine");
        }
        return ClangdSession.start(install, copy.root(), copy.root().resolve("build"));
    }

    private static Path unitOf(SampleCopy copy, String relative) {
        return copy.root().resolve(relative).toAbsolutePath().normalize();
    }

    private static List<Path> sampleUnits(SampleCopy copy) {
        return CompileDatabase.read(copy.root().resolve("build").resolve("compile_commands.json")).units();
    }

    @Test
    void theCleanSampleGivesNoErrorForAnyOfItsFiveUnitsAndLastCompiledIsThemInOrder() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        ClangdSession session = realSession(copy);
        try {
            List<Path> units = sampleUnits(copy);
            CppBuild build = new CppBuild(session, new IncludeGraph(), ANSWER);
            CppBuild.Result result = build.check(units);
            for (Path unit : units) {
                assertTrue(result.problems().get(unit).stream().noneMatch(p -> p.severity() == 1),
                    unit + " has an error");
            }
            assertEquals(units, build.lastCompiled());
        } finally {
            session.close();
            copy.delete();
        }
    }

    @Test
    void aTypeErrorInSquareCppIsReportedOnSquareCpp() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path square = unitOf(copy, "src/square.cpp");
        Files.writeString(square, Files.readString(square) + "\nint broken = \"text\";\n");
        ClangdSession session = realSession(copy);
        try {
            CppBuild build = new CppBuild(session, new IncludeGraph(), ANSWER);
            List<CppBuild.Problem> problems = build.check(List.of(square)).problems().get(square);
            assertTrue(problems.stream().anyMatch(p -> p.severity() == 1 && p.file().equals(square)),
                "no error on square.cpp: " + problems);
        } finally {
            session.close();
            copy.delete();
        }
    }

    @Test
    void anErrorInUtilHppIsReportedOnTheIncluderReportCpp() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path util = unitOf(copy, "include/geometry/util.hpp");
        Path report = unitOf(copy, "src/report.cpp");
        Files.writeString(util, Files.readString(util) + "\nint hdrBroken = \"text\";\n");
        ClangdSession session = realSession(copy);
        try {
            CppBuild build = new CppBuild(session, new IncludeGraph(), ANSWER);
            List<CppBuild.Problem> problems = build.check(List.of(report)).problems().get(report);
            assertTrue(problems.stream().anyMatch(p -> p.severity() == 1 && p.file().equals(report)),
                "no error on report.cpp: " + problems);
        } finally {
            session.close();
            copy.delete();
        }
    }

    @Test
    void aCheckOfStandaloneAloneRecordsItsIncludesAndAFiveUnitCheckGivesTheShapeIncludersInOrder() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        ClangdSession session = realSession(copy);
        try {
            List<Path> units = sampleUnits(copy);
            Path standalone = unitOf(copy, "src/standalone.cpp");
            IncludeGraph graph = new IncludeGraph();
            CppBuild build = new CppBuild(session, graph, ANSWER);
            build.check(List.of(standalone));
            assertEquals(List.of(standalone), build.lastCompiled());
            build.check(units);
            Path shape = unitOf(copy, "include/geometry/shape.hpp");
            List<Path> shapeIncluders = List.of(unitOf(copy, "src/circle.cpp"), unitOf(copy, "src/report.cpp"),
                unitOf(copy, "src/square.cpp"));
            assertEquals(shapeIncluders, new ArrayList<>(graph.affected(List.of(shape), units)));
        } finally {
            session.close();
            copy.delete();
        }
    }

    @Test
    void aSilentClangdGivesOneErrorForTheUnitWithTheSentence() {
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 23.1.8");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        ClangdInstall install = ClangdInstall.find(stub.pathValue()).install();
        ClangdSession session = ClangdSession.start(install, copy.root(), copy.root().resolve("build"));
        try {
            Path square = unitOf(copy, "src/square.cpp");
            CppBuild build = new CppBuild(session, new IncludeGraph(), Duration.ofSeconds(2));
            List<CppBuild.Problem> problems = build.check(List.of(square)).problems().get(square);
            assertEquals(1, problems.size());
            assertEquals(1, problems.get(0).severity());
            assertEquals("clangd gave no answer for " + square + " within 2 s.", problems.get(0).message());
        } finally {
            session.close();
            copy.delete();
        }
    }

    @Test
    void aUnitFileThatDoesNotExistGivesOneErrorStartingWithCannotRead() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        ClangdSession session = realSession(copy);
        try {
            Path missing = unitOf(copy, "src/missing.cpp");
            CppBuild build = new CppBuild(session, new IncludeGraph(), ANSWER);
            List<CppBuild.Problem> problems = build.check(List.of(missing)).problems().get(missing);
            assertEquals(1, problems.size());
            assertEquals(1, problems.get(0).severity());
            assertTrue(problems.get(0).message().startsWith("Cannot read "), problems.get(0).message());
        } finally {
            session.close();
            copy.delete();
        }
    }

    @Test
    void aSecondCheckOfTheSameUnitThroughTheSameBuildSeesTheNewErrorAndThenNone() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path square = unitOf(copy, "src/square.cpp");
        String original = Files.readString(square);
        ClangdSession session = realSession(copy);
        try {
            CppBuild build = new CppBuild(session, new IncludeGraph(), ANSWER);
            List<CppBuild.Problem> first = build.check(List.of(square)).problems().get(square);
            assertTrue(first.stream().noneMatch(p -> p.severity() == 1), "clean sample has an error: " + first);
            Files.writeString(square, original + "\nint broken = \"text\";\n");
            List<CppBuild.Problem> second = build.check(List.of(square)).problems().get(square);
            assertTrue(second.stream().anyMatch(p -> p.severity() == 1 && p.file().equals(square)),
                "no error after the edit: " + second);
            Files.writeString(square, original);
            List<CppBuild.Problem> third = build.check(List.of(square)).problems().get(square);
            assertTrue(third.stream().noneMatch(p -> p.severity() == 1), "error after the restore: " + third);
        } finally {
            session.close();
            copy.delete();
        }
    }
}
