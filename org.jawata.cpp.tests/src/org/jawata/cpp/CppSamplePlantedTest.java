package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M7b: each test plants one no-op into its own fresh copy of the sample and shows that the base measure
 * reports it. The violations of each plant are written under /tmp/35a-m7b for the evidence file.
 */
class CppSamplePlantedTest {

    private static final Path RECORD_FOLDER = Paths.get(SearchPaths.tempFolder("35a-m7b"));

    /** Replaces the one occurrence of oldText in the file of the copy; fails naming the file when it is not exactly one. */
    private static void replaceOnce(SampleCopy copy, String relativePath, String oldText, String newText) throws IOException {
        Path file = copy.root().resolve(relativePath);
        String text = Files.readString(file);
        int count = 0;
        int at = text.indexOf(oldText);
        while (at >= 0) {
            count++;
            at = text.indexOf(oldText, at + oldText.length());
        }
        if (count != 1) {
            fail("the text to plant occurs " + count + " times in " + relativePath + ", not exactly once");
        }
        Files.writeString(file, text.replace(oldText, newText));
    }

    /** The first line of a file of the copy, as it stands. */
    private static String firstLine(SampleCopy copy, String relativePath) throws IOException {
        return Files.readAllLines(copy.root().resolve(relativePath)).get(0);
    }

    /** Writes the violations, one per line, into the record folder as the plant's file. */
    private static void record(String plant, List<String> violations) throws IOException {
        Files.createDirectories(RECORD_FOLDER);
        Files.writeString(RECORD_FOLDER.resolve(plant + ".txt"), String.join("\n", violations) + "\n");
    }

    @Test
    void plantP1ADirectUtilIncludeInSquareIsFound() throws IOException {
        SampleCopy copy = SampleCopy.fresh();
        try {
            String first = firstLine(copy, "src/square.cpp");
            replaceOnce(copy, "src/square.cpp", first, "#include \"geometry/util.hpp\"\n" + first);
            List<String> violations = SampleMeasures.includeStructure(copy.root());
            assertEquals(1, violations.size(), "the include measure reports exactly one violation: " + violations);
            assertTrue(violations.get(0).contains("src/square.cpp"), "the violation names src/square.cpp: " + violations);
            record("P1", violations);
        } finally {
            copy.delete();
        }
    }

    @Test
    void plantP2AnIncludeOfOursInStandaloneIsFound() throws IOException {
        SampleCopy copy = SampleCopy.fresh();
        try {
            String first = firstLine(copy, "src/standalone.cpp");
            replaceOnce(copy, "src/standalone.cpp", first, "#include \"geometry/shape.hpp\"\n" + first);
            List<String> violations = SampleMeasures.includeStructure(copy.root());
            assertEquals(1, violations.size(), "the include measure reports exactly one violation: " + violations);
            assertTrue(violations.get(0).contains("src/standalone.cpp"),
                "the violation names src/standalone.cpp: " + violations);
            record("P2", violations);
        } finally {
            copy.delete();
        }
    }

    @Test
    void plantP3AThirdAreaCallInReportIsFound() throws IOException {
        SampleCopy copy = SampleCopy.fresh();
        try {
            replaceOnce(copy, "src/report.cpp", "return a + b;", "const double c = first.area();\n    return a + b + c;");
            List<String> violations = SampleMeasures.referencesInReport(copy.root());
            assertEquals(1, violations.size(), "the report measure reports exactly one violation: " + violations);
            assertTrue(violations.get(0).contains("[6, 7, 8]"), "the violation lists the lines [6, 7, 8]: " + violations);
            record("P3", violations);
        } finally {
            copy.delete();
        }
    }

    @Test
    void plantP4NoCompileDatabaseExportIsFound() throws IOException {
        SampleCopy copy = SampleCopy.fresh();
        try {
            replaceOnce(copy, "CMakeLists.txt", "set(CMAKE_EXPORT_COMPILE_COMMANDS ON)\n", "");
            copy.configure(false);
            List<String> violations = SampleMeasures.compileDatabase(copy.root());
            assertEquals(1, violations.size(), "the compile-database measure reports exactly one violation: " + violations);
            assertTrue(violations.get(0).contains("missing"), "the violation says the database is missing: " + violations);
            record("P4", violations);
        } finally {
            copy.delete();
        }
    }

    @Test
    void plantP5OneFailingCaseTurnsExactlyOneCaseRed() throws IOException {
        SampleCopy copy = SampleCopy.fresh();
        try {
            replaceOnce(copy, "tests/sample_tests.cpp", "geometry::square_area(3.0) == 9.0 ?",
                "geometry::square_area(3.0) == 10.0 ?");
            copy.configure();
            copy.build();
            List<String> violations = SampleMeasures.ctestCases(copy);
            assertEquals(1, violations.size(), "exactly one ctest case is red: " + violations);
            assertTrue(violations.get(0).contains("square_area"), "the red case is square_area: " + violations);
            record("P5", violations);
        } finally {
            copy.delete();
        }
    }
}
