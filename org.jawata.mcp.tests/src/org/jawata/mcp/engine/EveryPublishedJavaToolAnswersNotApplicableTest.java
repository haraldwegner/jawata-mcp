package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.change.OperationRegistry;
import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.spi.lang.LoadedWorkspace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i, R1.1 stage 5 repair, finding 2 (M4): the applicability guard run over the engine's real published tool list, not over the
 * few tools a small engine holds. Every shipped tool whose published _meta carries jawata/code=java is driven through the registry with
 * no Java project bound; each must answer NOT_APPLICABLE with toolLanguages naming java and languagesHere empty. A tool that cannot be
 * driven is SKIPPED by name with its reason, and an unnamed skip fails the test.
 */
class EveryPublishedJavaToolAnswersNotApplicableTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @BeforeEach
    void noEngine() {
        EngineStateStandIn.reset();
    }

    @AfterEach
    void noEngineAgain() {
        EngineStateStandIn.reset();
    }

    @Test
    @DisplayName("every published Java tool that needs a project is answered NOT_APPLICABLE with no Java project, and the line accounts for all m tools")
    void everyPublishedJavaToolWithNoProjectIsNotApplicable() throws Exception {
        OperationRegistry operations = OperationRegistry.theRegistry();
        OperationRegistry.Snapshot borrowed = operations.snapshot();
        try {
            ToolRegistry registry = new ToolRegistry();
            InertShippedTools.tools().forEach(registry::register);
            EngineStateStandIn.stand(ProjectLoadingState.LOADED, null);
            registry.setLanguages(EveryPublishedJavaToolAnswersNotApplicableTest::javaBoundWithNoProject);

            List<String> javaTools = new ArrayList<>();
            for (Map<String, Object> definition : registry.getToolDefinitions()) {
                if ("java".equals(codeMark(definition))) {
                    javaTools.add(String.valueOf(definition.get("name")));
                }
            }
            int m = javaTools.size();

            List<String> checked = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            List<String> failures = new ArrayList<>();
            for (String name : javaTools) {
                Tool tool = registry.getTool(name).orElseThrow();
                if (!tool.requiresProject()) {
                    skip(skipped, name, "requiresProject() is false");
                    continue;
                }
                ObjectNode arguments = JSON.createObjectNode();
                String missing = fillRequired(tool.getInputSchema(), arguments);
                if (missing != null) {
                    skip(skipped, name, "cannot fill the required argument " + missing + " from its input schema");
                    continue;
                }
                checked.add(name);
                ToolResponse response = registry.callTool(name, arguments);
                JsonNode answer = JSON.valueToTree(response);
                JsonNode data = answer.path("data");
                if (!"NOT_APPLICABLE".equals(codeOf(answer))
                    || !textsOf(data.path("toolLanguages")).contains("java")
                    || !data.path("languagesHere").isArray() || data.path("languagesHere").size() != 0) {
                    failures.add(name + ": error.code=" + codeOf(answer) + " data=" + data);
                }
            }

            int n = checked.size();
            int k = skipped.size();
            String line = "CHECKED " + n + " of " + m + ", SKIPPED " + k + ": " + String.join(", ", skipped);
            System.out.println(line);
            assertEquals(m, n + k, line + " - every tool with jawata/code=java must be checked or skipped by name");
            assertTrue(failures.isEmpty(), line + " - not answered NOT_APPLICABLE with toolLanguages java and empty languagesHere: " + failures);
            for (String named : List.of("search_symbols", "find_references", "inspect")) {
                assertTrue(checked.contains(named), line + " - " + named + " must be among the driven tools");
            }
        } finally {
            operations.restore(borrowed);
        }
    }

    @Test
    @DisplayName("every tool that is read-only in effect answers an empty successful search with meta.searched.java naming the bound project")
    void everyReadOnlyInEffectToolNamesWhatItSearchedWhenItFindsNothing() throws Exception {
        OperationRegistry operations = OperationRegistry.theRegistry();
        OperationRegistry.Snapshot borrowed = operations.snapshot();
        try {
            EngineStateStandIn.stand(ProjectLoadingState.LOADED, null);
            List<String> unstamped = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            List<String> driven = new ArrayList<>();
            java.util.TreeSet<String> names = new java.util.TreeSet<>(
                org.jawata.mcp.tools.EveryReadOnlyLanguageToolIsInTheRegistrysReadOnlySetTest.READ_ONLY_IN_EFFECT);
            List<String> notDeclared = new ArrayList<>();
            for (String name : names) {
                Tool real = realTool(name);
                if (!real.stampsWhatItSearched(JSON.createObjectNode())) {
                    notDeclared.add(name);
                }
                ToolRegistry registry = new ToolRegistry();
                registry.register(emptyAnswerStandIn(name, real));
                registry.setLanguages(EveryPublishedJavaToolAnswersNotApplicableTest::javaBoundWithOneProject);
                ToolResponse response = registry.callTool(name, JSON.createObjectNode());
                if (!response.isSuccess()) {
                    skipped.add(name + " (the stand-in's call was refused: " + (response.getError() == null ? "?" : response.getError().getCode()) + ")");
                    continue;
                }
                driven.add(name);
                JsonNode projects = JSON.valueToTree(response).path("meta").path("searched").path("java").path("projects");
                if (!textsOf(projects).contains("app")) {
                    unstamped.add(name);
                }
            }
            System.out.println("DRIVEN " + driven.size() + " read-only-in-effect tools, SKIPPED " + skipped.size() + ": " + skipped);
            assertTrue(skipped.isEmpty(), "tools that could not be driven: " + skipped);
            assertTrue(notDeclared.isEmpty(),
                "read-only in effect, but the real tool does not declare stampsWhatItSearched for a plain call: " + notDeclared);
            assertTrue(unstamped.isEmpty(),
                "answered an empty successful search with no meta.searched.java.projects naming app: " + unstamped);
        } finally {
            operations.restore(borrowed);
        }
    }

    @Test
    @DisplayName("every other Java tool declares that it does not stamp what it searched, and find_quality_issue with baseline=save declares false and answers without meta.searched while baseline=diff stamps")
    void everyOtherJavaToolDoesNotStampAndABaselineSaveDoesNotEither() throws Exception {
        OperationRegistry operations = OperationRegistry.theRegistry();
        OperationRegistry.Snapshot borrowed = operations.snapshot();
        try {
            EngineStateStandIn.stand(ProjectLoadingState.LOADED, null);
            List<String> declaringWronglyTrue = new ArrayList<>();
            for (Tool tool : InertShippedTools.tools()) {
                if (tool.languages().contains("java")
                    && !org.jawata.mcp.tools.EveryReadOnlyLanguageToolIsInTheRegistrysReadOnlySetTest.READ_ONLY_IN_EFFECT.contains(tool.getName())
                    && tool.stampsWhatItSearched(JSON.createObjectNode())) {
                    declaringWronglyTrue.add(tool.getName());
                }
            }
            assertTrue(declaringWronglyTrue.isEmpty(), "Java tools that are not read-only in effect but declare true: " + declaringWronglyTrue);

            Tool quality = realTool("find_quality_issue");
            ObjectNode save = JSON.createObjectNode().put("baseline", "save");
            ObjectNode diff = JSON.createObjectNode().put("baseline", "diff");
            assertTrue(!quality.stampsWhatItSearched(save), "find_quality_issue with baseline=save writes a baseline, so it declares false");
            assertTrue(quality.stampsWhatItSearched(diff), "find_quality_issue with baseline=diff only reads, so it declares true");

            ToolRegistry registry = new ToolRegistry();
            registry.register(emptyAnswerStandIn("find_quality_issue", quality));
            registry.setLanguages(EveryPublishedJavaToolAnswersNotApplicableTest::javaBoundWithOneProject);
            ToolResponse saved = registry.callTool("find_quality_issue", save);
            assertTrue(saved.isSuccess(), "the stand-in's baseline=save call was refused");
            assertTrue(JSON.valueToTree(saved).path("meta").path("searched").isMissingNode(),
                "a baseline=save call answered with meta.searched: " + JSON.valueToTree(saved).path("meta"));
            ToolResponse diffed = registry.callTool("find_quality_issue", diff);
            assertTrue(diffed.isSuccess(), "the stand-in's baseline=diff call was refused");
            assertTrue(textsOf(JSON.valueToTree(diffed).path("meta").path("searched").path("java").path("projects")).contains("app"),
                "a baseline=diff call answered without meta.searched.java.projects naming app");
        } finally {
            operations.restore(borrowed);
        }
    }

    /** The shipped tool of the given name, as the product builds it. */
    private static Tool realTool(String name) {
        return InertShippedTools.tools().stream().filter(tool -> tool.getName().equals(name)).findFirst().orElseThrow();
    }

    /** A Java tool of the given name whose call succeeds and finds nothing; its declaration of stamping is the real tool's. */
    private static Tool emptyAnswerStandIn(String name, Tool real) {
        return new Tool() {
            @Override public boolean stampsWhatItSearched(JsonNode arguments) {
                return real.stampsWhatItSearched(arguments);
            }
            @Override public String getName() {
                return name;
            }
            @Override public String getDescription() {
                return "a stand-in under the real name " + name + " that finds nothing";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public Set<String> languages() {
                return Set.of("java");
            }
            @Override public ToolResponse execute(com.fasterxml.jackson.databind.JsonNode arguments) {
                return ToolResponse.success(Map.of("results", List.of()));
            }
        };
    }

    /** The bound languages with java bound and one project, app, in it. */
    private static BoundLanguages javaBoundWithOneProject() {
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new BoundLanguagesTest.StandProvider("java",
            BoundLanguagesTest.workspace(BoundLanguagesTest.project("app", java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "app"))), Set.of("x.build")));
        return BoundLanguages.over(board, null);
    }

    @Test
    @DisplayName("an unnamed skip fails the check: the helper that records a skip refuses an empty reason")
    void anUnnamedSkipFailsTheCheck() {
        AssertionError error = assertThrows(AssertionError.class, () -> requireReason("some_tool", ""));
        assertTrue(error.getMessage().contains("some_tool"), "the refusal names the skipped tool: " + error.getMessage());
    }

    /** The bound languages with java bound and no project in it: the state a Java-less engine answers from. */
    private static BoundLanguages javaBoundWithNoProject() {
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new BoundLanguagesTest.StandProvider("java", workspaceOf(), Set.of("x.build")));
        return BoundLanguages.over(board, null);
    }

    /** A workspace that holds no project; the verdict asks nothing else of it. */
    private static LoadedWorkspace workspaceOf() {
        return (LoadedWorkspace) Proxy.newProxyInstance(LoadedWorkspace.class.getClassLoader(), new Class<?>[] {LoadedWorkspace.class},
            (proxy, method, args) -> {
                if (method.getName().equals("projects")) {
                    return List.of();
                }
                throw new UnsupportedOperationException("a stand-in workspace answers only projects(), not " + method.getName());
            });
    }

    private static void skip(List<String> skipped, String name, String reason) {
        requireReason(name, reason);
        skipped.add(name + " (" + reason + ")");
    }

    /** A skip with no reason text is an unnamed skip, which fails the check. */
    private static void requireReason(String name, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new AssertionError(name + " was SKIPPED with no reason text");
        }
    }

    /** The jawata code mark of a published definition (its _meta's jawata/code), or null. */
    private static String codeMark(Map<String, Object> definition) {
        Object meta = definition.get("_meta");
        if (!(meta instanceof Map)) {
            return null;
        }
        Object code = ((Map<?, ?>) meta).get("jawata/code");
        return code == null ? null : String.valueOf(code);
    }

    private static String codeOf(JsonNode answer) {
        return answer.path("error").path("code").asText("");
    }

    private static List<String> textsOf(JsonNode array) {
        List<String> texts = new ArrayList<>();
        array.forEach(item -> texts.add(item.asText()));
        return texts;
    }

    /**
     * Fills each required property that {@code arguments} lacks, as the existing guard does. Returns the name of the first required
     * property the schema does not declare (the call cannot be built), or null when every required property is filled.
     */
    private static String fillRequired(Map<?, ?> schema, ObjectNode arguments) {
        Object required = schema.get("required");
        if (!(required instanceof Collection<?> names)) {
            return null;
        }
        Map<?, ?> properties = schema.get("properties") instanceof Map<?, ?> p ? p : Map.of();
        for (Object name : names) {
            String key = String.valueOf(name);
            if (arguments.has(key)) {
                continue;
            }
            if (!(properties.get(name) instanceof Map<?, ?> property)) {
                return key;
            }
            Object enumeration = property.get("enum");
            if (enumeration instanceof Collection<?> values && !values.isEmpty()) {
                arguments.put(key, String.valueOf(values.iterator().next()));
            } else if ("boolean".equals(property.get("type"))) {
                arguments.put(key, false);
            } else if ("integer".equals(property.get("type"))) {
                arguments.put(key, 1);
            } else if ("object".equals(property.get("type"))) {
                String nested = fillRequired(property, arguments.putObject(key));
                if (nested != null) {
                    return nested;
                }
            } else {
                arguments.put(key, "x");
            }
        }
        return null;
    }
}
