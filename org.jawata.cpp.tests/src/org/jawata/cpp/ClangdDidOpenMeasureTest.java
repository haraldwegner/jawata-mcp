package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a M10b piece 4b: a measurement, not a verdict. It records what the real clangd answers when the engine sends a
 * textDocument/didOpen for a document that is already open with older text. Each case appends its facts to the measure file and
 * asserts only that clangd answered the definition request.
 */
class ClangdDidOpenMeasureTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path MEASURE = Paths.get("/tmp/35a-m10b13-measure.txt");
    private static final String TEXT_A = "int one() { return 1; }\nint main() { return one(); }\n";
    private static final String TEXT_B = "// one\n// two\n// three\nint one() { return 1; }\nint main() { return one(); }\n";

    /** One step of a case, run after the file on disk has text B and before the definition request. */
    private interface Step {
        void run(ClangdSession session, String uri) throws Exception;
    }

    @Test
    void caseNoClose() throws Exception {
        runCase("CASE-NOCLOSE", (session, uri) -> didOpen(session, uri, 2, TEXT_B));
    }

    @Test
    void caseCloseFirst() throws Exception {
        runCase("CASE-CLOSEFIRST", (session, uri) -> {
            didClose(session, uri);
            didOpen(session, uri, 2, TEXT_B);
        });
    }

    @Test
    void caseSameVersion() throws Exception {
        runCase("CASE-SAMEVERSION", (session, uri) -> didOpen(session, uri, 1, TEXT_B));
    }

    private static void runCase(String name, Step step) throws Exception {
        if (ClangdInstall.find(System.getenv("PATH")).install() == null) {
            fail("no clangd on the machine");
        }
        Path root = Files.createTempDirectory(Paths.get("/tmp"), "jawata-didopen-");
        CppWorkspace workspace = null;
        try {
            Path src = root.resolve("src");
            Files.createDirectories(src);
            Path a = src.resolve("a.cpp");
            Files.writeString(a, TEXT_A);
            Path build = root.resolve("build");
            Files.createDirectories(build);
            writeCompileCommands(build, a);

            workspace = new CppWorkspace(() -> System.getenv("PATH"));
            ProjectInfo info = workspace.addProjectAt(root);
            ClangdSession session = workspace.session(info.key()).orElseThrow();
            String uri = a.toUri().toString();

            session.addNotificationListener(message -> {
                if ("textDocument/publishDiagnostics".equals(message.path("method").asText())
                    && message.path("params").path("uri").asText().endsWith("/src/a.cpp")) {
                    JsonNode params = message.path("params");
                    record(name + " publish version=" + params.path("version").asText("none")
                        + " diagnostics=" + params.path("diagnostics").size());
                }
            });

            Files.writeString(a, TEXT_B);
            step.run(session, uri);
            Thread.sleep(3000);

            JsonNode answer = session.request("textDocument/definition", definitionParams(uri), Duration.ofSeconds(30));
            record(name + " definition " + (answer == null ? "NO ANSWER" : answer.toString()));
            assertTrue(answer != null, name + ": clangd did not answer the definition request");
        } finally {
            if (workspace != null) {
                workspace.close();
            }
            deleteTree(root);
        }
    }

    private static void didOpen(ClangdSession session, String uri, int version, String text) {
        ObjectNode document = JSON.createObjectNode().put("uri", uri).put("languageId", "cpp").put("version", version).put("text", text);
        session.notify("textDocument/didOpen", JSON.createObjectNode().set("textDocument", document));
    }

    private static void didClose(ClangdSession session, String uri) {
        session.notify("textDocument/didClose", JSON.createObjectNode().set("textDocument", JSON.createObjectNode().put("uri", uri)));
    }

    private static JsonNode definitionParams(String uri) {
        ObjectNode position = JSON.createObjectNode().put("line", 4).put("character", 21);
        ObjectNode params = JSON.createObjectNode();
        params.set("textDocument", JSON.createObjectNode().put("uri", uri));
        params.set("position", position);
        return params;
    }

    private static void writeCompileCommands(Path build, Path file) throws IOException {
        ObjectNode entry = JSON.createObjectNode()
            .put("directory", build.toString())
            .put("file", file.toString())
            .put("command", "c++ -std=c++20 -c " + file);
        Files.writeString(build.resolve("compile_commands.json"), JSON.createArrayNode().add(entry).toPrettyString() + "\n");
    }

    private static synchronized void record(String fact) {
        try {
            Files.writeString(MEASURE, "MEASURE " + fact + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(root)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path p : paths) {
            Files.deleteIfExists(p);
        }
    }
}
