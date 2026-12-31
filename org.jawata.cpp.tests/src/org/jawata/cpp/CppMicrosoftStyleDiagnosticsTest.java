package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import org.jawata.spi.lang.SourceDiagnostics;

/**
 * The Microsoft-style boundary of the C++ sample (S7): a compile database written in the cl.exe style gives the same
 * diagnostics as the GNU style on this machine. Each test makes its own copies of the sample and removes them.
 * The units that include a system header are not compared on a Linux or macOS host, because a cl.exe-named command makes clangd use its
 * Microsoft driver mode, which finds no standard headers there. src/standalone.cpp is compared only in the Windows cells, by
 * aUnitWithASystemHeaderGivesTheSameRowsInBothStyles, which is skipped on every other host with a stated reason; it compares
 * tests/sample_tests.cpp in both styles too.
 */
class CppMicrosoftStyleDiagnosticsTest {

    private static final String BROKEN = "int broken = \"text\";";

    /**
     * Writes the cl.exe-style compile database of the copy into its build folder: the same five units and the same folder as
     * SampleCopy#writeCompileDatabase, each command {@code cl.exe /nologo /std:c++20 /I<root>/include /DJAWATA_SAMPLE=1 /c <file>}.
     */
    private static void writeMicrosoftStyleDatabase(SampleCopy copy) {
        writeMicrosoftStyleDatabase(copy, List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp", "src/standalone.cpp",
            "tests/sample_tests.cpp"));
    }

    /** The cl.exe-style database of the given units: the sample's five, or those and an extra unit (the same command shape). */
    private static void writeMicrosoftStyleDatabase(SampleCopy copy, List<String> sources) {
        Path root = copy.root();
        Path build = root.resolve("build");
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.node.ArrayNode entries = mapper.createArrayNode();
        for (String source : sources) {
            String file = root.resolve(source).toString();
            com.fasterxml.jackson.databind.node.ObjectNode entry = mapper.createObjectNode();
            entry.put("directory", build.toString());
            entry.put("file", file);
            entry.put("command", "cl.exe /nologo /std:c++20 /I" + root.resolve("include") + " /DJAWATA_SAMPLE=1 /c " + file);
            entries.add(entry);
        }
        try {
            Files.createDirectories(build);
            Files.writeString(build.resolve("compile_commands.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(entries) + "\n");
        } catch (IOException e) {
            throw new IllegalStateException("cannot write the cl.exe-style compile database: " + e.getMessage(), e);
        }
    }

    /** Appends the broken line to the copy's src/square.cpp, as the GNU-style test does. */
    private static void appendBroken(SampleCopy copy) throws IOException {
        Path square = copy.root().resolve("src/square.cpp");
        Files.writeString(square, Files.readString(square) + "\n" + BROKEN + "\n");
    }

    /** The zero-based line of the broken line in the copy's src/square.cpp. */
    private static int brokenLine(SampleCopy copy) throws IOException {
        return Files.readAllLines(copy.root().resolve("src/square.cpp")).indexOf(BROKEN);
    }

    /** The rows clangd gives for one file of the copy, asked through CppProvider as the GNU-style test does. */
    private static List<SourceDiagnostics.Row> rowsOf(SampleCopy copy, String relative) throws Exception {
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            SourceDiagnostics diagnostics = provider.diagnostics(null).orElseThrow();
            Path file = copy.root().resolve(relative).toAbsolutePath().normalize();
            Optional<List<SourceDiagnostics.Row>> rows = diagnostics.inFile(workspace, file);
            assertTrue(rows.isPresent(), "no answer for " + relative);
            return rows.get();
        } finally {
            provider.workspace().close();
        }
    }

    /** The rows as comparable strings (severity, line, message), with the copy's root path replaced by ROOT. */
    private static List<String> comparable(List<SourceDiagnostics.Row> rows, SampleCopy copy) {
        List<String> out = new ArrayList<>();
        for (SourceDiagnostics.Row row : rows) {
            out.add(row.severity() + " line " + row.line() + " " + row.message().replace(copy.root().toString(), "ROOT"));
        }
        return out;
    }

    private static boolean hasErrorOn(List<SourceDiagnostics.Row> rows, int line) {
        for (SourceDiagnostics.Row row : rows) {
            if ("error".equals(row.severity()) && row.line() == line) {
                return true;
            }
        }
        return false;
    }

    @Test
    void theBrokenSquareGivesTheSameRowsInBothStyles() throws Exception {
        SampleCopy gnu = SampleCopy.fresh();
        gnu.writeCompileDatabase();
        SampleCopy microsoft = SampleCopy.fresh();
        writeMicrosoftStyleDatabase(microsoft);
        try {
            appendBroken(gnu);
            appendBroken(microsoft);
            List<SourceDiagnostics.Row> gnuRows = rowsOf(gnu, "src/square.cpp");
            List<SourceDiagnostics.Row> microsoftRows = rowsOf(microsoft, "src/square.cpp");
            assertEquals(comparable(gnuRows, gnu), comparable(microsoftRows, microsoft),
                "the cl.exe-style rows differ from the GNU-style rows for square.cpp");
            int expected = brokenLine(gnu);
            assertTrue(expected >= 0, "the broken line is not in square.cpp");
            assertTrue(hasErrorOn(gnuRows, expected), "no error row on line " + expected + " in the GNU-style copy: " + gnuRows);
            assertTrue(hasErrorOn(microsoftRows, expected),
                "no error row on line " + expected + " in the cl.exe-style copy: " + microsoftRows);
        } finally {
            gnu.delete();
            microsoft.delete();
        }
    }

    @Test
    void anUnchangedReportUnitGivesTheSameRowsInBothStyles() throws Exception {
        SampleCopy gnu = SampleCopy.fresh();
        gnu.writeCompileDatabase();
        SampleCopy microsoft = SampleCopy.fresh();
        writeMicrosoftStyleDatabase(microsoft);
        try {
            List<SourceDiagnostics.Row> gnuRows = rowsOf(gnu, "src/report.cpp");
            List<SourceDiagnostics.Row> microsoftRows = rowsOf(microsoft, "src/report.cpp");
            assertEquals(comparable(gnuRows, gnu), comparable(microsoftRows, microsoft),
                "the cl.exe-style rows differ from the GNU-style rows for report.cpp");
            for (SourceDiagnostics.Row row : microsoftRows) {
                assertFalse("error".equals(row.severity()), "an error row for the unchanged report.cpp: " + row);
            }
        } finally {
            gnu.delete();
            microsoft.delete();
        }
    }

    @Test
    void aUnitWithASystemHeaderGivesTheSameRowsInBothStyles() throws Exception {
        assumeTrue(System.getProperty("os.name", "").startsWith("Windows"),
            "NOT RUN: measured in the Windows cells (needs the Windows standard headers)");
        SampleCopy gnu = SampleCopy.fresh();
        gnu.writeCompileDatabase();
        SampleCopy microsoft = SampleCopy.fresh();
        writeMicrosoftStyleDatabase(microsoft);
        try {
            List<SourceDiagnostics.Row> gnuRows = rowsOf(gnu, "src/standalone.cpp");
            List<SourceDiagnostics.Row> microsoftRows = rowsOf(microsoft, "src/standalone.cpp");
            assertEquals(comparable(gnuRows, gnu), comparable(microsoftRows, microsoft),
                "the cl.exe-style rows differ from the GNU-style rows for standalone.cpp");
            List<SourceDiagnostics.Row> gnuTestRows = rowsOf(gnu, "tests/sample_tests.cpp");
            List<SourceDiagnostics.Row> microsoftTestRows = rowsOf(microsoft, "tests/sample_tests.cpp");
            assertEquals(comparable(gnuTestRows, gnu), comparable(microsoftTestRows, microsoft),
                "the cl.exe-style rows differ from the GNU-style rows for tests/sample_tests.cpp");
        } finally {
            gnu.delete();
            microsoft.delete();
        }
    }

    /** The GNU-style compile database of the given units, in the shape of SampleCopy#writeCompileDatabase. */
    private static void writeGnuDatabase(SampleCopy copy, List<String> sources) {
        Path root = copy.root();
        Path build = root.resolve("build");
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.node.ArrayNode entries = mapper.createArrayNode();
        for (String source : sources) {
            String file = root.resolve(source).toString();
            com.fasterxml.jackson.databind.node.ObjectNode entry = mapper.createObjectNode();
            entry.put("directory", build.toString());
            entry.put("file", file);
            entry.put("command", "c++ -std=c++20 -I" + root.resolve("include") + " -c " + file);
            entries.add(entry);
        }
        try {
            Files.createDirectories(build);
            Files.writeString(build.resolve("compile_commands.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(entries) + "\n");
        } catch (IOException e) {
            throw new IllegalStateException("cannot write the GNU-style compile database: " + e.getMessage(), e);
        }
    }

    /**
     * A unit that needs C++20 and includes no header is compared in both styles: each copy gets the extra unit, and the two
     * databases carry the same five units and that one. Without /std:c++20 in the cl.exe command the unit gives an error row.
     */
    @Test
    void aCpp20OnlyUnitGivesTheSameRowsInBothStyles() throws Exception {
        String source = "consteval int doubled(int value) { return value + value; }\nint use = doubled(2);\n";
        List<String> units = List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp", "src/standalone.cpp",
            "tests/sample_tests.cpp", "src/cpp20_only.cpp");
        SampleCopy gnu = SampleCopy.fresh();
        SampleCopy microsoft = SampleCopy.fresh();
        try {
            Files.writeString(gnu.root().resolve("src/cpp20_only.cpp"), source);
            Files.writeString(microsoft.root().resolve("src/cpp20_only.cpp"), source);
            writeGnuDatabase(gnu, units);
            writeMicrosoftStyleDatabase(microsoft, units);
            List<SourceDiagnostics.Row> gnuRows = rowsOf(gnu, "src/cpp20_only.cpp");
            List<SourceDiagnostics.Row> microsoftRows = rowsOf(microsoft, "src/cpp20_only.cpp");
            assertEquals(comparable(gnuRows, gnu), comparable(microsoftRows, microsoft),
                "the cl.exe-style rows differ from the GNU-style rows for cpp20_only.cpp");
            assertTrue(gnuRows.stream().noneMatch(row -> "error".equals(row.severity())),
                "an error row for the C++20-only unit in the GNU style: " + gnuRows);
            assertTrue(microsoftRows.stream().noneMatch(row -> "error".equals(row.severity())),
                "an error row for the C++20-only unit in the cl.exe style: " + microsoftRows);
        } finally {
            gnu.delete();
            microsoft.delete();
        }
    }
}
