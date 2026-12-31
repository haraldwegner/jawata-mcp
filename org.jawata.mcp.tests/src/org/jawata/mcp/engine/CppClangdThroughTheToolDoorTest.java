package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Proves the clangd lifecycle through the project tool: the clangd of an added project is a child of this JVM and ends with the project (D1).
 * Loading a sample with no clangd, or with one older than 20, is refused with the sentence that names the case (D7).
 */
class CppClangdThroughTheToolDoorTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String NO_CLANGD = "No clangd is installed; jawata needs clangd 20 or newer for C++.";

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

    @Test
    void theClangdOfAnAddedProjectIsAChildOfTheEnginesPidAndEndsWithTheProject() throws Exception {
        Path root = copySample();
        CppProvider provider = new CppProvider();
        engine.whiteboard().bindProvider(provider);
        String needle = root.toString();
        String key = null;
        try {
            key = addProjectKey(root);
            List<String> alive = pollChildren(needle, true);
            assertFalse(alive.isEmpty(), "no clangd child of this JVM names the sample root after the add");
            removeProject(key);
            key = null;
            List<String> left = pollChildren(needle, false);
            assertTrue(left.isEmpty(), "a clangd child of this JVM remains after the remove: " + left);
        } finally {
            if (key != null) {
                removeProject(key);
            }
            engine.whiteboard().unbindProvider(provider);
            assertTrue(pollChildren(needle, false).isEmpty(), "a clangd of the copied sample is still alive");
            deleteTree(root);
        }
    }

    @Test
    void loadingTheSampleWithNoClangdAnswersTheNoClangdSentence() throws Exception {
        Path root = copySample();
        Path empty = Files.createDirectories(scratch.resolve("empty-path"));
        CppProvider provider = providerWithPath(empty.toString());
        engine.whiteboard().bindProvider(provider);
        try {
            var answer = engine.api().tools().callTool("project",
                JSON.createObjectNode().put("action", "add").put("projectPath", root.toString()));
            assertFalse(answer.isSuccess(), "the add of the sample is not a success when no clangd is installed");
            String error = String.valueOf(answer.getError());
            assertTrue(error.contains(NO_CLANGD), "the error holds the sentence; got: " + error);
            assertTrue(pollChildren(root.toString(), false).isEmpty(), "a clangd child names the sample root");
        } finally {
            engine.whiteboard().unbindProvider(provider);
            deleteTree(root);
        }
    }

    @Test
    void loadingTheSampleWithAClangdOlderThan20AnswersTheVersionSentence() throws Exception {
        Path root = copySample();
        Path bin = Files.createDirectories(scratch.resolve("old-path"));
        // A launcher the host can spawn: a clangd.cmd on Windows (CRLF lines, as the stand-in launchers of the C++ tests),
        // an extensionless script elsewhere. It answers --version only, so no Java program stands behind it.
        boolean windows = System.getProperty("os.name", "").startsWith("Windows");
        Path stub = bin.resolve(windows ? "clangd.cmd" : "clangd");
        Files.writeString(stub, windows
            ? "@echo off\r\nif \"%~1\"==\"--version\" (\r\n  echo clangd version 19.1.0\r\n  exit /b 0\r\n)\r\nexit /b 1\r\n"
            : "#!/bin/sh\n"
                + "if [ \"$1\" = \"--version\" ]; then echo \"clangd version 19.1.0\"; exit 0; fi\n"
                + "exit 1\n");
        assertTrue(stub.toFile().setExecutable(true), "the stand-in clangd is executable");
        CppProvider provider = providerWithPath(bin.toString());
        engine.whiteboard().bindProvider(provider);
        try {
            var answer = engine.api().tools().callTool("project",
                JSON.createObjectNode().put("action", "add").put("projectPath", root.toString()));
            assertFalse(answer.isSuccess(), "the add of the sample is not a success with a clangd older than 20");
            String error = String.valueOf(answer.getError());
            assertTrue(error.contains("The installed clangd is version 19.1.0 at "), "the error names the version; got: " + error);
            assertTrue(error.contains("; jawata needs 20 or newer."), "the error names the minimum; got: " + error);
            assertTrue(error.contains(stub.toString()), "the error names the stub path; got: " + error);
            assertTrue(pollChildren(root.toString(), false).isEmpty(), "a clangd child names the sample root");
        } finally {
            engine.whiteboard().unbindProvider(provider);
            deleteTree(root);
        }
    }

    /** The package-private CppProvider(Supplier) constructor, reached by reflection so that CppProvider stays unchanged. */
    private static CppProvider providerWithPath(String path) throws Exception {
        Constructor<CppProvider> constructor = CppProvider.class.getDeclaredConstructor(Supplier.class);
        constructor.setAccessible(true);
        Supplier<String> supplier = () -> path;
        return constructor.newInstance(supplier);
    }

    private String addProjectKey(Path root) throws Exception {
        var answer = engine.api().tools().callTool("project",
            JSON.createObjectNode().put("action", "add").put("projectPath", root.toString()));
        assertTrue(answer.isSuccess(), "the project tool loads the copied sample; got: " + answer.getError());
        return String.valueOf(((Map<?, ?>) answer.getData()).get("projectKey"));
    }

    private void removeProject(String key) throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "remove").put("projectKey", key);
        var removed = engine.api().tools().callTool("project", arguments);
        assertTrue(removed.isSuccess(), "the project tool removes the copied sample; got: " + removed.getError());
    }

    /** The clangd children of this JVM whose command line holds the root and the word clangd. */
    private static List<String> clangdChildren(String needle) {
        return ProcessHandle.current().children()
            .filter(process -> process.info().commandLine().orElse("").contains("clangd"))
            .filter(process -> process.info().commandLine().orElse("").contains(needle))
            .map(process -> process.pid() + " " + process.info().commandLine().orElse(""))
            .toList();
    }

    /** Polls up to ten seconds until the clangd children are present (wantSome) or gone (not wantSome); returns what it saw last. */
    private static List<String> pollChildren(String needle, boolean wantSome) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        List<String> found;
        while (true) {
            found = clangdChildren(needle);
            if (found.isEmpty() != wantSome || System.currentTimeMillis() > deadline) {
                return found;
            }
            Thread.sleep(200);
        }
    }

    /** The copied sample, its compile database written by hand as CppRenameToolTest does. */
    private static Path copySample() throws IOException {
        Bundle bundle = FrameworkUtil.getBundle(CppProvider.class);
        if (bundle == null) {
            throw new IllegalStateException("the sample is read only inside the framework: CppProvider has no bundle");
        }
        Enumeration<URL> entries = bundle.findEntries("/sample", "*", true);
        if (entries == null) {
            throw new IllegalStateException("the bundle holds no /sample folder");
        }
        Path root = Files.createTempDirectory("jawata-clangd-door-").toRealPath();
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

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }
}
