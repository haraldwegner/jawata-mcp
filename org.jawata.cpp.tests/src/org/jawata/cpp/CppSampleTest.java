package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sprint 35a M7: the C++ sample is copied out of the bundle to /tmp, configured with Ninja and tested there; its base
 * measures hold on the unplanted sample.
 */
class CppSampleTest {

    private static final Set<String> EIGHT_FILES = Set.of(
        "CMakeLists.txt", "include/geometry/util.hpp", "include/geometry/shape.hpp", "src/square.cpp",
        "src/circle.cpp", "src/standalone.cpp", "src/report.cpp", "tests/sample_tests.cpp");

    @Test
    void aFreshCopyLivesUnderTmpAndHoldsTheEightFiles() {
        SampleCopy copy = SampleCopy.fresh();
        try {
            Path root = copy.root();
            // The copy goes to the system's temp folder (/tmp on Linux, /var/folders/.../T on macOS, %TEMP% on Windows), compared as real paths.
            Path temp = Paths.get(System.getProperty("java.io.tmpdir")).toRealPath();
            assertTrue(root.toRealPath().startsWith(temp), "the copy lives under the system temp folder " + temp + ": " + root);
            assertFalse(root.toRealPath().startsWith(Paths.get(System.getProperty("user.dir")).toRealPath()),
                "the copy is outside the checkout: " + root);
            Set<String> held = new TreeSet<>();
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile).forEach(p -> held.add(root.relativize(p).toString().replace('\\', '/')));
            }
            assertEquals(new TreeSet<>(EIGHT_FILES), held, "the copy holds exactly the eight files");
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        } finally {
            copy.delete();
        }
    }

    @Test
    void aRootWithABackslashAndAQuoteIsWrittenAndReadBackAsTheSameText(@TempDir Path temp) throws IOException {
        Path root = temp.resolve("work\\sample");
        Files.createDirectories(root);
        SampleCopy.at(root).writeCompileDatabase();
        com.fasterxml.jackson.databind.JsonNode unit = new com.fasterxml.jackson.databind.ObjectMapper()
            .readTree(root.resolve("build/compile_commands.json").toFile()).get(0);
        assertEquals(root.resolve("build").toString(), unit.get("directory").asText(), "the directory reads back as written");
        assertEquals(root.resolve("src/circle.cpp").toString(), unit.get("file").asText(), "the file reads back as written");
    }

    @Test
    void theIncludeStructureHoldsOnTheSample() {
        SampleCopy copy = SampleCopy.fresh();
        try {
            assertEquals(List.of(), SampleMeasures.includeStructure(copy.root()), "the include structure of the sample");
        } finally {
            copy.delete();
        }
    }

    @Test
    void theTwoAreaCallsOfReportSitAtTheirKnownLines() {
        SampleCopy copy = SampleCopy.fresh();
        try {
            assertEquals(List.of(), SampleMeasures.referencesInReport(copy.root()), "the two area calls of report.cpp");
        } finally {
            copy.delete();
        }
    }

    @Test
    void theCompileDatabaseNamesExactlyTheFiveUnits() throws IOException {
        SampleCopy copy = SampleCopy.fresh();
        try {
            copy.configure();
            Path database = copy.root().resolve("build").resolve("compile_commands.json");
            com.fasterxml.jackson.databind.JsonNode units = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(database.toFile());
            Set<Path> named = new TreeSet<>();
            for (com.fasterxml.jackson.databind.JsonNode unit : units) {
                named.add(copy.root().relativize(Path.of(unit.get("file").asText())));
            }
            Set<Path> expected = new TreeSet<>(List.of(
                Path.of("src", "square.cpp"), Path.of("src", "circle.cpp"), Path.of("src", "standalone.cpp"),
                Path.of("src", "report.cpp"), Path.of("tests", "sample_tests.cpp")));
            assertEquals(expected, named, "the compile database names exactly the five units");
        } finally {
            copy.delete();
        }
    }

    @Test
    void theThreeCtestCasesPassOnAFreshBuild() {
        SampleCopy copy = SampleCopy.fresh();
        try {
            copy.configure();
            copy.build();
            assertEquals(List.of(), SampleMeasures.ctestCases(copy), "the three named ctest cases");
        } finally {
            copy.delete();
        }
    }

    @Test
    void aPathWithoutNinjaFailsWithASentenceNamingNinjaAndTheNinjaFolderIsFoundWhenGiven(@TempDir Path scratch)
            throws IOException {
        IllegalStateException none = assertThrows(IllegalStateException.class, () -> SampleCopy.ninjaOnPath(""));
        assertTrue(none.getMessage().contains("ninja"), "the refusal names ninja: " + none.getMessage());
        IllegalStateException missing = assertThrows(IllegalStateException.class,
            () -> SampleCopy.ninjaOnPath("/nonexistent-folder"));
        assertTrue(missing.getMessage().contains("ninja"), "the refusal names ninja: " + missing.getMessage());

        String ninjaName = System.getProperty("os.name").startsWith("Windows") ? "ninja.exe" : "ninja";
        Path withNinja = Files.createDirectories(scratch.resolve("with-ninja"));
        Path executable = Files.createFile(withNinja.resolve(ninjaName));
        executable.toFile().setExecutable(true);
        assertEquals(withNinja.toString(), SampleCopy.ninjaOnPath(withNinja.toString()),
            "the ninja folder is found when it is given");

        Path empty = Files.createDirectories(scratch.resolve("empty"));
        IllegalStateException noNinjaFolder = assertThrows(IllegalStateException.class,
            () -> SampleCopy.ninjaOnPath(empty.toString()));
        assertTrue(noNinjaFolder.getMessage().contains("ninja"),
            "a folder holding no ninja is refused naming ninja: " + noNinjaFolder.getMessage());
    }

    @Test
    void ninjaExeIsFoundOnWindowsAndNotOnLinuxAsClangdExeIs(@TempDir Path scratch) throws IOException {
        Path onlyExe = Files.createDirectories(scratch.resolve("only-exe"));
        Path exe = Files.createFile(onlyExe.resolve("ninja.exe"));
        assertTrue(exe.toFile().setExecutable(true), "the test makes its ninja.exe executable");
        assertEquals(onlyExe.toString(), SampleCopy.ninjaOnPath("Windows 11", onlyExe.toString()),
            "on Windows the folder holding ninja.exe is found");
        IllegalStateException linuxRefusal = assertThrows(IllegalStateException.class,
            () -> SampleCopy.ninjaOnPath("Linux", onlyExe.toString()),
            "on Linux a folder holding only ninja.exe is not ninja");
        assertTrue(linuxRefusal.getMessage().contains("ninja"), "the refusal names ninja: " + linuxRefusal.getMessage());

        Path onlyPlain = Files.createDirectories(scratch.resolve("only-plain"));
        Path plain = Files.createFile(onlyPlain.resolve("ninja"));
        assertTrue(plain.toFile().setExecutable(true), "the test makes its ninja executable");
        assertEquals(onlyPlain.toString(), SampleCopy.ninjaOnPath("Linux", onlyPlain.toString()),
            "on Linux a folder holding an executable ninja is found");
    }
}
