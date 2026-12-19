package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.jawata.mcp.change.OperationRegistry;
import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A TOOL DECLARES THE LANGUAGES ITS ANSWER CONCERNS, AND REQUIRES A PROJECT UNLESS IT SAYS IT DOES NOT (R1.1, stage 5.4, step 1).
 *
 * <p>The tools are read from the engine's own registry, built the way {@code EveryToolSaysWhetherItIsJavaTest} builds it, never from
 * a list of names kept here.</p>
 */
class ToolDeclaresItsLanguagesTest {

    private static final Set<String> JAVA = Set.of("java");

    /** The registry of the shipped tools, handed to {@code read}; the process-wide operation registry is borrowed and returned. */
    private static void withTheShippedTools(Consumer<ToolRegistry> read) {
        OperationRegistry operations = OperationRegistry.theRegistry();
        OperationRegistry.Snapshot borrowed = operations.snapshot();
        try {
            ToolRegistry registry = new ToolRegistry();
            InertShippedTools.tools().forEach(registry::register);
            read.accept(registry);
        } finally {
            operations.restore(borrowed);
        }
    }

    /** Every registered tool, read back through the registry by its published name. */
    private static List<Tool> registered(ToolRegistry registry) {
        List<Tool> tools = new ArrayList<>();
        for (String name : registry.getToolNames()) {
            tools.add(registry.getTool(name).orElseThrow());
        }
        return tools;
    }

    private static List<Tool> ofClass(ToolRegistry registry, Class<? extends Tool> type) {
        List<Tool> found = registered(registry).stream().filter(type::isInstance).toList();
        assertFalse(found.isEmpty(), type.getSimpleName() + " is a shipped tool");
        return found;
    }

    @Test
    @DisplayName("of every published tool, answersAboutJava() is exactly: languages() is not empty")
    void answersAboutJavaIsWhatLanguagesSays() {
        withTheShippedTools(registry -> {
            for (Tool tool : registered(registry)) {
                assertEquals(!tool.languages().isEmpty(), tool.answersAboutJava(), tool.getName());
            }
        });
    }

    @Test
    @DisplayName("the six tools that answer about Java without being built on the Java model, and every AbstractTool, declare {java}")
    void theSixAndEveryAbstractToolDeclareJava() {
        withTheShippedTools(registry -> {
            for (Class<? extends Tool> type : List.of(CompileWorkspaceTool.class, GetDiagnosticsTool.class, LoadProjectTool.class,
                    RefactoringTool.class, RefreshWorkspaceTool.class, RunTestsTool.class, AbstractTool.class)) {
                for (Tool tool : ofClass(registry, type)) {
                    assertEquals(JAVA, tool.languages(), tool.getName() + " is a " + type.getSimpleName());
                }
            }
        });
    }

    @Test
    @DisplayName("project and hire declare no language")
    void projectAndHireDeclareNone() {
        withTheShippedTools(registry -> {
            for (Class<? extends Tool> type : List.of(ProjectTool.class, HireTool.class)) {
                for (Tool tool : ofClass(registry, type)) {
                    assertEquals(Set.of(), tool.languages(), tool.getName());
                }
            }
        });
    }

    @Test
    @DisplayName("a tool that overrides nothing declares no language, requires a project and answers nothing about Java")
    void aTypeThatOverridesNothingHasTheDefaults() {
        Tool plain = new Tool() {
            @Override public String getName() { return "stand_in_plain"; }
            @Override public String getDescription() { return "overrides nothing"; }
            @Override public Map<String, Object> getInputSchema() { return Map.of("type", "object"); }
            @Override public ToolResponse execute(JsonNode arguments) { return null; }
        };

        assertEquals(Set.of(), plain.languages());
        assertTrue(plain.requiresProject());
        assertFalse(plain.answersAboutJava());
    }

    @Test
    @DisplayName("load_project, debug and profile do not require a loaded project")
    void loadProjectDebugAndProfileRequireNoProject() {
        withTheShippedTools(registry -> {
            for (Class<? extends Tool> type : List.of(LoadProjectTool.class, DebugTool.class, ProfileTool.class)) {
                for (Tool tool : ofClass(registry, type)) {
                    assertFalse(tool.requiresProject(), tool.getName());
                }
            }
        });
    }

    @Test
    @DisplayName("the published jawata/code meta of every tool is \"java\" exactly when its languages() holds java")
    @SuppressWarnings("unchecked")
    void thePublishedMarkFollowsTheDeclaredLanguages() {
        withTheShippedTools(registry -> {
            List<Map<String, Object>> definitions = registry.getToolDefinitions();
            assertFalse(definitions.isEmpty());
            for (Map<String, Object> definition : definitions) {
                String name = (String) definition.get("name");
                Map<String, Object> meta = (Map<String, Object>) definition.get("_meta");
                Object mark = meta == null ? null : meta.get("jawata/code");
                boolean declaresJava = registry.getTool(name).orElseThrow().languages().contains("java");
                assertEquals(declaresJava ? "java" : null, mark, name);
            }
        });
    }
}
