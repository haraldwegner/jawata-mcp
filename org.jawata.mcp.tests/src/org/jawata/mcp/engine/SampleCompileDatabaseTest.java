package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * SampleCompileDatabase#json is read as a JSON list of five compile units, for a Windows root, a root with a quote, and an ordinary root.
 * Phase 0: the first two are red against the current glue, which writes the paths without escaping.
 */
class SampleCompileDatabaseTest {

    private static final List<String> SOURCES = List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp",
        "src/standalone.cpp", "tests/sample_tests.cpp");

    private static void assertUnitsOf(Path root) throws Exception {
        JsonNode entries = new ObjectMapper().readTree(SampleCompileDatabase.json(root));
        assertTrue(entries.isArray(), "the database is a JSON array: " + entries);
        assertEquals(SOURCES.size(), entries.size());
        for (int i = 0; i < SOURCES.size(); i++) {
            JsonNode entry = entries.get(i);
            String file = root.resolve(SOURCES.get(i)).toString();
            assertEquals(root.resolve("build").toString(), entry.get("directory").asText());
            assertEquals(file, entry.get("file").asText());
            assertEquals("c++ -std=c++20 -I" + root.resolve("include") + " -c " + file, entry.get("command").asText());
        }
    }

    @Test
    void aWindowsRootGivesAListOfFiveUnitsThatParses() throws Exception {
        assertUnitsOf(Path.of("C:\\Users\\runneradmin\\AppData\\Local\\Temp\\jawata-rename-tool-1"));
    }

    @Test
    void aRootWithABackslashASpaceAndANonAsciiLetterGivesAListOfFiveUnitsThatParses() throws Exception {
        assertUnitsOf(Path.of("C:\\Users\\Zoe M\u00fcller\\work dir"));
    }

    @Test
    void anOrdinaryRootGivesAListOfFiveUnitsThatParses() throws Exception {
        assertUnitsOf(Path.of("/tmp/jawata-sample-root"));
    }
}
