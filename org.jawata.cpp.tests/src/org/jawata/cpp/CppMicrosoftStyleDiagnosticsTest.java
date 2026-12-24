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
 * aUnitWithASystemHeaderGivesTheSameRowsInBothStyles, which is skipped on every other host with a stated reason; tests/sample_tests.cpp is
 * compared in neither style.
 */
class CppMicrosoftStyleDiagnosticsTest {

    private static final String BROKEN = "int broken = \"text\";";

    /**
     * Writes the cl.exe-style compile database of the copy into its build folder: the same five units and the same folder as
     * SampleCopy#writeCompileDatabase, each command {@code cl.exe /nologo /std:c++20 /I<root>/include /DJAWATA_SAMPLE=1 /c <file>}.
     */
    private static void writeMicrosoftStyleDatabase(SampleCopy copy) {
        Path root = copy.root();
        Path build = root.resolve("build");
        List<String> sources = List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp", "src/standalone.cpp",
            "tests/sample_tests.cpp");
        StringBuilder json = new StringBuilder("[\n");
        for (int i = 0; i < sources.size(); i++) {
            String file = root.resolve(sources.get(i)).toString();
            json.append("  {\"directory\": \"").append(build).append("\", \"file\": \"").append(file)
                .append("\", \"command\": \"cl.exe /nologo /std:c++20 /I").append(root.resolve("include"))
                .append(" /DJAWATA_SAMPLE=1 /c ").append(file).append("\"}");
            json.append(i < sources.size() - 1 ? ",\n" : "\n");
        }
        json.append("]\n");
        try {
            Files.createDirectories(build);
            Files.writeString(build.resolve("compile_commands.json"), json.toString());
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
            if (workspace instanceof AutoCloseable closeable) {
                closeable.close();
            }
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
        } finally {
            gnu.delete();
            microsoft.delete();
        }
    }
}
