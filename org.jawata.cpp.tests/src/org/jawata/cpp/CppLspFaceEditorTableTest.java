package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a C2fix-5 piece 3: the face's real sender hands the editor's three document messages to the document table of
 * the ClangdSession that holds the file, and forwards nothing else. The stand-in clangd is FakeClangd, started through
 * FakeClangdLauncher in its plain mode; it records every message it receives.
 */
class CppLspFaceEditorTableTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration BOUND = Duration.ofSeconds(10);

    private static ClangdInstall stub() throws IOException {
        Path dir = Files.createTempDirectory("jawata-face-editor-table-").toRealPath();
        Path launcher = FakeClangdLauncher.write(dir, "normal");
        assertTrue(launcher.toFile().canExecute(), "the stub is executable: " + launcher);
        return new ClangdInstall(launcher, "23.1.8");
    }

    private static Path folder() throws IOException {
        return Files.createTempDirectory("jawata-face-editor-table-dir-").toRealPath();
    }

    private static List<JsonNode> received(Path dir) throws IOException {
        List<JsonNode> out = new ArrayList<>();
        Path log = dir.resolve("received.log");
        if (Files.exists(log)) {
            for (String line : Files.readAllLines(log)) {
                if (!line.isBlank()) {
                    out.add(MAPPER.readTree(line));
                }
            }
        }
        return out;
    }

    /** The uri a message names: its textDocument's uri, or the uri parameter of the test's own request. */
    private static String uriOf(JsonNode message) {
        JsonNode params = message.path("params");
        String named = params.path("textDocument").path("uri").asText("");
        return named.isEmpty() ? params.path("uri").asText("") : named;
    }

    /** The methods, in the order received, of the messages that name the uri. */
    private static List<String> sequence(Path dir, String uri) throws IOException {
        List<String> out = new ArrayList<>();
        for (JsonNode message : received(dir)) {
            if (uri.equals(uriOf(message))) {
                out.add(message.path("method").asText());
            }
        }
        return out;
    }

    private static List<JsonNode> messages(Path dir, String method, String uri) throws IOException {
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode message : received(dir)) {
            if (method.equals(message.path("method").asText()) && uri.equals(uriOf(message))) {
                out.add(message);
            }
        }
        return out;
    }

    private static ObjectNode uriParams(String uri) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("uri", uri);
        return params;
    }

    /** The editor's contentChanges array for a whole-text replacement. */
    private static JsonNode wholeText(String text) {
        ObjectNode edits = MAPPER.createObjectNode();
        edits.putArray("contentChanges").addObject().put("text", text);
        return edits.path("contentChanges");
    }

    /** Waits until the stub has answered a request sent now, so every notification before it is recorded. */
    private static void sync(ClangdSession session) {
        session.request("test/sync", MAPPER.createObjectNode(), BOUND);
    }

    @Test
    void theEditorsOpenIsHeldByTheTableSoARequestSendsNoOpenOrClose() throws IOException {
        ClangdInstall install = stub();
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            CppLspFace.CLANGD.open(session, file, "int main() {}", 7);
            session.withDocument(file, "ignored", held -> session.request("test/use", uriParams(held.uri()), BOUND));
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "test/use"), sequence(dir, uri),
                "the editor's didOpen is the only open; the table sends no open and no close of its own");
        } finally {
            session.close();
        }
    }

    @Test
    void theEditorsChangeSendsItsTextAndVersionAndTheTableKeepsTheVersion() throws IOException {
        ClangdInstall install = stub();
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            CppLspFace.CLANGD.open(session, file, "int main() {}", 7);
            CppLspFace.CLANGD.change(session, file, wholeText("int main() { return 1; }"), 8);
            int[] heldVersion = new int[1];
            session.withDocument(file, "ignored", held -> {
                heldVersion[0] = held.version();
                return session.request("test/use", uriParams(held.uri()), BOUND);
            });
            sync(session);
            List<JsonNode> changes = messages(dir, "textDocument/didChange", uri);
            assertEquals(1, changes.size(), "exactly one didChange reaches the stub");
            assertEquals("int main() { return 1; }", changes.get(0).path("params").path("contentChanges").get(0).path("text").asText());
            assertEquals(8, changes.get(0).path("params").path("textDocument").path("version").asInt());
            assertEquals(8, heldVersion[0], "a request is given the version the editor sent");
        } finally {
            session.close();
        }
    }

    @Test
    void theEditorsCloseEndsTheHoldSoTheNextRequestOpensAndClosesAgain() throws IOException {
        ClangdInstall install = stub();
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            CppLspFace.CLANGD.open(session, file, "int main() {}", 7);
            CppLspFace.CLANGD.close(session, file);
            session.withDocument(file, "int main() {}", held -> session.request("test/use", uriParams(held.uri()), BOUND));
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "textDocument/didClose", "textDocument/didOpen", "test/use",
                "textDocument/didClose"), sequence(dir, uri));
        } finally {
            session.close();
        }
    }

    @Test
    void aRangedEditIsForwardedUnchangedWithItsRangeAndVersion() throws IOException {
        ClangdInstall install = stub();
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            CppLspFace.CLANGD.open(session, file, "int main() {}", 7);
            ObjectNode params = MAPPER.createObjectNode();
            ObjectNode edit = params.putArray("contentChanges").addObject();
            ObjectNode range = edit.putObject("range");
            range.putObject("start").put("line", 0).put("character", 11);
            range.putObject("end").put("line", 0).put("character", 11);
            edit.put("text", " return 1;");
            CppLspFace.CLANGD.change(session, file, params.path("contentChanges"), 8);
            int[] heldVersion = new int[1];
            session.withDocument(file, "ignored", held -> {
                heldVersion[0] = held.version();
                return session.request("test/use", uriParams(held.uri()), BOUND);
            });
            sync(session);
            List<JsonNode> changes = messages(dir, "textDocument/didChange", uri);
            assertEquals(1, changes.size(), "exactly one didChange reaches the stub");
            assertEquals(params.path("contentChanges"), changes.get(0).path("params").path("contentChanges"),
                "the editor's ranged edit reaches clangd unchanged: same range, same text, same order");
            assertEquals(8, changes.get(0).path("params").path("textDocument").path("version").asInt());
            assertEquals(8, heldVersion[0], "a request is given the version the editor sent");
        } finally {
            session.close();
        }
    }
}
