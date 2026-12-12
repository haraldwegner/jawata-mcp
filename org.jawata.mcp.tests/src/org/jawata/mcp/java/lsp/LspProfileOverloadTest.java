package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.core.IJdtService;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes 2d, decision 17 (Sprint 28i Stage 25): a hot method is opened at the overload the row names, never at the first method of its name.
 * A class with two overloads of one name is added to a copy of the debug fixture and a scripted profile tool ranks it.
 */
class LspProfileOverloadTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SOURCE = """
        package com.example.debug;

        public class Overloaded {
            public int pick(int value) { return value; }
            public String pick(String value) { return value; }
            public long single(long value) { return value; }
        }
        """;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private IJdtService modelWithOverloads() throws Exception {
        Path copy = helper.copyFixture("debug-target");
        Files.writeString(copy.resolve("src/main/java/com/example/debug/Overloaded.java"), SOURCE);
        JdtServiceImpl model = helper.disposeAfter(new JdtServiceImpl());
        model.loadProject(copy);
        return model;
    }

    /** The profile of one session whose single hot row names {@code symbol}. */
    private static JsonNode profileOf(IJdtService model, String symbol) throws Exception {
        ToolCalls script = new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                Object answer = "sample".equals(arguments.path("action").asText())
                    ? Map.of("artifactId", "a1")
                    : Map.of("totalSamples", 10, "totalMethods", 1, "rows", List.of(Map.of("symbol", symbol, "samples", 10)));
                return ToolResponse.success(answer, ResponseMeta.builder().build());
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
        ObjectNode params = JSON.createObjectNode().put("sessionId", "s1");
        return JSON.valueToTree(new LspProfile(script, CallerIdentity.editor("lsp-test"), () -> model).profile(params)).path("rows").path(0);
    }

    private static int zeroBasedLineOf(String declaration) {
        return (int) SOURCE.substring(0, SOURCE.indexOf(declaration)).chars().filter(c -> c == '\n').count();
    }

    @Test
    @DisplayName("a row naming the second overload by its parameter types opens the second overload")
    void theSecondOverloadIsOpenedWhenTheRowNamesItsParameterTypes() throws Exception {
        JsonNode row = profileOf(modelWithOverloads(), "com.example.debug.Overloaded#pick(java.lang.String)");

        assertTrue(row.path("location").path("uri").asText().endsWith("/com/example/debug/Overloaded.java"), row.toString());
        assertEquals(zeroBasedLineOf("String pick(String"), row.path("location").path("range").path("start").path("line").asInt(), row.toString());
        assertFalse(row.has("ambiguous"), "the parameter types choose one overload: " + row);
    }

    @Test
    @DisplayName("a row naming the first overload by its parameter types opens the first overload")
    void theFirstOverloadIsOpenedWhenTheRowNamesItsParameterTypes() throws Exception {
        JsonNode row = profileOf(modelWithOverloads(), "com.example.debug.Overloaded#pick(int)");

        assertEquals(zeroBasedLineOf("int pick(int"), row.path("location").path("range").path("start").path("line").asInt(), row.toString());
    }

    @Test
    @DisplayName("a row with no parameter types for an overloaded name lists every overload's place and says the choice is ambiguous")
    void anOverloadedNameWithoutParameterTypesIsAmbiguousAndListsEveryOverload() throws Exception {
        JsonNode row = profileOf(modelWithOverloads(), "com.example.debug.Overloaded#pick");

        assertFalse(row.has("location"), "no overload is chosen for the person: " + row);
        assertTrue(row.path("ambiguous").asBoolean(), row.toString());
        assertTrue(row.path("note").asText().contains("ambiguous"), row.toString());
        JsonNode places = row.path("locations");
        assertEquals(2, places.size(), row.toString());
        assertEquals(zeroBasedLineOf("int pick(int"), places.path(0).path("range").path("start").path("line").asInt(), row.toString());
        assertEquals(zeroBasedLineOf("String pick(String"), places.path(1).path("range").path("start").path("line").asInt(), row.toString());
    }

    @Test
    @DisplayName("a row for a method with one definition is opened as before")
    void aMethodWithOneDefinitionIsOpenedAsBefore() throws Exception {
        JsonNode row = profileOf(modelWithOverloads(), "com.example.debug.Overloaded#single");

        assertEquals(zeroBasedLineOf("long single(long"), row.path("location").path("range").path("start").path("line").asInt(), row.toString());
        assertFalse(row.has("ambiguous"), row.toString());
        assertFalse(row.has("locations"), row.toString());
    }
}
