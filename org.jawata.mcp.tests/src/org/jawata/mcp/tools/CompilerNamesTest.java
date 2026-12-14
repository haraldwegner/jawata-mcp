package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28h-bugfixes 2e W14 (D13 item 6): whether a full name of a brief's instruction is there, asked through the engine's inspect tool. The
 * inspect tool here is a stand-in that answers as the real one does for four types: a class {@code org.x.Sub} that declares {@code own},
 * extends {@code org.x.Base} (which declares {@code inherited}) and implements {@code org.x.Marker} (which declares {@code fromInterface});
 * and {@code org.x.Odd}, whose members can be read and whose hierarchy cannot.
 */
class CompilerNamesTest {

    private static Map<String, Object> named(String name) {
        return Map.of("name", name, "qualifiedName", name);
    }

    /** The stand-in inspect tool: type_members and type_hierarchy for the four types, SYMBOL_NOT_FOUND for any other. */
    private static ToolRegistry aRegistryThatKnowsFourTypes() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "inspect";
            }

            @Override
            public String getDescription() {
                return "a stand-in for the engine's inspect tool";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                String type = arguments.path("typeName").asText("");
                boolean members = "type_members".equals(arguments.path("kind").asText(""));
                Map<String, List<String>> declared = Map.of("org.x.Sub", List.of("own"), "org.x.Base", List.of("inherited"),
                    "org.x.Marker", List.of("fromInterface"), "org.x.Odd", List.of("only"));
                if (!declared.containsKey(type)) {
                    return ToolResponse.error("SYMBOL_NOT_FOUND", "Symbol not found: Type '" + type + "' resolves in no loaded project.", "search for it");
                }
                if (members) {
                    return ToolResponse.success(Map.of("methods", declared.get(type).stream().map(name -> Map.of("name", name)).toList(), "fields", List.of()));
                }
                if ("org.x.Odd".equals(type)) {
                    return ToolResponse.error("INTERNAL_ERROR", "the hierarchy could not be computed", "try again");
                }
                return ToolResponse.success("org.x.Sub".equals(type)
                    ? Map.of("superclasses", List.of(named("java.lang.Object"), named("org.x.Base")), "interfaces", List.of(named("org.x.Marker")))
                    : Map.of("superclasses", List.of(named("java.lang.Object")), "interfaces", List.of()));
            }
        });
        return registry;
    }

    @Test
    @DisplayName("2e W14: a type the compiler does not find is named with the compiler's own words; a member is there when its type declares it or a class or interface above it does; a member none of them has is named")
    void aNameIsThereWhenItsTypeOrATypeAboveItDeclaresIt() {
        Function<String, Optional<String>> missing = CompilerNames.missingBy(aRegistryThatKnowsFourTypes(), Optional.empty());

        assertAll(
            () -> assertTrue(missing.apply("org.x.Gone").orElse("").startsWith("the compiler finds no type org.x.Gone (Symbol not found"),
                "a type the compiler does not find was not named: " + missing.apply("org.x.Gone")),
            () -> assertTrue(missing.apply("org.x.Gone#any").orElse("").startsWith("the compiler finds no type org.x.Gone")),
            () -> assertEquals(Optional.empty(), missing.apply("org.x.Sub")),
            () -> assertEquals(Optional.empty(), missing.apply("org.x.Sub#own")),
            () -> assertEquals(Optional.empty(), missing.apply("org.x.Sub#own(int, java.lang.String)"), "a member named with its parameters was not found"),
            () -> assertEquals(Optional.empty(), missing.apply("org.x.Sub#inherited"), "a member of the class above was read as missing"),
            () -> assertEquals(Optional.empty(), missing.apply("org.x.Sub#fromInterface"), "a member of an interface above was read as missing"),
            () -> assertEquals(Optional.of("the type org.x.Sub has no member named gone, and no type above it has one"), missing.apply("org.x.Sub#gone")));
    }

    @Test
    @DisplayName("2e W14: where the compiler cannot say, nothing is said: a type whose hierarchy cannot be read, and an engine without an inspect tool")
    void whereTheCompilerCannotSayNothingIsSaid() {
        Function<String, Optional<String>> missing = CompilerNames.missingBy(aRegistryThatKnowsFourTypes(), Optional.empty());

        assertAll(
            () -> assertEquals(Optional.empty(), missing.apply("org.x.Odd#only"), "CONTROL: a declared member of that type was read as missing"),
            () -> assertEquals(Optional.empty(), missing.apply("org.x.Odd#gone"), "a member was called missing although the types above could not be read"),
            () -> assertEquals(Optional.empty(), CompilerNames.missingBy(new ToolRegistry(), Optional.empty()).apply("org.x.Gone"),
                "an engine without an inspect tool called a name missing"),
            () -> assertEquals(Optional.empty(), CompilerNames.missingBy(null, Optional.empty()).apply("org.x.Gone")));
    }
}
