package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The public door to the absolute places a call names. */
class CallPlacesTest {

    @Test
    void anAbsoluteFilePathIsReturned() throws Exception {
        JsonNode arguments = new ObjectMapper().readTree("{\"filePath\":\"/x/a/Scratch.java\"}");
        assertEquals(List.of(Path.of("/x/a/Scratch.java")), CallPlaces.absolute(arguments));
    }

    @Test
    void aRelativeFilePathIsNotReturned() throws Exception {
        JsonNode arguments = new ObjectMapper().readTree("{\"filePath\":\"relative/Scratch.java\"}");
        assertEquals(List.of(), CallPlaces.absolute(arguments));
    }

    @Test
    void nullArgumentsGiveAnEmptyList() {
        assertEquals(List.of(), CallPlaces.absolute(null));
    }
}
