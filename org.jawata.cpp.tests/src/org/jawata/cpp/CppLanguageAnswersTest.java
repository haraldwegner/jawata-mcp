package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.lsp.LspRequests;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a M5 slice S6-1: the C++ face of the language-server conversation answers the open-file features over the recorded clangd.
 * The notifications the face sends go through a seam that the test records; the production path sends them to the session that holds
 * the file.
 */
class CppLanguageAnswersTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RECORDED = "/recorded/geometry-sample.exchange.jsonl";

    private static String recordingText() {
        try (InputStream in = CppLanguageAnswersTest.class.getResourceAsStream(RECORDED)) {
            assertNotNull(in, "the committed recording " + RECORDED + " is in the tests bundle");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + RECORDED + ": " + e.getMessage(), e);
        }
    }

    /** One typed call the face made on its sender: "open", "change" or "close", with the file, the text (open), the version (open, change) and the edits (change). */
    private record Sent(String kind, Path file, String text, int version, JsonNode edits) {
    }

    /** A workspace over the replay clangd with one project, and the notifications its face sends, recorded. */
    private static final class Fixture implements AutoCloseable {
        final ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        final Path root;
        final CppWorkspace workspace;
        final List<Sent> sent = new ArrayList<>();
        final CppLanguageAnswers answers;
        final String projectKey;

        Fixture() throws IOException {
            root = Files.createTempDirectory(Paths.get("/tmp"), "jawata-cpp-answers-");
            Files.writeString(root.resolve("compile_commands.json"), "[]");
            workspace = new CppWorkspace(replay::pathValue);
            projectKey = workspace.addProjectAt(root).key();
            answers = new CppLanguageAnswers(workspace, new CppLanguageAnswers.Sender() {
                @Override
                public void open(ClangdSession session, Path file, String text, int version) {
                    sent.add(new Sent("open", file, text, version, null));
                }

                @Override
                public void change(ClangdSession session, Path file, JsonNode contentChanges, int version) {
                    sent.add(new Sent("change", file, null, version, contentChanges));
                }

                @Override
                public void close(ClangdSession session, Path file) {
                    sent.add(new Sent("close", file, null, 0, null));
                }
            });
        }

        Path file(String name) throws IOException {
            Path file = root.resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "int main() { return 0; }\n");
            return file;
        }

        List<Sent> sentWith(String method) {
            return sent.stream().filter(s -> method.equals(s.kind())).toList();
        }

        @Override
        public void close() {
            workspace.close();
            replay.close();
            try {
                Files.walk(root).sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
            } catch (IOException e) {
                throw new IllegalStateException("cannot remove " + root + ": " + e.getMessage(), e);
            }
        }
    }

    private static String uriOf(Path file) {
        return file.toUri().toString();
    }

    /** (a) holds is true for a file under a live project, false outside every project, false once the project has no session; asking starts nothing. */
    @Test
    void holdsOnlyFilesUnderAProjectWithALiveSession() throws Exception {
        try (Fixture f = new Fixture()) {
            Path inside = f.file("src/main.cpp");
            int before = f.workspace.sessions(f.projectKey).size();
            assertTrue(f.answers.holds(uriOf(inside)), "a file under a live project is held");
            assertFalse(f.answers.holds(uriOf(Paths.get("/tmp/definitely-outside-every-project.cpp"))), "a file outside every project is not held");
            assertEquals(before, f.workspace.sessions(f.projectKey).size(), "asking starts no session");
            f.workspace.removeProject(f.projectKey);
            assertFalse(f.answers.holds(uriOf(inside)), "a project without a live session holds nothing");
        }
    }

    /** (b) open sends exactly one didOpen to the session holding the file, with the editor's text and uri, and textOf answers that text. */
    @Test
    void openSendsOneDidOpenWithTheEditorsText() throws Exception {
        try (Fixture f = new Fixture()) {
            Path file = f.file("src/main.cpp");
            f.answers.open(uriOf(file), "int main() { return 1; }\n");
            List<Sent> opened = f.sentWith("open");
            assertEquals(1, opened.size(), "exactly one open");
            assertEquals(file, opened.get(0).file(), "the file, as a Path");
            assertEquals("int main() { return 1; }\n", opened.get(0).text(), "the editor's text");
            assertEquals(1, opened.get(0).version(), "the first open is version 1");
            assertEquals(Optional.of("int main() { return 1; }\n"), f.answers.textOf(uriOf(file)), "textOf answers the open text");
        }
    }

    /** (c) change applies an incremental edit with one didChange of a higher version; change answers false for a file never opened; close sends one didClose and empties textOf. */
    @Test
    void changeAndCloseAreForwardedOnce() throws Exception {
        try (Fixture f = new Fixture()) {
            Path file = f.file("src/main.cpp");
            String uri = uriOf(file);
            f.answers.open(uri, "int main() { return 0; }\n");
            ArrayNode edits = JSON.createArrayNode();
            ObjectNode edit = edits.addObject();
            ObjectNode range = edit.putObject("range");
            range.putObject("start").put("line", 0).put("character", 20);
            range.putObject("end").put("line", 0).put("character", 21);
            edit.put("text", "1");
            assertTrue(f.answers.change(uri, edits), "a change to the open buffer answers true");
            List<Sent> changed = f.sentWith("change");
            assertEquals(1, changed.size(), "exactly one change");
            assertEquals(2, changed.get(0).version(), "the change carries the incremented version");
            assertEquals(edits, changed.get(0).edits(), "the change carries the editor's edits as they are");
            assertEquals("int main() { return 1; }\n", f.answers.textOf(uri).orElseThrow(), "textOf answers the edited text");
            assertFalse(f.answers.change(uriOf(f.file("src/never.cpp")), edits), "a change to a file never opened answers false");
            assertTrue(f.answers.close(uri), "close answers true");
            assertEquals(1, f.sentWith("close").size(), "exactly one close");
            assertEquals(file, f.sentWith("close").get(0).file(), "the closed file, as a Path");
            assertTrue(f.answers.textOf(uri).isEmpty(), "textOf is empty after close");
        }
    }

    /** (d) diagnostics turns each row into a protocol diagnostic: the range starts on the line, severity 1 for error and 2 for warning. */
    @Test
    void diagnosticsKeepLineAndSeverity() throws Exception {
        try (Fixture f = new Fixture()) {
            List<Map<String, Object>> rows = List.of(
                Map.of("line", 0, "severity", "error", "message", "bad"),
                Map.of("line", 2, "severity", "warning", "message", "odd"));
            List<Map<String, Object>> out = f.answers.diagnostics("a\nb\nc\n", rows);
            assertEquals(2, out.size(), "one protocol diagnostic per row");
            JsonNode first = JSON.valueToTree(out.get(0));
            JsonNode second = JSON.valueToTree(out.get(1));
            assertEquals(0, first.path("range").path("start").path("line").asInt(-1), "the first range starts on line 0");
            assertEquals(1, first.path("severity").asInt(-1), "an error is severity 1");
            assertEquals(2, second.path("range").path("start").path("line").asInt(-1), "the second range starts on line 2");
            assertEquals(2, second.path("severity").asInt(-1), "a warning is severity 2");
        }
    }

    /** (e) register declares exactly definition and declaration with their two capabilities. */
    @Test
    void registerDeclaresOnlyDefinitionAndDeclaration() throws Exception {
        try (Fixture f = new Fixture()) {
            List<JsonRpcMessage> out = new ArrayList<>();
            LspRequests requests = new LspRequests(out::add);
            f.answers.register(requests, out::add, uri -> false);
            assertTrue(requests.handles("textDocument/definition"), "definition is registered");
            assertTrue(requests.handles("textDocument/declaration"), "declaration is registered");
            Map<String, Object> capabilities = requests.capabilities();
            assertEquals(Map.of("definitionProvider", true, "declarationProvider", true), capabilities, "only the two capabilities");
        }
    }

    /** (f) holdsFolder is true for a folder inside a root or containing one; watchedGlobs names the five globs; renameFileFilters is empty. */
    @Test
    void foldersGlobsAndRenameFiltersAreTheCppOnes() throws Exception {
        try (Fixture f = new Fixture()) {
            assertTrue(f.answers.holdsFolder(f.root.resolve("src")), "a folder inside a root is held");
            assertFalse(f.answers.holdsFolder(Paths.get("/tmp")), "a folder outside every root is not held");
            assertEquals(List.of("**/*.cpp", "**/*.hpp", "**/*.h", "**/CMakeLists.txt", "**/compile_commands.json"), f.answers.watchedGlobs(),
                "the five globs");
            assertEquals(List.of(), f.answers.renameFileFilters(), "no rename filters");
        }
    }
}
