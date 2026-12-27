package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

/**
 * Sprint 35a C2fix-5 piece 4: CppBuild#check and its include walk use the session's document table. A unit or a
 * header the editor holds is checked at the held version, with no didOpen and no didClose of its own; a unit nobody
 * holds is opened once and closed once per check, at a higher version each time; an editor change after a check still
 * reaches clangd and the document stays held. The stand-in clangd records every message, publishes diagnostics for
 * every didOpen and didChange at the version it was given, and links src/report.cpp to include/geometry/util.hpp.
 */
class CppBuildHeldDocumentTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration BOUND = Duration.ofSeconds(10);

    private static final String SCRIPT = """
#!/usr/bin/env python3
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))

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
    return json.loads(stream.read(length).decode("utf-8"))

def send(obj):
    body = json.dumps(obj).encode("utf-8")
    out = sys.stdout.buffer
    out.write(("Content-Length: " + str(len(body)) + "\\r\\n\\r\\n").encode("ascii"))
    out.write(body)
    out.flush()

def record(msg):
    with open(os.path.join(HERE, "received.log"), "a") as f:
        f.write(json.dumps(msg, separators=(",", ":")) + "\\n")

def publish(uri, version):
    send({"jsonrpc": "2.0", "method": "textDocument/publishDiagnostics",
          "params": {"uri": uri, "version": version, "diagnostics": []}})

stdin = sys.stdin.buffer
while True:
    msg = read_message(stdin)
    if msg is None:
        break
    record(msg)
    method = msg.get("method")
    if method == "exit":
        break
    if method in ("textDocument/didOpen", "textDocument/didChange"):
        doc = msg["params"]["textDocument"]
        publish(doc["uri"], doc["version"])
        continue
    if method is None or "id" not in msg:
        continue
    rid = msg["id"]
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": rid, "result": {"capabilities": {}}})
    elif method == "shutdown":
        send({"jsonrpc": "2.0", "id": rid, "result": None})
    elif method == "textDocument/documentLink":
        uri = msg["params"]["textDocument"]["uri"]
        links = []
        if uri.endswith("src/report.cpp"):
            links = [{"target": uri.replace("src/report.cpp", "include/geometry/util.hpp")}]
        send({"jsonrpc": "2.0", "id": rid, "result": links})
    else:
        send({"jsonrpc": "2.0", "id": rid, "result": {"echo": method}})
""";

    private static ClangdInstall stub() throws IOException {
        Path dir = Files.createTempDirectory(Path.of("/tmp"), "jawata-cpp-build-held-stub-");
        Path script = dir.resolve("clangd");
        Files.writeString(script, SCRIPT);
        assertTrue(script.toFile().setExecutable(true), "the stub is executable: " + script);
        return new ClangdInstall(script, "23.1.8");
    }

    /** A three-file sample in its own folder: a unit, a second unit and the header the second unit includes. */
    private static Path sample() throws IOException {
        Path root = Files.createTempDirectory(Path.of("/tmp"), "jawata-cpp-build-held-sample-");
        write(root, "src/circle.cpp", "int main() { return 0; }\n");
        write(root, "src/report.cpp", "#include \"geometry/util.hpp\"\nint report() { return 0; }\n");
        write(root, "include/geometry/util.hpp", "int util();\n");
        Files.createDirectories(root.resolve("build"));
        return root;
    }

    private static void write(Path root, String relative, String text) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private static Path unitOf(Path root, String relative) {
        return root.resolve(relative).toAbsolutePath().normalize();
    }

    private static ClangdSession sessionOn(ClangdInstall install, Path root) {
        return ClangdSession.start(install, root, root.resolve("build"));
    }

    private static List<JsonNode> received(Path stubDir) throws IOException {
        List<JsonNode> out = new ArrayList<>();
        Path log = stubDir.resolve("received.log");
        if (Files.exists(log)) {
            for (String line : Files.readAllLines(log)) {
                if (!line.isBlank()) {
                    out.add(MAPPER.readTree(line));
                }
            }
        }
        return out;
    }

    private static String uriOf(JsonNode message) {
        return message.path("params").path("textDocument").path("uri").asText("");
    }

    /** The messages with this method that name this uri, in the order received. */
    private static List<JsonNode> messages(Path stubDir, String method, String uri) throws IOException {
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode message : received(stubDir)) {
            if (method.equals(message.path("method").asText()) && uri.equals(uriOf(message))) {
                out.add(message);
            }
        }
        return out;
    }

    private static List<Integer> versions(Path stubDir, String method, String uri) throws IOException {
        List<Integer> out = new ArrayList<>();
        for (JsonNode message : messages(stubDir, method, uri)) {
            out.add(message.path("params").path("textDocument").path("version").asInt());
        }
        return out;
    }

    /** Waits until the stub has answered a request sent now, so every notification before it is recorded. */
    private static void sync(ClangdSession session) {
        session.request("test/sync", MAPPER.createObjectNode(), BOUND);
    }

    @Test
    void aCheckOfAUnitTheEditorHoldsSendsNoOpenAndNoCloseForIt() throws Exception {
        ClangdInstall install = stub();
        Path stubDir = install.executable().getParent();
        Path root = sample();
        ClangdSession session = sessionOn(install, root);
        try {
            Path circle = unitOf(root, "src/circle.cpp");
            String uri = circle.toUri().toString();
            assertTrue(session.editorOpen(circle, Files.readString(circle), 7), "the editor opened the unit");
            List<CppBuild.Problem> problems = new CppBuild(session, new IncludeGraph(), BOUND)
                .check(List.of(circle)).problems().get(circle);
            sync(session);
            assertFalse(problems.stream().anyMatch(p -> p.message().startsWith("clangd gave no answer")),
                "the held version was published and awaited: " + problems);
            assertEquals(1, messages(stubDir, "textDocument/didOpen", uri).size(), "only the editor's own didOpen");
            assertEquals(0, messages(stubDir, "textDocument/didClose", uri).size(),
                "a check does not close the editor's document");
        } finally {
            session.close();
        }
    }

    @Test
    void aCheckOfAUnitNobodyHoldsOpensItOnceAndClosesItOnceAndASecondCheckOpensAHigherVersion() throws Exception {
        ClangdInstall install = stub();
        Path stubDir = install.executable().getParent();
        Path root = sample();
        ClangdSession session = sessionOn(install, root);
        try {
            Path circle = unitOf(root, "src/circle.cpp");
            String uri = circle.toUri().toString();
            CppBuild build = new CppBuild(session, new IncludeGraph(), BOUND);
            build.check(List.of(circle));
            sync(session);
            assertEquals(1, messages(stubDir, "textDocument/didOpen", uri).size(), "the first check opens the unit once");
            assertEquals(1, messages(stubDir, "textDocument/didClose", uri).size(), "the first check closes the unit once");
            build.check(List.of(circle));
            sync(session);
            List<Integer> opens = versions(stubDir, "textDocument/didOpen", uri);
            assertEquals(2, opens.size(), "the second check opens the unit again");
            assertTrue(opens.get(1) > opens.get(0), "the second open is at a higher version: " + opens);
        } finally {
            session.close();
        }
    }

    @Test
    void aCheckWhoseDiagnosticsStepThrowsLeavesNoDocumentOpenInClangd() throws Exception {
        ClangdInstall install = stub();
        Path stubDir = install.executable().getParent();
        Path root = sample();
        ClangdSession session = sessionOn(install, root);
        try {
            Path circle = unitOf(root, "src/circle.cpp");
            String uri = circle.toUri().toString();
            // no include graph: the step that records the unit's includes throws a NullPointerException, not a Failure
            CppBuild broken = new CppBuild(session, null, BOUND);
            org.junit.jupiter.api.Assertions.assertThrows(NullPointerException.class, () -> broken.check(List.of(circle)),
                "the exception of the diagnostics step reaches the caller of check");
            sync(session);
            int opens = messages(stubDir, "textDocument/didOpen", uri).size();
            assertTrue(opens >= 1, "the check opened the unit");
            assertEquals(opens, messages(stubDir, "textDocument/didClose", uri).size(),
                "every open of the unit is followed by a close, though the check threw");
            new CppBuild(session, new IncludeGraph(), BOUND).check(List.of(circle));
            sync(session);
            List<Integer> versions = versions(stubDir, "textDocument/didOpen", uri);
            assertEquals(opens + 1, versions.size(), "the second check opens the unit again");
            assertTrue(versions.get(versions.size() - 1) > versions.get(0), "the second open is at a higher version: " + versions);
        } finally {
            session.close();
        }
    }

    @Test
    void aCheckReachingAHeaderTheEditorHoldsSendsNoOpenAndNoCloseForThatHeader() throws Exception {
        ClangdInstall install = stub();
        Path stubDir = install.executable().getParent();
        Path root = sample();
        ClangdSession session = sessionOn(install, root);
        try {
            Path util = unitOf(root, "include/geometry/util.hpp");
            Path report = unitOf(root, "src/report.cpp");
            String utilUri = util.toUri().toString();
            assertTrue(session.editorOpen(util, Files.readString(util), 4), "the editor opened the header");
            new CppBuild(session, new IncludeGraph(), BOUND).check(List.of(report));
            sync(session);
            assertEquals(1, messages(stubDir, "textDocument/didOpen", utilUri).size(),
                "only the editor's own didOpen for the header");
            assertEquals(0, messages(stubDir, "textDocument/didClose", utilUri).size(),
                "the include walk does not close the header");
        } finally {
            session.close();
        }
    }

    @Test
    void anEditorChangeAfterACheckStillReachesTheStubAndTheDocumentStaysHeld() throws Exception {
        ClangdInstall install = stub();
        Path stubDir = install.executable().getParent();
        Path root = sample();
        ClangdSession session = sessionOn(install, root);
        try {
            Path circle = unitOf(root, "src/circle.cpp");
            String uri = circle.toUri().toString();
            assertTrue(session.editorOpen(circle, Files.readString(circle), 7), "the editor opened the unit");
            new CppBuild(session, new IncludeGraph(), BOUND).check(List.of(circle));
            JsonNode change = MAPPER.readTree("[{\"text\": \"int main() { return 1; }\"}]");
            assertTrue(session.editorChange(circle, change, 8), "the editor changed the held unit");
            sync(session);
            assertEquals(List.of(8), versions(stubDir, "textDocument/didChange", uri),
                "the editor's change reached the stub at the editor's version");
            int held = session.withDocument(circle, "ignored", h -> h.version());
            sync(session);
            assertEquals(8, held, "the document is still held at the editor's version");
            assertEquals(1, messages(stubDir, "textDocument/didOpen", uri).size(), "a request after the check sends no open");
        } finally {
            session.close();
        }
    }
}
