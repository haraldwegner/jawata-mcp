package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The absolute places a call names, read with the keys ToolPaths already keeps. */
class ToolPathsAbsolutePlacesTest {

    private static JsonNode json(String text) throws Exception {
        return new ObjectMapper().readTree(text);
    }

    @Test
    void anAbsoluteFilePathIsReturned() throws Exception {
        assertEquals(List.of(Path.of("/x/a/Scratch.java")),
                ToolPaths.absolutePlacesOf(json("{\"filePath\":\"/x/a/Scratch.java\"}")));
    }

    @Test
    void aRelativeFilePathIsNotReturned() throws Exception {
        assertEquals(List.of(), ToolPaths.absolutePlacesOf(json("{\"filePath\":\"relative/Scratch.java\"}")));
    }

    @Test
    void anAbsolutePathUnderScopeFilePathIsReturned() throws Exception {
        assertEquals(List.of(Path.of("/x/b/Scratch.java")),
                ToolPaths.absolutePlacesOf(json("{\"scope\":{\"filePath\":\"/x/b/Scratch.java\"}}")));
    }

    @Test
    void theAbsoluteEntriesOfAListKeyAreReturned() throws Exception {
        assertEquals(List.of(Path.of("/x/c/A.java")),
                ToolPaths.absolutePlacesOf(json("{\"filePaths\":[\"/x/c/A.java\",\"relative/B.java\"]}")));
    }

    @Test
    void argumentsNamingNoPathGiveAnEmptyList() throws Exception {
        assertEquals(List.of(), ToolPaths.absolutePlacesOf(json("{\"query\":\"Foo\"}")));
    }

    @Test
    void nullArgumentsGiveAnEmptyList() {
        assertEquals(List.of(), ToolPaths.absolutePlacesOf(null));
    }
}
