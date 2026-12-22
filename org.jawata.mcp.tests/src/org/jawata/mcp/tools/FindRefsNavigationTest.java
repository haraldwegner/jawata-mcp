package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.NavigationAnswer;
import org.jawata.spi.lang.SymbolNavigation.ReferenceKind;
import org.jawata.spi.lang.SymbolNavigation.SymbolHit;
import org.jawata.spi.lang.SymbolNavigation.SymbolQuery;
import org.junit.jupiter.api.Test;

/** The neutral find_references: its languages, its routing, and how one call is handed to the navigations that answer its kind. */
class FindRefsNavigationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A navigation with canned reference answers; it records every kind and argument map it was asked. */
    static final class StubNavigation implements SymbolNavigation {
        private final String language;
        private final Set<ReferenceKind> kinds;
        private final NavigationAnswer answer;
        final List<ReferenceKind> askedKinds = new ArrayList<>();
        final List<Map<String, Object>> askedArguments = new ArrayList<>();

        StubNavigation(String language, Set<ReferenceKind> kinds, NavigationAnswer answer) {
            this.language = language;
            this.kinds = kinds;
            this.answer = answer;
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public List<SymbolHit> search(SymbolQuery query) {
            return List.of();
        }

        @Override
        public Optional<SymbolHit> definition(String address, String projectKey) {
            return Optional.empty();
        }

        @Override
        public Set<ReferenceKind> referenceKinds() {
            return kinds;
        }

        @Override
        public NavigationAnswer references(ReferenceKind kind, Map<String, Object> arguments) {
            askedKinds.add(kind);
            askedArguments.add(arguments);
            return answer;
        }
    }

    private static NavigationAnswer success(Object data) {
        return new NavigationAnswer(true, data, null, null);
    }

    private static NavigationAnswer refusal(String code) {
        return new NavigationAnswer(false, null, null, new NavigationAnswer.Error(code, "refused " + code, null, null, null));
    }

    private static FindRefsTool toolWith(StubNavigation... navigations) {
        return new FindRefsTool(() -> null, () -> List.<SymbolNavigation>of(navigations));
    }

    private static JsonNode call(String kind, String query) {
        ObjectNode node = MAPPER.createObjectNode();
        if (kind != null) {
            node.put("kind", kind);
        }
        if (query != null) {
            node.put("query", query);
        }
        return node;
    }

    @Test
    void noAnsweringNavigationMakesTheToolRoutedAndNotApplicable() {
        FindRefsTool tool = new FindRefsTool(() -> null, List::of);

        assertTrue(tool.languages().isEmpty(), "no navigation answers, so no language is named");
        assertTrue(tool.routedThroughProviders(), "the find tool is routed through the providers");

        Optional<ToolApplicability.Held> held = new ToolApplicability(() -> BoundLanguages.over(new EngineWhiteboard(), null))
            .judge(tool, MAPPER.createObjectNode());
        assertTrue(held.isPresent(), "a routed tool with no answering language is judged, not run");
        ToolResponse refusal = held.get().refusal(tool).orElseThrow();
        assertEquals("NOT_APPLICABLE", refusal.getError().getCode());
        assertEquals("NO_ANSWERING_LANGUAGE", ((Map<?, ?>) refusal.getData()).get("reason"));
    }

    @Test
    void languagesAreThoseOfTheNavigationsThatAnswerAReferenceKind() {
        StubNavigation silent = new StubNavigation("a", Set.of(), refusal("X"));
        StubNavigation answering = new StubNavigation("b", Set.of(ReferenceKind.REFERENCES), success(Map.of()));

        assertEquals(Set.of("b"), toolWith(silent, answering).languages());
    }

    @Test
    void theCallIsHandedToTheNavigationAsAMapWithItsKindAndTheQueryAliasAsSymbol() {
        Map<String, Object> data = Map.of("found", "yes");
        StubNavigation navigation = new StubNavigation("java", Set.of(ReferenceKind.REFERENCES), success(data));

        ToolResponse response = toolWith(navigation).execute(call("references", "a.B#c"));

        assertEquals(List.of(ReferenceKind.REFERENCES), navigation.askedKinds);
        Map<String, Object> handed = navigation.askedArguments.get(0);
        assertEquals("references", handed.get("kind"));
        assertEquals("a.B#c", handed.get("symbol"));
        assertTrue(response.isSuccess(), "the canned success answer comes back as a success");
        assertEquals(data, response.getData());
    }

    @Test
    void theFirstSuccessWinsInNavigationOrder() {
        StubNavigation refuses = new StubNavigation("first", Set.of(ReferenceKind.REFERENCES), refusal("FIRST"));
        StubNavigation succeeds = new StubNavigation("second", Set.of(ReferenceKind.REFERENCES), success(Map.of("from", "second")));

        ToolResponse response = toolWith(refuses, succeeds).execute(call("references", "a.B#c"));

        assertTrue(response.isSuccess());
        assertEquals(Map.of("from", "second"), response.getData(), "the second navigation's data, since the first refused");

        StubNavigation firstOk = new StubNavigation("first", Set.of(ReferenceKind.REFERENCES), success(Map.of("from", "first")));
        StubNavigation secondOk = new StubNavigation("second", Set.of(ReferenceKind.REFERENCES), success(Map.of("from", "second")));

        ToolResponse both = toolWith(firstOk, secondOk).execute(call("references", "a.B#c"));

        assertEquals(Map.of("from", "first"), both.getData(), "both succeed, so the first navigation's data");
    }

    @Test
    void whenEveryNavigationRefusesTheFirstRefusalIsAnswered() {
        StubNavigation first = new StubNavigation("first", Set.of(ReferenceKind.REFERENCES), refusal("FIRST"));
        StubNavigation second = new StubNavigation("second", Set.of(ReferenceKind.REFERENCES), refusal("SECOND"));

        ToolResponse response = toolWith(first, second).execute(call("references", "a.B#c"));

        assertFalse(response.isSuccess());
        assertEquals("FIRST", response.getError().getCode());
    }

    @Test
    void anUnknownKindIsAParameterErrorWithTheOldText() {
        StubNavigation navigation = new StubNavigation("java", Set.of(ReferenceKind.REFERENCES), success(Map.of()));

        ToolResponse response = toolWith(navigation).execute(call("bogus", "a.B#c"));

        assertEquals("INVALID_PARAMETER", response.getError().getCode());
        assertTrue(response.getError().getMessage().contains(
            "Unknown kind 'bogus'. Allowed: [references, implementations, method_references]"),
            "the message: " + response.getError().getMessage());
        assertTrue(navigation.askedKinds.isEmpty(), "no navigation is asked for an unknown kind");
    }

    @Test
    void aBlankKindIsAParameterError() {
        StubNavigation navigation = new StubNavigation("java", Set.of(ReferenceKind.REFERENCES), success(Map.of()));

        ToolResponse response = toolWith(navigation).execute(call(null, "a.B#c"));

        assertEquals("INVALID_PARAMETER", response.getError().getCode());
        assertTrue(response.getError().getMessage().contains("kind is required"), response.getError().getMessage());
    }

    @Test
    void aKindNoNavigationAnswersIsAParameterErrorNamingTheKind() {
        StubNavigation implementsOnly = new StubNavigation("java", Set.of(ReferenceKind.IMPLEMENTATIONS), success(Map.of()));

        ToolResponse response = toolWith(implementsOnly).execute(call("references", "a.B#c"));

        assertEquals("INVALID_PARAMETER", response.getError().getCode());
        assertTrue(response.getError().getMessage().contains("references"), response.getError().getMessage());
    }
}
