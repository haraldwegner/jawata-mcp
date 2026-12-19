package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.jawata.standin.FakeLanguageProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * THE GUARD TEST of R1.1 stage 5.4 (spec measure 4, design 5.4 section 11): every tool the engine publishes that names a language and
 * needs a project is answered NOT_APPLICABLE by the engine's one check in ToolRegistry#dispatch. RED until step 5.4-4 installs it:
 * today a language tool with no project answers PROJECT_NOT_LOADED and a file under no project NOT_A_JAVA_PROJECT, and nothing stamps
 * meta.searched.
 *
 * <p>FIXTURE: FakeLanguageProvider#language() is "fake" and its fake_echo declares no language, so the registry holds no
 * provider tool with languages()=={"java"}; the tools checked are the ones the engine itself holds (read from the registry, never
 * listed). For the one-project state the stand-in is wrapped under the name "java" (FakeLanguageProvider is not edited). For the stamp a
 * stand-in search_symbols (languages {"java"}) is registered, as the existing tests do.</p>
 */
class EveryLanguageToolAnswersNotApplicableTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    /** The argument names access.ToolPaths reads as a place (its PATH_KEYS, package-private, copied here). */
    private static final List<String> PLACE_KEYS = List.of("file_path", "filePath", "path", "notebook_path", "projectPath", "cwd",
        "workingDirectory", "directory", "dir", "file", "root", "folder", "boardFile", "logFile", "alarmFile", "hsErrFile", "corePath",
        "execFile", "classFile", "launcherPath", "iniPath", "workspaceArea", "configArea");

    @TempDir
    Path scratch;

    private JawataEngine engine;
    private LanguageProvider bound;
    private Path projectRoot;
    private Path outsideFile;

    /** The stand-in language under the name "java", with one project at the given root. */
    private record JavaWithOneProject(FakeLanguageProvider inner, Path projectRoot) implements LanguageProvider, ToolSource {
        @Override
        public String language() {
            return "java";
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            return inner.verdict(context);
        }

        @Override
        public ChangePaths paths(ProviderContext context) {
            return inner.paths(context);
        }

        @Override
        public SymbolAnchors anchors(ProviderContext context) {
            return inner.anchors(context);
        }

        @Override
        public Optional<TestRuntime> tests(ProviderContext context) {
            return inner.tests(context);
        }

        @Override
        public List<Tool> tools(ToolNeeds needs) {
            return inner.tools(needs);
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            LoadedWorkspace.ProjectInfo info = new LoadedWorkspace.ProjectInfo("proj", projectRoot, "maven", 1, 1, 0, 0, Instant.EPOCH, "proj");
            return Optional.of((LoadedWorkspace) Proxy.newProxyInstance(LoadedWorkspace.class.getClassLoader(), new Class<?>[] {LoadedWorkspace.class},
                (proxy, method, args) -> "projects".equals(method.getName()) ? List.of(info) : method.invoke(LoadedWorkspace.NONE, args)));
        }
    }

    @BeforeEach
    void assembleTheEngine() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
        EngineState.current().booted();
        projectRoot = Files.createDirectories(scratch.resolve("R"));
        Path outside = Files.createDirectories(scratch.resolve("outside"));
        outsideFile = Files.writeString(outside.resolve("Other.java"), "class Other {}");
    }

    @AfterEach
    void stopTheEngine() {
        if (bound != null) {
            engine.whiteboard().unbindProvider(bound);
        }
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    private void bindTheOneProject() {
        bound = new JavaWithOneProject(new FakeLanguageProvider(), projectRoot);
        engine.whiteboard().bindProvider(bound);
    }

    private JsonNode call(String tool, JsonNode arguments) throws Exception {
        ToolResponse response = engine.api().tools().callTool(tool, arguments);
        return JSON.valueToTree(response);
    }

    private static String codeOf(JsonNode answer) {
        return answer.path("error").path("code").asText("");
    }

    /** The tools of the engine's own registry that name a language and need a project. */
    private List<Tool> languageToolsThatNeedAProject() {
        ToolRegistry registry = engine.getToolRegistry();
        List<Tool> tools = new ArrayList<>();
        for (String name : new TreeSet<>(registry.getToolNames())) {
            Tool tool = registry.getTool(name).orElseThrow();
            if (!tool.languages().isEmpty() && tool.requiresProject()) {
                tools.add(tool);
            }
        }
        return tools;
    }

    private static List<String> textsOf(JsonNode array) {
        List<String> texts = new ArrayList<>();
        array.forEach(item -> texts.add(item.asText()));
        return texts;
    }

    @Test
    @DisplayName("5.4-3 (1): with no Java project, every tool that names a language and needs a project answers NOT_APPLICABLE, toolLanguages its languages, languagesHere []")
    void noProjectAnswersNotApplicable() throws Exception {
        List<Tool> tools = languageToolsThatNeedAProject();
        assertTrue(tools.size() > 0, "the engine's registry holds no tool that names a language and needs a project: 0 checked");

        List<String> failures = new ArrayList<>();
        for (Tool tool : tools) {
            JsonNode answer = call(tool.getName(), JSON.createObjectNode());
            List<String> wanted = new TreeSet<>(tool.languages()).stream().toList();
            if (!"NOT_APPLICABLE".equals(codeOf(answer))
                || !wanted.equals(textsOf(answer.path("data").path("toolLanguages")))
                || !answer.path("data").path("languagesHere").isArray() || answer.path("data").path("languagesHere").size() != 0) {
                failures.add(tool.getName() + ": error.code=" + codeOf(answer) + " data.toolLanguages=" + answer.path("data").path("toolLanguages")
                    + " data.languagesHere=" + answer.path("data").path("languagesHere"));
            }
        }
        assertTrue(failures.isEmpty(), "CHECKED " + tools.size() + " tools; " + failures.size() + " were not answered NOT_APPLICABLE with toolLanguages and an empty languagesHere: " + failures);
    }

    @Test
    @DisplayName("5.4-3 (2): with one project at R and an existing file outside R under the tool's place key, data.reason is OUTSIDE_EVERY_PROJECT_OF_LANGUAGE")
    void aFileOutsideTheProjectIsOutsideEveryProject() throws Exception {
        bindTheOneProject();
        List<Tool> tools = languageToolsThatNeedAProject();
        assertTrue(tools.size() > 0, "the engine's registry holds no tool that names a language and needs a project: 0 checked");

        List<String> failures = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> refused = new ArrayList<>();
        int checked = 0;
        for (Tool tool : tools) {
            String key = placeKeyOf(tool);
            if (key == null) {
                skipped.add(tool.getName());
                continue;
            }
            checked++;
            JsonNode answer = call(tool.getName(), withRequired(tool, JSON.createObjectNode().put(key, outsideFile.toString())));
            if ("INVALID_PARAMETER".equals(codeOf(answer))) {
                refused.add(tool.getName() + " (its schema fill is still refused: " + answer.path("error").path("message").asText("") + ")");
                continue;
            }
            if (!"OUTSIDE_EVERY_PROJECT_OF_LANGUAGE".equals(answer.path("data").path("reason").asText(""))) {
                failures.add(tool.getName() + "(" + key + "): error.code=" + codeOf(answer) + " data.reason=" + answer.path("data").path("reason")
                    + " error.message=" + answer.path("error").path("message").asText(""));
            }
        }
        assertTrue(checked > 0, "CHECKED " + checked + " tools, SKIPPED " + skipped.size() + " for lacking a place key " + skipped);
        assertTrue(failures.isEmpty() && refused.isEmpty(), "CHECKED " + checked + " tools, SKIPPED " + skipped.size() + " for lacking a place key " + skipped
            + "; " + failures.size() + " were not answered OUTSIDE_EVERY_PROJECT_OF_LANGUAGE: " + failures
            + "; " + refused.size() + " refused by the schema fill, named: " + refused);
    }

    /** The arguments the schema requires besides the place, filled with the first enum value or a plain value of the declared type. */
    private static com.fasterxml.jackson.databind.node.ObjectNode withRequired(Tool tool, com.fasterxml.jackson.databind.node.ObjectNode arguments) {
        fillRequired(tool.getInputSchema(), arguments);
        return arguments;
    }

    /** Fills each required property of {@code schema} that {@code arguments} lacks; an object-typed one is filled from its own required list. */
    private static void fillRequired(Map<?, ?> schema, com.fasterxml.jackson.databind.node.ObjectNode arguments) {
        Object required = schema.get("required");
        Object properties = schema.get("properties");
        if (required instanceof java.util.Collection<?> names && properties instanceof Map<?, ?> props) {
            for (Object name : names) {
                if (arguments.has(String.valueOf(name)) || !(props.get(name) instanceof Map<?, ?> property)) {
                    continue;
                }
                Object enumeration = property.get("enum");
                if (enumeration instanceof java.util.Collection<?> values && !values.isEmpty()) {
                    arguments.put(String.valueOf(name), String.valueOf(values.iterator().next()));
                } else if ("boolean".equals(property.get("type"))) {
                    arguments.put(String.valueOf(name), false);
                } else if ("integer".equals(property.get("type"))) {
                    arguments.put(String.valueOf(name), 1);
                } else if ("object".equals(property.get("type"))) {
                    fillRequired(property, arguments.putObject(String.valueOf(name)));
                } else {
                    arguments.put(String.valueOf(name), "x");
                }
            }
        }
    }

    private static String placeKeyOf(Tool tool) {
        Object properties = tool.getInputSchema().get("properties");
        if (properties instanceof Map<?, ?> map) {
            for (String key : PLACE_KEYS) {
                if (map.containsKey(key)) {
                    return key;
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("5.4-3 (3): search_symbols with no match over R carries meta.searched.java.projects equal to [R's key]")
    void aSearchWithNoMatchStampsTheProjectsSearched() throws Exception {
        bindTheOneProject();
        engine.getToolRegistry().register(new Tool() {
            @Override public String getName() {
                return "search_symbols";
            }
            @Override public String getDescription() {
                return "a stand-in for the Java symbol search: finds nothing";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public Set<String> languages() {
                return Set.of("java");
            }
            @Override public boolean stampsWhatItSearched(JsonNode arguments) {
                return true;
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("matches", List.of()));
            }
        });

        JsonNode answer = call("search_symbols", JSON.createObjectNode().put("query", "NoSuchSymbolAnywhere"));

        JsonNode projects = answer.path("meta").path("searched").path("java").path("projects");
        assertEquals(List.of("proj"), textsOf(projects), "meta.searched.java.projects of the answer: " + answer.path("meta") + " (error.code=" + codeOf(answer) + ")");
    }

    @Test
    @DisplayName("5.4-3 control (green today): a tool that names no language (files, hire, health_check) never answers NOT_APPLICABLE with no project")
    void aToolWithNoLanguageIsNeverNotApplicable() throws Exception {
        ToolRegistry registry = engine.getToolRegistry();
        int checked = 0;
        for (String name : List.of("files", "hire", "health_check")) {
            Tool tool = registry.getTool(name).orElseThrow(() -> new AssertionError(name + " is not in the registry"));
            assertTrue(tool.languages().isEmpty(), name + " names a language: " + tool.languages());
            checked++;
            assertFalse("NOT_APPLICABLE".equals(codeOf(call(name, JSON.createObjectNode()))), name + " answered NOT_APPLICABLE although it names no language");
        }
        assertEquals(3, checked, "tools checked");
    }

    @Test
    @DisplayName("5.4-3 control (green today): a tool that needs no project (load_project, the runtime tools) is never answered NOT_APPLICABLE for lacking one")
    void aToolThatNeedsNoProjectIsNeverNotApplicable() throws Exception {
        ToolRegistry registry = engine.getToolRegistry();
        // the engine holds no such tool without a Java provider (load_project is the Java provider's): a stand-in of that kind stands for it
        registry.register(new Tool() {
            @Override public String getName() {
                return "stand_in_runtime_tool";
            }
            @Override public String getDescription() {
                return "a stand-in for a tool that names Java and needs no project";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public Set<String> languages() {
                return Set.of("java");
            }
            @Override public boolean requiresProject() {
                return false;
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("ran", true));
            }
        });
        List<String> names = new ArrayList<>();
        for (String name : new TreeSet<>(registry.getToolNames())) {
            Tool tool = registry.getTool(name).orElseThrow();
            if (!tool.languages().isEmpty() && !tool.requiresProject()) {
                names.add(name);
            }
        }
        assertTrue(names.size() > 0, "the engine's registry holds no tool that names a language and needs no project: 0 checked");
        for (String name : names) {
            JsonNode arguments = "load_project".equals(name)
                ? JSON.createObjectNode().put("projectPath", scratch.resolve("no-such-folder").toString())
                : JSON.createObjectNode().put("action", "no_such_action_for_the_guard_test");
            assertFalse("NOT_APPLICABLE".equals(codeOf(call(name, arguments))), name + " answered NOT_APPLICABLE although it needs no project (" + names.size() + " checked)");
        }
    }
}
