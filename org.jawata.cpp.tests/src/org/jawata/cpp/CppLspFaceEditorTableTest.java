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
 * the ClangdSession that holds the file, and forwards nothing else. The stand-in clangd is the python3 script of
 * ClangdDocumentTableTest, copied here; it records every message it receives.
 */
class CppLspFaceEditorTableTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration BOUND = Duration.ofSeconds(10);

    private static final String SCRIPT = """
#!/usr/bin/env python3
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))

def append(name, text):
    with open(os.path.join(HERE, name), "a") as f:
        f.write(text)

def read_message(stream):
    length = None
    while True:
        line = stream.readline()
        if not line:
            return None
        text = line.decode("utf-8").strip()
        if text == "":
            break
        key, value = text.split(":", 1)
        if key.strip().lower() == "content-length":
            length = int(value.strip())
    body = stream.read(length)
    return json.loads(body.decode("utf-8"))

def send(obj):
    body = json.dumps(obj).encode("utf-8")
    out = sys.stdout.buffer
    out.write(("Content-Length: " + str(len(body)) + "\\r\\n\\r\\n").encode("ascii"))
    out.write(body)
    out.flush()

stdin = sys.stdin.buffer
while True:
    msg = read_message(stdin)
    if msg is None:
        break
    append("received.log", json.dumps(msg, separators=(",", ":")) + "\\n")
    method = msg.get("method")
    if method == "exit":
        break
    if method is None or "id" not in msg:
        continue
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"capabilities": {}, "serverInfo": {"name": "clangd", "version": "stub"}}})
        continue
    if method == "shutdown":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": None})
        continue
    send({"jsonrpc": "2.0", "id": msg["id"], "result": {"echo": method}})
""";

    private static ClangdInstall stub() throws IOException {
        Path dir = Files.createTempDirectory(Path.of("/tmp"), "jawata-face-editor-table-");
        Path script = dir.resolve("clangd");
        Files.writeString(script, SCRIPT);
        assertTrue(script.toFile().setExecutable(true), "the stub is executable: " + script);
        return new ClangdInstall(script, "23.1.8");
    }

    private static Path folder() throws IOException {
        return Files.createTempDirectory(Path.of("/tmp"), "jawata-face-editor-table-dir-");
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

    private static ObjectNode openParams(String uri, String text, int version) {
        ObjectNode params = MAPPER.createObjectNode();
        ObjectNode document = params.putObject("textDocument");
        document.put("uri", uri);
        document.put("languageId", "cpp");
        document.put("version", version);
        document.put("text", text);
        return params;
    }

    private static ObjectNode changeParams(String uri, String text, int version) {
        ObjectNode params = MAPPER.createObjectNode();
        ObjectNode document = params.putObject("textDocument");
        document.put("uri", uri);
        document.put("version", version);
        params.putArray("contentChanges").addObject().put("text", text);
        return params;
    }

    private static ObjectNode closeParams(String uri) {
        ObjectNode params = MAPPER.createObjectNode();
        params.putObject("textDocument").put("uri", uri);
        return params;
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
            CppLspFace.CLANGD.send(session, "textDocument/didOpen", openParams(uri, "int main() {}", 7));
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
            CppLspFace.CLANGD.send(session, "textDocument/didOpen", openParams(uri, "int main() {}", 7));
            CppLspFace.CLANGD.send(session, "textDocument/didChange", changeParams(uri, "int main() { return 1; }", 8));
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
            CppLspFace.CLANGD.send(session, "textDocument/didOpen", openParams(uri, "int main() {}", 7));
            CppLspFace.CLANGD.send(session, "textDocument/didClose", closeParams(uri));
            session.withDocument(file, "int main() {}", held -> session.request("test/use", uriParams(held.uri()), BOUND));
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "textDocument/didClose", "textDocument/didOpen", "test/use",
                "textDocument/didClose"), sequence(dir, uri));
        } finally {
            session.close();
        }
    }

    @Test
    void anyOtherMethodIsNotForwardedRaw() throws IOException {
        ClangdInstall install = stub();
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            String uri = dir.resolve("circle.cpp").toUri().toString();
            CppLspFace.CLANGD.send(session, "textDocument/didSave", closeParams(uri));
            sync(session);
            assertEquals(List.of(), sequence(dir, uri), "the face forwards only the editor's three methods");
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
            CppLspFace.CLANGD.send(session, "textDocument/didOpen", openParams(uri, "int main() {}", 7));
            ObjectNode params = MAPPER.createObjectNode();
            params.putObject("textDocument").put("uri", uri).put("version", 8);
            ObjectNode edit = params.putArray("contentChanges").addObject();
            ObjectNode range = edit.putObject("range");
            range.putObject("start").put("line", 0).put("character", 11);
            range.putObject("end").put("line", 0).put("character", 11);
            edit.put("text", " return 1;");
            CppLspFace.CLANGD.send(session, "textDocument/didChange", params);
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
