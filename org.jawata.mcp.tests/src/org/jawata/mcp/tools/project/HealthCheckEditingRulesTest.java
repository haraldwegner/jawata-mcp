package org.jawata.mcp.tools.project;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.ShippedTools;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.execution.RoleTools;
import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.ProviderContext;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The health_check answer carries the editing rules rendered over the providers bound on the board at each call (sprint 35a, M2b call):
 * one string, read live like the other neutral ports, and equal to what {@link RoleTools#render()} gives for those providers.
 */
class HealthCheckEditingRulesTest {

    private static final ProviderContext CONTEXT = new ProviderContext() {
        @Override
        public Reconciler reconciler() {
            return null;
        }

        @Override
        public WorkspaceWrites writes() {
            return WorkspaceWrites.DIRECT;
        }
    };

    /** The health_check tool as production builds it, over the board's providers. */
    private static Tool healthCheck(EngineWhiteboard board) {
        ShippedTools.Built built = ShippedTools.neutral(InertShippedTools.wiring(new ToolRegistry()),
            ProviderPorts.over(board, CONTEXT));
        return built.tools().stream().filter(tool -> "health_check".equals(tool.getName())).findFirst().orElseThrow();
    }

    /** The data map of one answer of the tool. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Tool tool) {
        ToolResponse response = tool.execute(new ObjectMapper().createObjectNode());
        assertTrue(response.isSuccess(), String.valueOf(response));
        return (Map<String, Object>) response.getData();
    }

    @Test
    void withTheJavaProviderBoundTheEditingRulesAreTheRenderOverIt() {
        EngineWhiteboard board = new EngineWhiteboard();
        LanguageProvider javaProvider = new JavaProvider(() -> null);
        board.bindProvider(javaProvider);
        List<LanguageProvider> providers = List.of(javaProvider);

        assertEquals(new RoleTools(providers).render(), data(healthCheck(board)).get("editingRules"));
    }

    @Test
    void withNoProviderBoundTheFieldIsPresentAndIsTheRenderOverNone() {
        EngineWhiteboard board = new EngineWhiteboard();
        Map<String, Object> data = data(healthCheck(board));

        assertEquals(new RoleTools(List.of()).render(), data.get("editingRules"));
        assertEquals(List.of(), data.get("languages"));
    }

    @Test
    void aProviderBoundAfterTheFirstAnswerShowsInTheNextAnswerOfTheSameTool() {
        EngineWhiteboard board = new EngineWhiteboard();
        Tool tool = healthCheck(board);
        Object before = data(tool).get("editingRules");
        LanguageProvider javaProvider = new JavaProvider(() -> null);
        board.bindProvider(javaProvider);
        Object after = data(tool).get("editingRules");

        assertEquals(new RoleTools(List.of()).render(), before);
        assertEquals(new RoleTools(List.of(javaProvider)).render(), after);
    }

    @Test
    void theEditingRulesAreAStringNotANestedMap() {
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new JavaProvider(() -> null));

        Object rules = data(healthCheck(board)).get("editingRules");
        assertTrue(rules instanceof String, "editingRules must be a String, was " + rules);
    }
}
