package org.jawata.mcp.models;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i, R1.1 step 5.4-6: the projects a read-only language tool searched ride the answer's meta, and an answer that never had
 * them is byte for byte what it was.
 */
class ToolResponseSearchedTest {

    private static final ObjectMapper OM = new ObjectMapper();

    private static JsonNode asJson(ToolResponse response) {
        return OM.valueToTree(response);
    }

    @Test
    @DisplayName("a success answer given a searched map serializes it under meta.searched")
    void aSuccessAnswerCarriesWhatWasSearched() {
        ToolResponse response = ToolResponse.success(Map.of("matches", List.of()))
            .withSearched(Map.of("java", Map.of("projects", List.of("a"))));

        JsonNode projects = asJson(response).path("meta").path("searched").path("java").path("projects");

        assertAll(
            () -> assertTrue(projects.isArray(), "THE CLAIM: meta.searched.java.projects is on the wire: " + asJson(response)),
            () -> assertEquals(1, projects.size()),
            () -> assertEquals("a", projects.get(0).asText()));
    }

    @Test
    @DisplayName("an answer that never had it serializes with no searched key under meta")
    void anAnswerWithoutItHasNoKey() {
        ToolResponse response = ToolResponse.success(Map.of("x", 1), ResponseMeta.builder().totalCount(1).build());

        JsonNode meta = asJson(response).path("meta");

        assertAll(() -> assertEquals(1, meta.path("totalCount").asInt()), () -> assertFalse(meta.has("searched"), meta.toString()));
    }

    @Test
    @DisplayName("withSearched(null) and withSearched(Map.of()) set nothing: no meta is made and no key appears")
    void aNullOrEmptyMapSetsNothing() {
        ToolResponse none = ToolResponse.success(Map.of("x", 1)).withSearched(null);
        ToolResponse empty = ToolResponse.success(Map.of("x", 1)).withSearched(Map.of());

        assertAll(
            () -> assertFalse(asJson(none).path("meta").has("searched"), asJson(none).toString()),
            () -> assertFalse(asJson(empty).path("meta").has("searched"), asJson(empty).toString()),
            () -> assertFalse(asJson(empty).has("meta"), "no meta is made for an empty map: " + asJson(empty)));
    }

    @Test
    @DisplayName("an answer that already has steering keeps it and gains searched")
    void anAnswerWithSteeringKeepsItAndGainsSearched() {
        ToolResponse response = ToolResponse.success(Map.of("x", 1));
        response.applySteering("go on with a tool");

        response.withSearched(Map.of("java", Map.of("projects", List.of("p"))));

        JsonNode meta = asJson(response).path("meta");
        assertAll(
            () -> assertEquals("go on with a tool", meta.path("steering").asText()),
            () -> assertEquals("p", meta.path("searched").path("java").path("projects").get(0).asText()));
    }
}
