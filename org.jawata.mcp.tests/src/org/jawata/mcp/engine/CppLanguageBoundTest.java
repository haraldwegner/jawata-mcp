package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.cpp.CppProvider;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.execution.RoleTools;
import org.jawata.mcp.java.JavaProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 35a M6: a bound C++ language shows in what the engine reports about its languages and in the rendered
 * editing rule the studio hook reads, and the rendered rule names C++'s extensions and its free rule.
 */
class CppLanguageBoundTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String EXPECTED_CPP = "{\"version\":1,\"editors\":[\"Edit\",\"MultiEdit\",\"NotebookEdit\",\"Write\"],"
        + "\"languages\":[{\"language\":\"cpp\",\"extensions\":[\".cc\",\".cpp\",\".cxx\",\".h\",\".hh\",\".hpp\",\".hxx\",\"CMakeLists.txt\",\"compile_commands.json\"],"
        + "\"ownEditor\":\"FREE\",\"ownReaders\":\"FREE\",\"shellWritesWatched\":false}]}";

    private static final String EXPECTED_BOTH = "{\"version\":1,\"editors\":[\"Edit\",\"MultiEdit\",\"NotebookEdit\",\"Write\"],"
        + "\"languages\":[{\"language\":\"cpp\",\"extensions\":[\".cc\",\".cpp\",\".cxx\",\".h\",\".hh\",\".hpp\",\".hxx\",\"CMakeLists.txt\",\"compile_commands.json\"],"
        + "\"ownEditor\":\"FREE\",\"ownReaders\":\"FREE\",\"shellWritesWatched\":false},"
        + "{\"language\":\"java\",\"extensions\":[\".classpath\",\".java\",\"MANIFEST.MF\",\"build.gradle\",\"pom.xml\"],"
        + "\"ownEditor\":\"AUTHORING_ONLY\",\"ownReaders\":\"THROUGH_JAWATA\",\"shellWritesWatched\":true}]}";

    @TempDir
    Path scratch;

    private FakeHost host;
    private JawataEngine engine;

    @BeforeEach
    void assembleOverAHostThatServesNoJava() {
        host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
    }

    @AfterEach
    void stopTheEngine() {
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    private Map<?, ?> healthData() throws Exception {
        JsonNode arguments = JSON.readTree("{}");
        return (Map<?, ?>) engine.api().tools().callTool("health_check", arguments).getData();
    }

    @Test
    void healthCheckListsCppWhileItIsBoundAndNotAfterItIsUnbound() throws Exception {
        CppProvider provider = new CppProvider();
        engine.whiteboard().bindProvider(provider);
        assertEquals(List.of("cpp"), healthData().get("languages"));
        engine.whiteboard().unbindProvider(provider);
        assertEquals(List.of(), healthData().get("languages"));
    }

    @Test
    void healthCheckRendersCppsExtensionsAndFreeRuleExactly() throws Exception {
        engine.whiteboard().bindProvider(new CppProvider());
        assertEquals(EXPECTED_CPP, String.valueOf(healthData().get("editingRules")));
    }

    @Test
    void theRenderedRuleWithCppAndJavaIsExactlyTheExpectedText() {
        String rendered = new RoleTools(List.of(new JavaProvider(() -> null), new CppProvider())).render();
        assertEquals(EXPECTED_BOTH, rendered);
    }

    @Test
    void theRenderedRuleNamesCppsDotCppExtensionAndItsFreeRule() {
        String rendered = new RoleTools(List.of(new JavaProvider(() -> null), new CppProvider())).render();
        assertTrue(rendered.contains("{\"language\":\"cpp\",\"extensions\":["), "the rendered rule has no cpp language entry: " + rendered);
        assertTrue(rendered.contains("\".cpp\""), "the rendered cpp entry has no .cpp extension: " + rendered);
        assertTrue(rendered.contains("\"ownEditor\":\"FREE\""), "the rendered cpp entry is not the free rule: " + rendered);
    }
}
