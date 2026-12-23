package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.change.OperationRegistry;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.engine.EngineEnvironment;
import org.jawata.mcp.engine.JawataEngine;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.fixtures.StubTool;
import org.jawata.mcp.knowledge.EmbeddingServiceTestHooks;
import org.jawata.standin.FakeLanguageProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * EVERY TOOL SAYS WHETHER ITS ANSWER CONCERNS JAVA CODE, AND {@code tools/list} SHOWS IT (28hb-292, step E5a).
 *
 * <p>The studio's door must know per tool whether the tool needs the engine that holds the window's Java, and the engine owns that
 * fact: {@code _meta "jawata/code": "java"} on a Java tool and nothing on the others. The 34 tools a Java provider publishes are
 * Java by what they are built on, so no list of their names is kept; the five that name no language but answer about Java code
 * ({@code get_diagnostics}, {@code compile_workspace}, {@code run_tests}, {@code refresh_workspace}, {@code refactoring}) say it
 * themselves. {@code project} carries no mark: only its actions list, add and remove are Java, which the registry decides per action.
 * The other sixteen carry no mark.</p>
 *
 * <p>Nothing here starts an agent: the registry is built in-process from the shipped tools with nothing behind them, and the engine
 * is assembled in-process over a fake host, which starts no agent program.</p>
 */
class EveryToolSaysWhetherItIsJavaTest {

    private static final String KEY = "jawata/code";

    private static final Set<String> NEUTRAL_THAT_ANSWER_ABOUT_JAVA =
        Set.of("get_diagnostics", "compile_workspace", "run_tests", "refresh_workspace", "refactoring");

    /**
     * The same five without run_tests and without get_diagnostics and compile_workspace: on an engine where no provider answers tests, run_tests
     * renders no language and carries no mark (M3); on an engine with no language, get_diagnostics and compile_workspace render their languages
     * from the providers that answer, so they carry no mark either (M4, plan step M4).
     */
    private static final Set<String> NEUTRAL_THAT_ANSWER_ABOUT_JAVA_WITH_NO_TEST_LANGUAGE =
        Set.of("refresh_workspace", "refactoring");

    private static final Set<String> NOT_JAVA = Set.of("health_check", "field", "hire", "hire_wait", "team", "plan_steps",
        "plan_board", "files", "lookup", "git", "publish", "shell", "shell_wait", "brains", "experience");

    /** The tools of a list that carry the mark, by name; the mark must read exactly "java". */
    @SuppressWarnings("unchecked")
    private static Set<String> marked(List<Map<String, Object>> definitions) {
        Set<String> names = new LinkedHashSet<>();
        for (Map<String, Object> definition : definitions) {
            Map<String, Object> meta = (Map<String, Object>) definition.get("_meta");
            Object mark = meta == null ? null : meta.get(KEY);
            if (mark != null) {
                assertEquals("java", mark, definition.get("name") + " carries a mark that is not \"java\"");
                names.add((String) definition.get("name"));
            }
        }
        return names;
    }

    private static Set<String> namesOf(List<Map<String, Object>> definitions) {
        Set<String> names = new LinkedHashSet<>();
        definitions.forEach(definition -> names.add((String) definition.get("name")));
        return names;
    }

    @Test
    @DisplayName("of the 55 shipped tools exactly 39 are marked java: the five neutral ones named, not project, none of the other fifteen")
    void thirtyNineOfTheFiftyFiveShippedToolsAreMarked() {
        // BORROW AND RETURN: registering publishes into the process-wide operation registry (see ReadOnlyHintAnnotationTest).
        OperationRegistry operations = OperationRegistry.theRegistry();
        OperationRegistry.Snapshot borrowed = operations.snapshot();
        try {
            ToolRegistry registry = new ToolRegistry();
            InertShippedTools.tools().forEach(registry::register);
            List<Map<String, Object>> definitions = registry.getToolDefinitions();
            Set<String> marked = marked(definitions);

            assertEquals(55, definitions.size(), "the set the count is made on: the 21 neutral tools and the 34 of the Java provider");
            assertEquals(39, marked.size(), "marked: " + marked);
            assertFalse(marked.contains("project"), "project is the Project Manager's record, not Java: its record actions are not Java, so it carries no mark");
            for (String name : NEUTRAL_THAT_ANSWER_ABOUT_JAVA) {
                assertTrue(marked.contains(name), name + " names no language but answers about Java code: it must be marked");
            }
            for (String name : NOT_JAVA) {
                assertTrue(namesOf(definitions).contains(name), name + " is a shipped tool");
                assertFalse(marked.contains(name), name + " is not about Java code: it must carry no mark");
            }
        } finally {
            operations.restore(borrowed);
        }
    }

    @Test
    @DisplayName("the project entry of tools/list carries no jawata/code mark: only its actions list, add and remove are about Java, and the registry decides those per action")
    void theProjectEntryOfToolsListCarriesNoMark() {
        OperationRegistry operations = OperationRegistry.theRegistry();
        OperationRegistry.Snapshot borrowed = operations.snapshot();
        try {
            ToolRegistry registry = new ToolRegistry();
            InertShippedTools.tools().forEach(registry::register);
            List<Map<String, Object>> definitions = registry.getToolDefinitions();

            assertTrue(namesOf(definitions).contains("project"), "project is a shipped tool");
            assertFalse(marked(definitions).contains("project"), "the project entry carries the mark java");
        } finally {
            operations.restore(borrowed);
        }
    }

    @Test
    @DisplayName("a tool built on the Java model is marked; a neutral tool outside the five is not")
    void aJavaModelToolIsMarkedAndAPlainNeutralToolIsNot() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new AbstractTool(() -> null) {
            @Override public String getName() { return "stub_java_model_tool"; }
            @Override public String getDescription() { return "a tool over the Java model"; }
            @Override public Map<String, Object> getInputSchema() { return new LinkedHashMap<>(Map.of("type", "object")); }
        });
        registry.register(StubTool.named("stub_plain_neutral"));

        Set<String> marked = marked(registry.getToolDefinitions());

        assertEquals(Set.of("stub_java_model_tool"), marked);
    }

    @Test
    @DisplayName("an engine that serves no Java marks exactly the two that answer about Java code with no language bound (get_diagnostics and compile_workspace render their languages from the providers that answer, plan step M4; run_tests from those that answer tests, M3), and a tool of another language is not marked")
    void anEngineWithoutJavaMarksTheSixAndNotAnotherLanguagesTool(@TempDir Path scratch) {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        JawataEngine engine = JawataEngine.assemble(host);
        try {
            List<Map<String, Object>> neutral = engine.api().tools().getToolDefinitions();
            assertEquals(23, neutral.size(), "the tools that name no language: the 21 and search_symbols and find_references, built neutral in M2");
            assertEquals(NEUTRAL_THAT_ANSWER_ABOUT_JAVA_WITH_NO_TEST_LANGUAGE, marked(neutral));

            FakeLanguageProvider language = new FakeLanguageProvider();
            engine.whiteboard().bindProvider(language);
            List<Map<String, Object>> withLanguage = engine.api().tools().getToolDefinitions();
            assertTrue(namesOf(withLanguage).contains("fake_echo"), "the other language's tool is published");
            assertEquals(NEUTRAL_THAT_ANSWER_ABOUT_JAVA_WITH_NO_TEST_LANGUAGE, marked(withLanguage), "a tool of a language that is not Java is no Java tool");
            engine.whiteboard().unbindProvider(language);
        } finally {
            engine.stop();
            EngineEnvironment.hostedBy(null, null);
            ResidentDegradationTestHooks.clear();
            EmbeddingServiceTestHooks.forgetTheSharedService();
        }
    }
}
