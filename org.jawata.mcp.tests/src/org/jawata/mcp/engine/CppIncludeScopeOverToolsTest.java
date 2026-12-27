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
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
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
 * The per-file scope of a C++ check through the engine's tools (design rule D8): a unit checks itself, a header checks its
 * includers, an error in a header included only through another header is reported in an includer, and a checkpoint checks
 * every unit.
 */
class CppIncludeScopeOverToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String STANDALONE = "src/standalone.cpp";
    private static final String SQUARE = "src/square.cpp";
    private static final String CIRCLE = "src/circle.cpp";
    private static final String REPORT = "src/report.cpp";
    private static final String SHAPE = "include/geometry/shape.hpp";
    private static final String UTIL = "include/geometry/util.hpp";

    private static final String STANDALONE_LINE = "int standalone_broken = undeclared_standalone_name;";
    private static final String SQUARE_LINE = "int square_broken = undeclared_square_name;";
    private static final String SHAPE_LINE = "int shape_header_broken = undeclared_shape_name;";
    private static final String UTIL_LINE = "int util_header_broken = undeclared_util_name;";

    @TempDir
    Path scratch;

    private FakeHost host;
    private JawataEngine engine;
    private CppProvider boundProvider;
    private String boundKey;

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
    void aErrorInAUnitIsReportedOnlyInThatUnit() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            baselineCheckpointIsClean(root);
            plant(root, STANDALONE, STANDALONE_LINE);
            plant(root, SQUARE, SQUARE_LINE);
            List<String> messages = errorMessagesOfDiagnostics(root, STANDALONE);
            assertTrue(messages.stream().anyMatch(m -> m.contains("undeclared_standalone_name")),
                "the standalone unit's diagnostics name its own planted identifier; got: " + messages);
            assertFalse(messages.stream().anyMatch(m -> m.contains("undeclared_square_name")),
                "the square unit is not checked when the standalone unit changes; got: " + messages);
        } finally {
            release(root);
        }
    }

    /** Asks each includer, the standalone unit and the header SHAPE: the includers answer its error (D8), the header answers no row of another file (F2). */
    @Test
    void aErrorInAHeaderIsReportedInItsIncludersOnly() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            baselineCheckpointIsClean(root);
            plant(root, SHAPE, SHAPE_LINE);
            plant(root, STANDALONE, STANDALONE_LINE);
            for (String includer : List.of(CIRCLE, REPORT, SQUARE)) {
                List<String> messages = errorMessagesOfDiagnostics(root, includer);
                assertFalse(messages.stream().filter(m -> m.contains("undeclared_shape_name")).toList().isEmpty(),
                    "the header's error is reported in the includer " + includer + "; got: " + messages);
                assertFalse(messages.stream().anyMatch(m -> m.contains("undeclared_standalone_name")),
                    "the standalone unit is not an includer of the header, so " + includer + " does not report it; got: " + messages);
            }
            List<String> standalone = errorMessagesOfDiagnostics(root, STANDALONE);
            assertFalse(standalone.stream().anyMatch(m -> m.contains("undeclared_shape_name")),
                "the standalone unit never answers the header's error; got: " + standalone);
            assertFalse(standalone.stream().filter(m -> m.contains("undeclared_standalone_name")).toList().isEmpty(),
                "the standalone unit answers its own error; got: " + standalone);
            List<String> header = errorMessagesOfDiagnostics(root, SHAPE);
            assertFalse(header.stream().anyMatch(m -> m.contains("undeclared_standalone_name")),
                "the header answers no row of another file; got: " + header);
            assertFalse(header.stream().filter(m -> m.contains("undeclared_shape_name")).count() > 1,
                "the header never answers one row per includer; got: " + header);
        } finally {
            release(root);
        }
    }

    /** Asks each includer, the standalone unit and the transitive header UTIL: the includers answer its error (D8), the header answers no row of another file (F2). */
    @Test
    void aErrorInATransitiveHeaderIsReportedInAnIncluder() throws Exception {
        Path root = copySample();
        try {
            bindOpened(root);
            baselineCheckpointIsClean(root);
            plant(root, UTIL, UTIL_LINE);
            plant(root, STANDALONE, STANDALONE_LINE);
            for (String includer : List.of(CIRCLE, REPORT, SQUARE)) {
                List<String> messages = errorMessagesOfDiagnostics(root, includer);
                assertFalse(messages.stream().filter(m -> m.contains("undeclared_util_name")).toList().isEmpty(),
                    "the transitive header's error is reported in the includer " + includer + "; got: " + messages);
                assertFalse(messages.stream().anyMatch(m -> m.contains("undeclared_standalone_name")),
                    "the standalone unit is not an includer of the header, so " + includer + " does not report it; got: " + messages);
            }
            List<String> standalone = errorMessagesOfDiagnostics(root, STANDALONE);
            assertFalse(standalone.stream().anyMatch(m -> m.contains("undeclared_util_name")),
                "the standalone unit never answers the transitive header's error; got: " + standalone);
            assertFalse(standalone.stream().filter(m -> m.contains("undeclared_standalone_name")).toList().isEmpty(),
                "the standalone unit answers its own error; got: " + standalone);
            List<String> header = errorMessagesOfDiagnostics(root, UTIL);
            assertFalse(header.stream().anyMatch(m -> m.contains("undeclared_standalone_name")),
                "the transitive header answers no row of another file; got: " + header);
            assertFalse(header.stream().filter(m -> m.contains("undeclared_util_name")).count() > 1,
                "the transitive header never answers one row per includer; got: " + header);
        } finally {
            release(root);
        }
    }

    @Test
    void aCheckpointChecksEveryUnitAndReportsAHeaderErrorInItsIncluders() throws Exception {
        Path root = copySample();
        try {
            plant(root, STANDALONE, STANDALONE_LINE);
            plant(root, SQUARE, SQUARE_LINE);
            plant(root, SHAPE, SHAPE_LINE);
            bindOpened(root);
            assertEquals(abs(root, STANDALONE, SQUARE, CIRCLE, REPORT), errorsByFileOfCompile(),
                "compile_workspace names every unit with an error, and the header's error through its includers");
        } finally {
            release(root);
        }
    }

    /** Appends one line, after a newline, at the end of a file of the copied sample, before the project is loaded. */
    private static void plant(Path root, String relative, String line) throws IOException {
        Path file = fileOf(root, relative);
        Files.writeString(file, Files.readString(file) + "\n" + line + "\n");
    }

    private List<String> errorMessagesOfDiagnostics(Path root, String relative) throws Exception {
        var answer = engine.api().tools().callTool("get_diagnostics",
            JSON.createObjectNode().put("filePath", fileOf(root, relative).toString()));
        assertTrue(answer.isSuccess(), "get_diagnostics answers for " + relative + "; got: " + answer.getError());
        List<?> rows = (List<?>) ((Map<?, ?>) answer.getData()).get("diagnostics");
        return rows.stream()
            .map(row -> (Map<?, ?>) row)
            .filter(row -> "error".equals(String.valueOf(row.get("severity"))))
            .map(row -> String.valueOf(row.get("message")))
            .collect(Collectors.toList());
    }

    /** Asks get_diagnostics of each unit of the clean copy before any error is planted, so its include graph is recorded. */
    private void baselineCheckpointIsClean(Path root) throws Exception {
        for (String relative : List.of(CIRCLE, REPORT, SQUARE, STANDALONE, "tests/sample_tests.cpp")) {
            var answer = engine.api().tools().callTool("get_diagnostics",
                JSON.createObjectNode().put("filePath", fileOf(root, relative).toString()));
            assertTrue(answer.isSuccess(), "baseline get_diagnostics answers for " + relative + "; got: " + answer.getError());
            List<?> rows = (List<?>) ((Map<?, ?>) answer.getData()).get("diagnostics");
            long errors = rows.stream()
                .map(row -> (Map<?, ?>) row)
                .filter(row -> "error".equals(String.valueOf(row.get("severity"))))
                .count();
            assertEquals(0L, errors, "the clean copy has no error for " + relative);
        }
    }

    private Set<String> errorsByFileOfCompile() throws Exception {
        var answer = engine.api().tools().callTool("compile_workspace", JSON.createObjectNode());
        assertTrue(answer.isSuccess(), "compile_workspace answers; got: " + answer.getError());
        Map<?, ?> errors = (Map<?, ?>) ((Map<?, ?>) answer.getData()).get("errorsByFile");
        return errors.keySet().stream()
            .map(key -> Paths.get(String.valueOf(key)).toAbsolutePath().normalize().toString())
            .collect(Collectors.toSet());
    }

    private static Set<String> abs(Path root, String... relatives) {
        return Arrays.stream(relatives).map(relative -> fileOf(root, relative).toString()).collect(Collectors.toSet());
    }

    private void bindOpened(Path root) throws Exception {
        CppProvider provider = new CppProvider();
        engine.whiteboard().bindProvider(provider);
        boundProvider = provider;
        ObjectNode arguments = JSON.createObjectNode().put("action", "add").put("projectPath", root.toString());
        var answer = engine.api().tools().callTool("project", arguments);
        assertTrue(answer.isSuccess(), "the project tool loads the copied sample; got: " + answer.getError());
        boundKey = String.valueOf(((Map<?, ?>) answer.getData()).get("projectKey"));
    }

    /** The teardown order: remove the project while its provider is still bound, then unbind, then wait, then delete. */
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

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static Path fileOf(Path root, String relative) {
        return root.resolve(relative).toAbsolutePath().normalize();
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
        Path root = Files.createTempDirectory(Paths.get("/tmp"), "jawata-include-scope-");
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
}
