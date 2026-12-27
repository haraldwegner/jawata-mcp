package org.jawata.cpp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * A folder under /tmp holding a python3 stand-in named clangd: with --version it prints the given line; otherwise it
 * logs its launch and its argv and speaks minimal JSON-RPC on stdin and stdout. Sprint 35a M8 slice C1.
 */
final class ClangdStubFolder {

    private static final String SCRIPT = """
#!/usr/bin/env python3
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
VERSION = "%VERSION%"
PUBLISHING = os.path.exists(os.path.join(HERE, "publishing.flag"))
OPEN = set()
args = sys.argv[1:]

def append(name, text):
    with open(os.path.join(HERE, name), "a") as f:
        f.write(text)

if "--version" in args:
    print(VERSION)
    sys.exit(0)

append("launches.log", "launch\\n")
append("argv.txt", "".join(a + "\\n" for a in args))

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

def log_message(msg):
    method = msg.get("method")
    if method is None:
        return
    if method == "textDocument/didOpen":
        doc = msg.get("params", {}).get("textDocument", {})
        text = doc.get("text", "")
        append("received.log", method + "\\t" + doc.get("uri", "") + "\\t" + str(len(text)) + "\\t" + str(doc.get("version", "")) + "\\n")
    else:
        append("received.log", method + "\\n")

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
    method = msg.get("method")
    log_message(msg)
    if method == "exit":
        break
    if PUBLISHING and method == "textDocument/didOpen":
        doc = msg["params"]["textDocument"]
        if doc["uri"] not in OPEN:
            OPEN.add(doc["uri"])
            send({"jsonrpc": "2.0", "method": "textDocument/publishDiagnostics", "params": {"uri": doc["uri"], "version": doc["version"], "diagnostics": []}})
        continue
    if PUBLISHING and method == "textDocument/didClose":
        OPEN.discard(msg["params"]["textDocument"]["uri"])
        continue
    if method is None or "id" not in msg:
        continue
    rid = msg["id"]
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": rid, "result": {"capabilities": {}, "serverInfo": {"name": "clangd", "version": "stub"}}})
    elif method == "shutdown":
        send({"jsonrpc": "2.0", "id": rid, "result": None})
    elif PUBLISHING and method == "textDocument/documentLink":
        send({"jsonrpc": "2.0", "id": rid, "result": []})
    else:
        send({"jsonrpc": "2.0", "id": rid, "result": {"echo": method}})
""";

    private final Path folder;

    private ClangdStubFolder(Path folder) {
        this.folder = folder;
    }

    static ClangdStubFolder make(String versionLine) {
        try {
            Path dir = Files.createTempDirectory(Path.of("/tmp"), "jawata-clangd-stub-");
            Path script = dir.resolve("clangd");
            Files.writeString(script, SCRIPT.replace("%VERSION%", versionLine));
            if (!script.toFile().setExecutable(true)) {
                throw new IllegalStateException("the stub is not executable: " + script);
            }
            return new ClangdStubFolder(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A stub that publishes its diagnostics the way the measured clangd does; see the SCRIPT's publishing branch. */
    static ClangdStubFolder publishing(String versionLine) {
        ClangdStubFolder stub = make(versionLine);
        try {
            Files.writeString(stub.folder.resolve("publishing.flag"), "on");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return stub;
    }

    Path folder() {
        return folder;
    }

    String pathValue() {
        return folder.toString();
    }

    int launches() {
        try {
            Path log = folder.resolve("launches.log");
            return Files.exists(log) ? Files.readAllLines(log).size() : 0;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every line the stub logged for the messages it received, in order. */
    private List<String> logLines() {
        try {
            Path log = folder.resolve("received.log");
            return Files.exists(log) ? Files.readAllLines(log) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The method of every message received, in order. */
    List<String> received() {
        return logLines().stream().map(line -> line.split("\t", -1)[0]).toList();
    }

    /** The textDocument.uri of every didOpen received, in order. */
    List<String> receivedUris() {
        return logLines().stream().filter(line -> line.startsWith("textDocument/didOpen\t"))
            .map(line -> line.split("\t", -1)[1]).toList();
    }

    /** The length of the text of every didOpen received, in order. */
    List<Integer> receivedTextLengths() {
        return logLines().stream().filter(line -> line.startsWith("textDocument/didOpen\t"))
            .map(line -> Integer.parseInt(line.split("\t", -1)[2])).toList();
    }

    /** The version of every didOpen received, in order, as the text the stub logged it with. */
    List<String> receivedVersions() {
        return logLines().stream().filter(line -> line.startsWith("textDocument/didOpen\t"))
            .map(line -> line.split("\t", -1)[3]).toList();
    }

    List<String> argv() {
        try {
            Path argv = folder.resolve("argv.txt");
            return Files.exists(argv) ? Files.readAllLines(argv) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
