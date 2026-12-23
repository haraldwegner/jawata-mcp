package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.jawata.cpp.CppProvider;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a arch-8 slice B: a rename made through the engine and undone through the engine restores the old name,
 * with the Java provider alone bound (the control) and with the Java and the C++ providers both bound.
 *
 * <p>Modelled on CppLanguageBoundTest (the engine assembled over a FakeHost, providers bound on its whiteboard) and on
 * RenameSymbolToolTest (the simple-maven fixture loaded as a copy, HelloWorld.java at line 5, column 13).</p>
 */
class CppBesideJavaChangeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JawataEngine engine;
    private JdtServiceImpl service;
    private Path helloWorldFile;

    @BeforeEach
    void assembleOverAHostAndLoadTheJavaFixture() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
        service = helper.loadProject("simple-maven");
        helloWorldFile = helper.getFixturePath("simple-maven").resolve("src/main/java/com/example/HelloWorld.java");
    }

    @AfterEach
    void stopTheEngine() {
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    @Test
    void javaAloneUndoesARename() throws Exception {
        engine.whiteboard().bindProvider(new JavaProvider(() -> service));
        assertRenameIsUndone();
    }

    @Test
    void javaBesideCppUndoesTheSameRename() throws Exception {
        engine.whiteboard().bindProvider(new JavaProvider(() -> service));
        engine.whiteboard().bindProvider(new CppProvider());
        assertRenameIsUndone();
    }

    /** Renames HelloWorld to Greeting through the engine, undoes the rename through the engine, and checks the name is back. */
    private void assertRenameIsUndone() throws Exception {
        ObjectNode rename = JSON.createObjectNode();
        rename.put("filePath", helloWorldFile.toString());
        rename.put("line", 5);
        rename.put("column", 13);
        rename.put("newName", "Greeting");
        ToolResponse renamed = engine.api().tools().callTool("rename_symbol", rename);
        assertTrue(renamed.isSuccess(), "the rename must succeed; got: " + renamed.getError());
        Object undoChangeId = ((Map<?, ?>) renamed.getData()).get("undoChangeId");
        assertTrue(undoChangeId != null, "the rename must answer an undo handle");

        JsonNode undo = JSON.valueToTree(Map.of("action", "undo", "undoChangeId", undoChangeId.toString()));
        ToolResponse undone = engine.api().tools().callTool("refactoring", undo);
        assertTrue(undone.isSuccess(), "the undo must succeed; got: " + undone.getError());
        assertTrue(Files.exists(helloWorldFile), "the undo must restore HelloWorld.java");
        assertEquals(true, Files.readString(helloWorldFile).contains("class HelloWorld"),
            "the undo must restore the old class name");
    }
}
