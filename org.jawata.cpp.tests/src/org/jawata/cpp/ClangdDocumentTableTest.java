package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
 * Sprint 35a C2fix-5 piece 2: the document table of a ClangdSession. A document is opened for a request and closed
 * after it, unless the editor holds it; a held document keeps the version the editor gave it; one counter per uri.
 * The stand-in clangd is the python3 script of ClangdSessionTest, copied here; it records every message it receives.
 */
class ClangdDocumentTableTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration BOUND = Duration.ofSeconds(10);

    private static final String SCRIPT = """
#!/usr/bin/env python3
import json, os, signal, sys, time
MODE = "%MODE%"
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

def reply(rid, method):
    return {"jsonrpc": "2.0", "id": rid, "result": {"echo": method}}

append("argv.txt", "".join(a + "\\n" for a in sys.argv[1:]))
if MODE == "deaf":
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
held = []
opens = []
s1_answered = False
stdin = sys.stdin.buffer
while True:
    msg = read_message(stdin)
    if msg is None:
        if MODE == "deaf":
            while True:
                time.sleep(1)
        break
    append("received.log", json.dumps(msg, separators=(",", ":")) + "\\n")
    method = msg.get("method")
    if method is None and msg.get("id") == "s1":
        s1_answered = True
    if method == "exit":
        if MODE == "deaf":
            continue
        break
    if method is None:
        continue
    if MODE == "openpublish" and method == "textDocument/didOpen":
        opens.append(1)
        doc = msg["params"]["textDocument"]
        send({"jsonrpc": "2.0", "method": "textDocument/publishDiagnostics", "params": {"uri": doc["uri"], "version": doc["version"], "diagnostics": [{"message": "open number " + str(len(opens))}]}})
        continue
    if method == "initialized" and MODE == "chatty":
        send({"jsonrpc": "2.0", "id": "s1", "method": "window/workDoneProgress/create", "params": {"token": "backgroundIndexProgress"}})
        continue
    if "id" not in msg:
        continue
    rid = msg["id"]
    if method == "initialize":
        if MODE == "noisy":
            total = 0
            n = 0
            while total < 100000:
                line = "noise line " + str(n) + "\\n"
                sys.stderr.write(line)
                total += len(line)
                n += 1
            sys.stderr.write("STUB-LAST-LINE\\n")
            sys.stderr.flush()
            sys.exit(3)
        send({"jsonrpc": "2.0", "id": rid, "result": {"capabilities": {}, "serverInfo": {"name": "clangd", "version": "stub"}}})
        continue
    if method == "shutdown":
        if MODE == "deaf":
            continue
        send({"jsonrpc": "2.0", "id": rid, "result": None})
        continue
    if MODE == "chatty" and method == "test/after":
        while not s1_answered:
            more = read_message(stdin)
            if more is None:
                break
            append("received.log", json.dumps(more, separators=(",", ":")) + "\\n")
            if more.get("method") is None and more.get("id") == "s1":
                s1_answered = True
        send({"jsonrpc": "2.0", "method": "$/progress", "params": {"token": "backgroundIndexProgress", "value": {"kind": "begin", "title": "indexing"}}})
        send(reply(rid, method))
        continue
    if MODE == "reverse" and method in ("test/a", "test/b"):
        if not held:
            held.append((rid, method))
            continue
        first_id, first_method = held.pop()
        send(reply(rid, method))
        send(reply(first_id, first_method))
        continue
    if MODE == "silent" and method == "test/silent":
        continue
    if MODE == "publish" and method == "test/publish":
        uri = msg["params"]["uri"]
        send({"jsonrpc": "2.0", "method": "textDocument/publishDiagnostics", "params": {"uri": uri, "version": 3, "diagnostics": [{"message": "kept"}]}})
        send({"jsonrpc": "2.0", "method": "textDocument/publishDiagnostics", "params": {"uri": uri, "version": 2, "diagnostics": [{"message": "dropped"}]}})
        send(reply(rid, method))
        continue
    send(reply(rid, method))
""";

    private static ClangdInstall stub(String mode) throws IOException {
        Path dir = Files.createTempDirectory(Path.of("/tmp"), "jawata-clangd-document-table-");
        Path script = dir.resolve("clangd");
        Files.writeString(script, SCRIPT.replace("%MODE%", mode));
        assertTrue(script.toFile().setExecutable(true), "the stub is executable: " + script);
        return new ClangdInstall(script, "23.1.8");
    }

    private static Path folder() throws IOException {
        return Files.createTempDirectory(Path.of("/tmp"), "jawata-clangd-document-table-dir-");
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
    private static List<String> sequence(Path dir, String uri) {
        List<String> out = new ArrayList<>();
        try {
            for (JsonNode message : received(dir)) {
                if (uri.equals(uriOf(message))) {
                    out.add(message.path("method").asText());
                }
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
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

    private static JsonNode firstWith(Path dir, String method, String uri) throws IOException {
        List<JsonNode> found = messages(dir, method, uri);
        assertFalse(found.isEmpty(), method + " of " + uri + " was received");
        return found.get(0);
    }

    private static int versionOf(JsonNode message) {
        return message.path("params").path("textDocument").path("version").asInt();
    }

    private static ObjectNode uriParams(String uri) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("uri", uri);
        return params;
    }

    /** Waits until the stub has answered a request sent now, so every notification before it is recorded. */
    private static void sync(ClangdSession session) {
        session.request("test/sync", MAPPER.createObjectNode(), BOUND);
    }

    private static void pause() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void acquireOfAHeldFileSendsNothingAndAnswersTheEditorsVersion() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            session.editorOpen(file, "int main() {}", 4);
            ClangdSession.Held held = session.withDocuments(java.util.Map.of(file, "saved text"), docs -> docs.get(file));
            sync(session);
            assertEquals(uri, held.uri());
            assertEquals(4, held.version());
            assertEquals(List.of("textDocument/didOpen"), sequence(dir, uri));
        } finally {
            session.close();
        }
    }

    @Test
    void acquireOfAnUnheldFileOpensAndReleaseClosesOnceAndASecondAcquireOpensHigher()
        throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            ClangdSession.Held first = session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> {
                sync(session);
                assertEquals(List.of("textDocument/didOpen"), sequence(dir, uri));
                return docs.get(file);
            });
            assertTrue(first.version() >= 2, "an unheld acquire does not open at version 1: " + first.version());
            assertEquals(first.version(), versionOf(firstWith(dir, "textDocument/didOpen", uri)));
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "textDocument/didClose"), sequence(dir, uri));
            ClangdSession.Held second = session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> docs.get(file));
            assertTrue(second.version() > first.version(),
                "the second acquire opens at a higher version: " + first.version() + " then " + second.version());
        } finally {
            session.close();
        }
    }

    @Test
    void releaseOfAHeldFileSendsNothing() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            session.editorOpen(file, "int main() {}", 2);
            session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> docs);
            sync(session);
            assertEquals(List.of("textDocument/didOpen"), sequence(dir, uri));
        } finally {
            session.close();
        }
    }

    @Test
    void diagnosticsOfAHeldDocumentAnswersAPublishSentBeforeTheCallAndNullForAVersionNeverPublished()
        throws IOException {
        ClangdInstall install = stub("publish");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            session.editorOpen(file, "int main() {}", 3);
            session.request("test/publish", uriParams(uri), BOUND);
            ClangdSession.Held held = session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> docs.get(file));
            JsonNode published = session.diagnosticsOf(held, Duration.ofMillis(300));
            assertNotNull(published, "the publish of the held version is answered");
            assertEquals("kept", published.path("diagnostics").get(0).path("message").asText());
            ClangdSession.Held never = new ClangdSession.Held(uri, 9);
            long started = System.nanoTime();
            org.junit.jupiter.api.Assertions.assertNull(session.diagnosticsOf(never, Duration.ofMillis(300)),
                "a version clangd never published is answered null");
            assertTrue(System.nanoTime() - started >= Duration.ofMillis(250).toNanos(),
                "the wait for a version never published lasted about the bound");
        } finally {
            session.close();
        }
    }

    @Test
    void aLowerVersionPublishArrivingAfterAHigherOneDoesNotReplaceIt() throws IOException {
        ClangdInstall install = stub("publish");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            session.editorOpen(file, "int main() {}", 3);
            session.request("test/publish", uriParams(uri), BOUND);
            ClangdSession.Held held = session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> docs.get(file));
            JsonNode kept = session.diagnosticsOf(held, Duration.ofMillis(300));
            assertNotNull(kept, "the version-3 publish is kept");
            assertEquals("kept", kept.path("diagnostics").get(0).path("message").asText());
            org.junit.jupiter.api.Assertions.assertNull(session.diagnosticsOf(new ClangdSession.Held(uri, 2), Duration.ofMillis(300)),
                "the version-2 publish that arrived after version 3 was dropped");
        } finally {
            session.close();
        }
    }

    @Test
    void primeThenAcquireClosesFirstAndOpensAtAHigherVersionAndReleaseClosesOnce() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            session.prime(file, "int main() {}");
            ClangdSession.Held held = session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> {
                sync(session);
                assertEquals(List.of("textDocument/didOpen", "textDocument/didClose", "textDocument/didOpen"),
                    sequence(dir, uri));
                return docs.get(file);
            });
            assertTrue(held.version() > versionOf(firstWith(dir, "textDocument/didOpen", uri)),
                "the acquire opens above the primed version");
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "textDocument/didClose", "textDocument/didOpen",
                "textDocument/didClose"), sequence(dir, uri));
        } finally {
            session.close();
        }
    }

    @Test
    void primeThenEditorOpenClosesFirstAndHoldsTheFileAtTheEditorsVersion() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            session.prime(file, "int main() {}");
            session.editorOpen(file, "int main() {}", 4);
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "textDocument/didClose", "textDocument/didOpen"),
                sequence(dir, uri));
            assertEquals(4, versionOf(messages(dir, "textDocument/didOpen", uri).get(1)));
            ClangdSession.Held held = session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> docs.get(file));
            assertEquals(4, held.version());
        } finally {
            session.close();
        }
    }

    @Test
    void primeThenWithDocumentClosesFirstThenOpensRequestsAndCloses() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            session.prime(file, "int main() {}");
            session.withDocument(file, "int main() {}",
                held -> session.request("test/use", uriParams(held.uri()), BOUND));
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "textDocument/didClose", "textDocument/didOpen",
                "test/use", "textDocument/didClose"), sequence(dir, uri));
        } finally {
            session.close();
        }
    }

    @Test
    void aPrimedFileReopenedByTheEditorAnswersThePublishOfTheSecondOpen() throws IOException {
        ClangdInstall install = stub("openpublish");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            session.prime(file, "int main() {}");
            sync(session);
            session.editorOpen(file, "int main() {}", 1);
            sync(session);
            ClangdSession.Held held = session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> docs.get(file));
            JsonNode published = session.diagnosticsOf(held, Duration.ofMillis(300));
            assertNotNull(published, "the publish of the editor's open is answered");
            assertEquals("open number 2", published.path("diagnostics").get(0).path("message").asText(),
                "the publish of the second open replaces the first at the same version");
        } finally {
            session.close();
        }
    }

    @Test
    void acquireOfAFileNeverPrimedAndNotHeldSendsNoCloseBeforeItsOpen() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            ClangdSession.Held held = session.withDocuments(java.util.Map.of(file, "int main() {}"), docs -> {
                sync(session);
                assertEquals(List.of("textDocument/didOpen"), sequence(dir, uri));
                return docs.get(file);
            });
            assertTrue(held.version() >= 2, "the version is not 1: " + held.version());
        } finally {
            session.close();
        }
    }

    @Test
    void primeSendsOneDidOpenAndNoDidClose() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            session.prime(file, "int main() {}");
            sync(session);
            assertEquals(List.of("textDocument/didOpen"), sequence(dir, uri));
        } finally {
            session.close();
        }
    }

    @Test
    void aFirstUseOfAnUnheldFileOpensItAndClosesItAroundTheRequest() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            JsonNode answer = session.withDocument(file, "int main() {}",
                held -> session.request("test/use", uriParams(held.uri()), BOUND));
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "test/use", "textDocument/didClose"), sequence(dir, uri));
            JsonNode open = firstWith(dir, "textDocument/didOpen", uri);
            assertEquals("int main() {}", open.path("params").path("textDocument").path("text").asText());
            assertEquals("cpp", open.path("params").path("textDocument").path("languageId").asText());
            assertEquals(1, versionOf(open));
            assertNotNull(answer);
            assertEquals("test/use", answer.path("echo").asText());
        } finally {
            session.close();
        }
    }

    @Test
    void aSecondUseOfTheSameUriTakesALaterVersionAndAnotherUriHasItsOwnCounter() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            Path other = dir.resolve("shape.cpp");
            session.withDocument(file, "int main() {}", held -> session.request("test/use", uriParams(held.uri()), BOUND));
            session.withDocument(file, "int main() {}", held -> session.request("test/use", uriParams(held.uri()), BOUND));
            session.withDocument(other, "void f() {}", held -> session.request("test/use", uriParams(held.uri()), BOUND));
            sync(session);
            List<JsonNode> opens = messages(dir, "textDocument/didOpen", file.toUri().toString());
            assertEquals(2, opens.size(), "two didOpen for the uri");
            assertTrue(versionOf(opens.get(1)) > versionOf(opens.get(0)),
                "the second version is greater than the first: " + versionOf(opens.get(0)) + " then " + versionOf(opens.get(1)));
            assertEquals(1, versionOf(firstWith(dir, "textDocument/didOpen", other.toUri().toString())));
        } finally {
            session.close();
        }
    }

    @Test
    void aRequestOnAHeldFileSendsNoOpenOrCloseAndUsesTheHeldVersion() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            assertTrue(session.editorOpen(file, "int main() {}", 7), "the editor opened the file");
            int[] heldVersion = new int[1];
            session.withDocument(file, "ignored", held -> {
                heldVersion[0] = held.version();
                return session.request("test/use", uriParams(held.uri()), BOUND);
            });
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "test/use"), sequence(dir, uri));
            assertEquals(7, heldVersion[0], "the request is given the version the session holds");
        } finally {
            session.close();
        }
    }

    @Test
    void anEditorChangeSendsItsTextAndVersionAndACloseEndsTheHold() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            assertTrue(session.editorOpen(file, "int main() {}", 7), "the editor opened the file");
            assertTrue(session.editorChange(file, MAPPER.readTree("[{\"text\": \"int main() { return 1; }\"}]"), 8), "the editor changed the held file");
            session.editorClose(file);
            session.withDocument(file, "int main() {}", held -> session.request("test/use", uriParams(held.uri()), BOUND));
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "textDocument/didChange", "textDocument/didClose",
                "textDocument/didOpen", "test/use", "textDocument/didClose"), sequence(dir, uri));
            JsonNode change = firstWith(dir, "textDocument/didChange", uri);
            assertEquals("int main() { return 1; }",
                change.path("params").path("contentChanges").get(0).path("text").asText());
            assertEquals(8, versionOf(change));
        } finally {
            session.close();
        }
    }

    @Test
    void anEditorChangeOnAFileTheEditorDidNotOpenSendsNothingAndIsRefused() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            assertFalse(session.editorChange(file, MAPPER.readTree("[{\"text\": \"int main() { return 1; }\"}]"), 2), "a change of an unheld file is refused");
            sync(session);
            assertEquals(List.of(), sequence(dir, uri));
        } finally {
            session.close();
        }
    }

    @Test
    void withDocumentsOpensEachUnheldFileOnceAndClosesEachOnceAlsoWhenTheRequestThrows() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path first = dir.resolve("circle.cpp");
            Path second = dir.resolve("square.cpp");
            java.util.Map<Path, String> texts = new java.util.LinkedHashMap<>();
            texts.put(first, "int a() { return 1; }");
            texts.put(second, "int b() { return 2; }");
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> session.withDocuments(texts, docs -> {
                    throw new IllegalStateException("the request fails");
                }), "the exception of the request reaches the caller");
            sync(session);
            for (Path file : texts.keySet()) {
                assertEquals(List.of("textDocument/didOpen", "textDocument/didClose"), sequence(dir, file.toUri().toString()),
                    "each file is opened once and closed once though the request threw: " + file);
            }
        } finally {
            session.close();
        }
    }

    @Test
    void withDocumentsLeavesAFileTheEditorHoldsOpenAndSendsNothingForIt() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path held = dir.resolve("circle.cpp");
            Path unheld = dir.resolve("square.cpp");
            session.editorOpen(held, "int main() {}", 5);
            java.util.Map<Path, String> texts = new java.util.LinkedHashMap<>();
            texts.put(held, "saved text");
            texts.put(unheld, "int b() { return 2; }");
            java.util.Map<Path, ClangdSession.Held> given = session.withDocuments(texts, docs -> docs);
            sync(session);
            assertEquals(5, given.get(held).version(), "the held file is given at the editor's version");
            assertEquals(List.of("textDocument/didOpen"), sequence(dir, held.toUri().toString()),
                "nothing is sent for the held file and it is not closed");
            assertEquals(List.of("textDocument/didOpen", "textDocument/didClose"), sequence(dir, unheld.toUri().toString()),
                "the unheld file of the same call is opened and closed");
        } finally {
            session.close();
        }
    }

    @Test
    void twoRequestsOnTheSameUnheldFileDoNotInterleaveTheirOpenAndClose() throws IOException, InterruptedException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            Path file = dir.resolve("circle.cpp");
            String uri = file.toUri().toString();
            Runnable job = () -> session.withDocument(file, "int main() {}", held -> {
                pause();
                return session.request("test/use", uriParams(held.uri()), BOUND);
            });
            Thread first = new Thread(job);
            Thread second = new Thread(job);
            first.start();
            second.start();
            first.join();
            second.join();
            sync(session);
            assertEquals(List.of("textDocument/didOpen", "test/use", "textDocument/didClose",
                "textDocument/didOpen", "test/use", "textDocument/didClose"), sequence(dir, uri));
        } finally {
            session.close();
        }
    }
}
