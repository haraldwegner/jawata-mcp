package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jawata.cpp.CppProvider;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The C++ rename through the engine's one rename_symbol, called by name: a rename that breaks the compile is refused and the files
 * are byte-identical, a rename that compiles is kept, and the routing refusals and the published list hold.
 */
class CppRenameToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The four files the rename of Shape::area touches. */
    private static final String[] FOUR = {
        "include/geometry/shape.hpp", "src/circle.cpp", "src/report.cpp", "src/square.cpp"
    };

    private static final String SHAPE = "include/geometry/shape.hpp";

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

    private static Path copySample() throws IOException {
        Bundle bundle = FrameworkUtil.getBundle(CppProvider.class);
        if (bundle == null) {
            throw new IllegalStateException("the sample is read only inside the framework: CppProvider has no bundle");
        }
        Enumeration<URL> entries = bundle.findEntries("/sample", "*", true);
        if (entries == null) {
            throw new IllegalStateException("the bundle holds no /sample folder");
        }
        Path root = Files.createTempDirectory(Paths.get("/tmp"), "jawata-rename-tool-");
        String marker = "/sample/";
        while (entries.hasMoreElements()) {
            URL url = entries.nextElement();
            String path = url.getPath();
            int at = path.indexOf(marker);
            if (at < 0) {
                continue;
            }
            String relative = path.substring(at + marker.length());
            if (relative.isEmpty() || relative.endsWith("/")) {
                continue;
            }
            Path target = root.resolve(relative);
            Files.createDirectories(target.getParent());
            try (InputStream in = url.openStream()) {
                Files.copy(in, target);
            }
        }
        writeCompileDatabase(root);
        return root;
    }

    /** The compile database, written by hand as SampleCopy#writeCompileDatabase does: no cmake, no ninja. */
    private static void writeCompileDatabase(Path root) throws IOException {
        Path build = root.resolve("build");
        List<String> sources = List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp", "src/standalone.cpp",
            "tests/sample_tests.cpp");
        StringBuilder json = new StringBuilder("[\n");
        for (int i = 0; i < sources.size(); i++) {
            String file = root.resolve(sources.get(i)).toString();
            json.append("  {\"directory\": \"").append(build).append("\", \"file\": \"").append(file)
                .append("\", \"command\": \"c++ -std=c++20 -I").append(root.resolve("include")).append(" -c ")
                .append(file).append("\"}");
            json.append(i < sources.size() - 1 ? ",\n" : "\n");
        }
        json.append("]\n");
        Files.createDirectories(build);
        Files.writeString(build.resolve("compile_commands.json"), json.toString());
    }

    /** The copied sample's project loaded in the one provider that is bound to the engine, so the engine's C++ owner holds it. */
    private CppProvider boundProvider;
    private String boundKey;

    private void bindOpened(Path root) throws Exception {
        CppProvider provider = new CppProvider();
        engine.whiteboard().bindProvider(provider);
        boundProvider = provider;
        ObjectNode arguments = JSON.createObjectNode().put("action", "add").put("projectPath", root.toString());
        var answer = engine.api().tools().callTool("project", arguments);
        assertTrue(answer.isSuccess(), "the project tool loads the copied sample; got: " + answer.getError());
        boundKey = String.valueOf(((Map<?, ?>) answer.getData()).get("projectKey"));
    }

    /** The teardown order of CppToolsOverSampleTest#close: unbind the provider, remove the project, then delete the copy. */
    private void release(Path root) throws Exception {
        if (boundKey != null) {
            ObjectNode arguments = JSON.createObjectNode().put("action", "remove").put("projectKey", boundKey);
            var removed = engine.api().tools().callTool("project", arguments);
            assertTrue(removed.isSuccess(), "the project tool removes the copied sample; got: " + removed.getError());
            boundKey = null;
        }
        if (boundProvider != null) {
            engine.whiteboard().unbindProvider(boundProvider);
            boundProvider = null;
        }
        awaitNoClangdOf(root);
        deleteTree(root);
        assertFalse(Files.exists(root), "the copied sample is gone after the test");
    }

    /** Waits up to ten seconds for no clangd whose command line holds the sample root; fails naming each survivor. */
    private static void awaitNoClangdOf(Path root) throws InterruptedException {
        String needle = root.toString();
        long deadline = System.currentTimeMillis() + 10_000;
        List<String> alive;
        while (true) {
            alive = ProcessHandle.allProcesses()
                .filter(process -> process.info().commandLine().orElse("").contains(needle))
                .filter(process -> process.info().commandLine().orElse("").contains("clangd"))
                .map(process -> process.pid() + " " + process.info().commandLine().orElse(""))
                .toList();
            if (alive.isEmpty() || System.currentTimeMillis() > deadline) {
                break;
            }
            Thread.sleep(200);
        }
        assertTrue(alive.isEmpty(), "a clangd of the copied sample is still alive: " + alive);
    }

    private static Path fileOf(Path root, String relative) {
        return root.resolve(relative).toAbsolutePath().normalize();
    }

    private static List<byte[]> bytesOf(Path root) throws IOException {
        List<byte[]> bytes = new ArrayList<>();
        for (String relative : FOUR) {
            bytes.add(Files.readAllBytes(fileOf(root, relative)));
        }
        return bytes;
    }

    private static void assertIdentical(List<byte[]> before, List<byte[]> after) {
        assertEquals(before.size(), after.size(), "the number of files");
        for (int i = 0; i < before.size(); i++) {
            assertTrue(Arrays.equals(before.get(i), after.get(i)), "not byte-identical: " + FOUR[i]);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    /** The arguments of a rename of Shape::area at shape.hpp line 10, character 19 (0-based), to the given name. */
    private static ObjectNode renameArguments(Path root, String newName) {
        return JSON.createObjectNode().put("filePath", fileOf(root, SHAPE).toString()).put("line", 10).put("column", 19)
            .put("newName", newName);
    }

    @Test
    void aRenameThatBreaksTheCompileIsRefusedWithTheCompileCodeAndTheFilesAreByteIdentical() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            List<byte[]> before = bytesOf(root);
            var answer = engine.api().tools().callTool("rename_symbol", renameArguments(root, "extent"));
            assertFalse(answer.isSuccess(), "a rename that declares extent twice was not refused");
            assertTrue(String.valueOf(answer.getError()).contains("REFACTORING_BROKE_COMPILE"),
                "the refusal names the compile break: " + answer.getError());
            assertIdentical(before, bytesOf(root));
        } finally {
            release(root);
        }
    }

    @Test
    void aRenameThatCompilesIsKeptAndTheNewNameIsInTheFiles() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            var answer = engine.api().tools().callTool("rename_symbol", renameArguments(root, "diameter"));
            assertTrue(answer.isSuccess(), "a rename that compiles is kept; got: " + answer.getError());
            Map<?, ?> data = (Map<?, ?>) answer.getData();
            assertEquals("rename_symbol", data.get("operation"), "operation");
            assertEquals(Boolean.TRUE, data.get("applied"), "applied");
            assertTrue(data.get("filesModified") instanceof List<?> modified && !modified.isEmpty(),
                "filesModified names the files the rename changed");
            assertTrue(data.get("undoChangeId") != null, "undoChangeId is present");
            assertEquals(Boolean.TRUE, data.get("compileVerified"), "compileVerified");
            assertTrue(Files.readString(fileOf(root, SHAPE)).contains("diameter"), "shape.hpp holds the new name");
            for (String cpp : List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp")) {
                assertTrue(Files.readString(fileOf(root, cpp)).contains("diameter"), cpp + " holds the new name");
            }
        } finally {
            release(root);
        }
    }

    @Test
    void aCallWithNoFilePathIsRefusedAsAnInvalidFilePath() throws Exception {
        engine.whiteboard().bindProvider(new CppProvider());
        JsonNode arguments = JSON.createObjectNode().put("symbol", "Shape::area").put("newName", "extent");

        var answer = engine.api().tools().callTool("rename_symbol", arguments);

        assertFalse(answer.isSuccess(), "a symbol-only rename of C++ is refused");
        String error = String.valueOf(answer.getError());
        assertTrue(error.contains("filePath"), "the refusal names filePath: " + error);
    }

    @Test
    void aCompilingRenameAnswersTheJavaKeysAndItsUndoLeavesEveryFileByteIdentical() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            List<byte[]> before = bytesOf(root);
            var answer = engine.api().tools().callTool("rename_symbol", renameArguments(root, "diameter"));
            assertTrue(answer.isSuccess(), "a compiling rename is kept; got: " + answer.getError());
            Map<?, ?> data = (Map<?, ?>) answer.getData();
            Object undoChangeId = data.get("undoChangeId");
            assertTrue(undoChangeId != null, "the applied rename answers an undoChangeId");
            assertEquals(Boolean.TRUE, data.get("compileVerified"), "compileVerified");
            assertTrue(data.get("filesModified") != null, "the applied rename answers filesModified");
            assertEquals(4, ((List<?>) data.get("filesModified")).size(), "filesModified holds the four files");

            ObjectNode undo = JSON.createObjectNode().put("action", "undo").put("undoChangeId", String.valueOf(undoChangeId));
            var undone = engine.api().tools().callTool("refactoring", undo);
            assertTrue(undone.isSuccess(), "the undo succeeds; got: " + undone.getError());
            assertIdentical(before, bytesOf(root));
        } finally {
            release(root);
        }
    }

    @Test
    void aStagedRenameAnswersAChangeIdAndChangesNoFile() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            List<byte[]> before = bytesOf(root);
            ObjectNode arguments = renameArguments(root, "diameter").put("auto_apply", false);

            var answer = engine.api().tools().callTool("rename_symbol", arguments);

            assertTrue(answer.isSuccess(), "a staged rename is answered; got: " + answer.getError());
            Map<?, ?> data = (Map<?, ?>) answer.getData();
            assertTrue(data.get("changeId") != null, "a staged rename answers a changeId");
            assertEquals(Boolean.FALSE, data.get("applied"), "applied");
            assertIdentical(before, bytesOf(root));
        } finally {
            release(root);
        }
    }

    @Test
    void aStagedRenameIsAppliedThroughTheRefactoringDoorAndAnswersAnUndoHandle() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            ObjectNode arguments = renameArguments(root, "diameter").put("auto_apply", false);
            var staged = engine.api().tools().callTool("rename_symbol", arguments);
            assertTrue(staged.isSuccess(), "a staged rename is answered; got: " + staged.getError());
            String changeId = String.valueOf(((Map<?, ?>) staged.getData()).get("changeId"));

            ObjectNode apply = JSON.createObjectNode().put("action", "apply").put("changeId", changeId);
            var applied = engine.api().tools().callTool("refactoring", apply);

            assertTrue(applied.isSuccess(), "the staged rename applies through refactoring; got: " + applied.getError());
            Map<?, ?> data = (Map<?, ?>) applied.getData();
            assertTrue(data.get("undoChangeId") != null, "the applied staged rename answers an undoChangeId");
            assertEquals(Boolean.TRUE, data.get("compileVerified"), "compileVerified");
            assertTrue(Files.readString(fileOf(root, SHAPE)).contains("diameter"), "shape.hpp holds the new name");
        } finally {
            release(root);
        }
    }

    @Test
    void aBreakingStagedRenameIsRefusedAtApplyAndTheFilesAreByteIdentical() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            List<byte[]> before = bytesOf(root);
            ObjectNode arguments = renameArguments(root, "extent").put("auto_apply", false);
            var staged = engine.api().tools().callTool("rename_symbol", arguments);
            assertTrue(staged.isSuccess(), "staging is not judged; got: " + staged.getError());
            String changeId = String.valueOf(((Map<?, ?>) staged.getData()).get("changeId"));
            assertTrue(changeId != null, "the breaking staged rename answers a changeId");

            ObjectNode apply = JSON.createObjectNode().put("action", "apply").put("changeId", changeId);
            var applied = engine.api().tools().callTool("refactoring", apply);

            assertFalse(applied.isSuccess(), "a breaking staged rename is refused at apply");
            assertTrue(String.valueOf(applied.getError()).contains("REFACTORING_BROKE_COMPILE"),
                "the refusal names the compile break: " + applied.getError());
            assertIdentical(before, bytesOf(root));
        } finally {
            release(root);
        }
    }

    @Test
    void theToolIsPublishedOnlyWhenALanguageOffersARename() {
        assertFalse(engine.getToolRegistry().getTool("rename_symbol").isPresent(),
            "an engine with nothing bound publishes no rename_symbol");
        engine.whiteboard().bindProvider(new CppProvider());
        assertTrue(engine.getToolRegistry().getTool("rename_symbol").isPresent(),
            "a C++-only engine publishes rename_symbol");
    }
}
