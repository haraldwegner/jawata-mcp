package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The absolute places a call names, read with the keys ToolPaths already keeps. */
class ToolPathsAbsolutePlacesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path ROOT = Path.of("").toAbsolutePath().getRoot();

    private static JsonNode json(String text) throws Exception {
        return MAPPER.readTree(text);
    }

    @Test
    void anAbsoluteFilePathIsReturned() {
        Path file = ROOT.resolve("x/a/Scratch.java");
        var arguments = MAPPER.createObjectNode();
        arguments.put("filePath", file.toString());
        assertEquals(List.of(file), ToolPaths.absolutePlacesOf(arguments));
    }

    @Test
    void aRelativeFilePathIsNotReturned() throws Exception {
        assertEquals(List.of(), ToolPaths.absolutePlacesOf(json("{\"filePath\":\"relative/Scratch.java\"}")));
    }

    @Test
    void anAbsolutePathUnderScopeFilePathIsReturned() {
        Path file = ROOT.resolve("x/b/Scratch.java");
        var arguments = MAPPER.createObjectNode();
        arguments.putObject("scope").put("filePath", file.toString());
        assertEquals(List.of(file), ToolPaths.absolutePlacesOf(arguments));
    }

    @Test
    void theAbsoluteEntriesOfAListKeyAreReturned() {
        Path file = ROOT.resolve("x/c/A.java");
        var arguments = MAPPER.createObjectNode();
        var list = arguments.putArray("filePaths");
        list.add(file.toString());
        list.add("relative/B.java");
        assertEquals(List.of(file), ToolPaths.absolutePlacesOf(arguments));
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
