package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The unit list of a compile_commands.json: entries, relative files, named-twice units, and the three refusals. */
class CompileDatabaseTest {

    private Path folder;

    @BeforeEach
    void setUp() throws IOException {
        folder = Files.createTempDirectory("jawata-cdb-").toRealPath();
    }

    @AfterEach
    void tearDown() throws IOException {
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private Path database(String json) throws IOException {
        Path file = folder.resolve("compile_commands.json");
        Files.writeString(file, json);
        return file;
    }

    @Test
    void anEntryWithCommandAndAnEntryWithArgumentsEachGiveTheirUnit() throws IOException {
        Path file = database("[{\"directory\":\"/p\",\"file\":\"/p/src/a.cpp\",\"command\":\"c++ -c /p/src/a.cpp\"},"
            + "{\"directory\":\"/p\",\"file\":\"/p/src/b.cpp\",\"arguments\":[\"c++\",\"-c\",\"/p/src/b.cpp\"]}]");

        assertEquals(List.of(Path.of("/p/src/a.cpp").toAbsolutePath(), Path.of("/p/src/b.cpp").toAbsolutePath()),
            CompileDatabase.read(file).units());
    }

    @Test
    void aRelativeFileIsResolvedAgainstItsDirectoryAndAnAbsoluteOneStays() throws IOException {
        Path file = database("[{\"directory\":\"/p\",\"file\":\"src/c.cpp\",\"command\":\"x\"},"
            + "{\"directory\":\"/p\",\"file\":\"/abs/d.cpp\",\"command\":\"x\"}]");

        assertEquals(List.of(Path.of("/p/src/c.cpp").toAbsolutePath(), Path.of("/abs/d.cpp").toAbsolutePath()),
            CompileDatabase.read(file).units());
    }

    @Test
    void aUnitNamedTwiceAppearsOnceAndTheOrderOfTheFileIsKept() throws IOException {
        Path file = database("[{\"directory\":\"/p\",\"file\":\"src/a.cpp\",\"command\":\"x\"},"
            + "{\"directory\":\"/p\",\"file\":\"src/b.cpp\",\"command\":\"x\"},"
            + "{\"directory\":\"/p\",\"file\":\"/p/src/a.cpp\",\"command\":\"x\"}]");

        assertEquals(List.of(Path.of("/p/src/a.cpp").toAbsolutePath(), Path.of("/p/src/b.cpp").toAbsolutePath()),
            CompileDatabase.read(file).units());
    }

    @Test
    void aMissingFileRefusesWithTheSentence() {
        Path missing = folder.resolve("absent.json");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
            () -> CompileDatabase.read(missing).units());

        assertEquals("No compile database at " + missing.toAbsolutePath() + ".", refused.getMessage());
    }

    @Test
    void aJsonObjectRefusesWithTheSentence() throws IOException {
        Path file = database("{\"file\":\"/p/a.cpp\"}");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
            () -> CompileDatabase.read(file).units());

        assertEquals(file.toAbsolutePath() + " is not a compile database: it must be a JSON array of entries.",
            refused.getMessage());
    }

    @Test
    void anEntryWithoutFileRefusesNamingItsIndex() throws IOException {
        Path file = database("[{\"directory\":\"/p\",\"file\":\"/p/a.cpp\",\"command\":\"x\"},"
            + "{\"directory\":\"/p\",\"command\":\"x\"}]");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
            () -> CompileDatabase.read(file).units());

        assertEquals("Entry 1 of " + file.toAbsolutePath() + " has no file.", refused.getMessage());
    }
}
