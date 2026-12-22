package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.Test;

class ToolApplicabilityTest {

    private static final JsonNode ARGUMENTS = new ObjectMapper().createObjectNode();

    /** A judge over the languages bound on an empty board: no provider answers and no project is bound. */
    private static ToolApplicability applicability() {
        return new ToolApplicability(() -> BoundLanguages.over(new EngineWhiteboard(), null));
    }

    private static Tool tool(String name, boolean routed, Set<String> languages) {
        return new Tool() {
            @Override
            public String getName() {
                return name;
            }

            @Override
            public String getDescription() {
                return "test double";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of();
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of());
            }

            @Override
            public Set<String> languages() {
                return languages;
            }

            @Override
            public boolean routedThroughProviders() {
                return routed;
            }
        };
    }

    @Test
    void aRoutedToolWithNoAnsweringProviderAnswersNotApplicable() {
        Tool routed = tool("routed_thing", true, Set.of());
        Optional<ToolApplicability.Held> held = applicability().judge(routed, ARGUMENTS);

        assertTrue(held.isPresent(), "a routed tool with no answering provider is judged, not run");
        ToolResponse refusal = held.get().refusal(routed).orElseThrow();
        assertEquals("NOT_APPLICABLE", refusal.getError().getCode());
        assertEquals("NO_ANSWERING_LANGUAGE", ((Map<?, ?>) refusal.getData()).get("reason"));
    }

    @Test
    void aToolThatIsNotRoutedAndNamesNoLanguageIsNeverAsked() {
        Tool plain = tool("plain_thing", false, Set.of());
        assertTrue(applicability().judge(plain, ARGUMENTS).isEmpty());
    }

    @Test
    void aRoutedToolWithAnAnsweringLanguageTakesTheExistingPath() {
        Tool plain = tool("java_thing", false, Set.of("java"));
        Tool routed = tool("java_thing", true, Set.of("java"));

        Optional<ToolApplicability.Held> plainHeld = applicability().judge(plain, ARGUMENTS);
        Optional<ToolApplicability.Held> routedHeld = applicability().judge(routed, ARGUMENTS);

        assertEquals(plainHeld.isPresent(), routedHeld.isPresent());
        assertEquals(
            plainHeld.flatMap(h -> h.refusal(plain)).map(r -> r.getError().getCode()),
            routedHeld.flatMap(h -> h.refusal(routed)).map(r -> r.getError().getCode()));
    }
}
