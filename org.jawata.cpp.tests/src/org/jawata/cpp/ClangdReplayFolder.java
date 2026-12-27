package org.jawata.cpp;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A folder under /tmp holding an executable named clangd that answers from a recorded exchange instead of running clangd:
 * it answers --version with the recorded version, initialize with the recorded answer, and nothing else yet.
 * Sprint 35a M9 slice A2 (red stage).
 */
final class ClangdReplayFolder {

    private static final String SCRIPT = """
#!/usr/bin/env python3
import json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ENTRIES = []
with open(os.path.join(HERE, "recording.jsonl"), encoding="utf-8") as f:
    for line in f:
        if line.strip():
            ENTRIES.append(json.loads(line))

ANSWER = None
for e in ENTRIES:
    if e["dir"] == "s2c" and e["msg"].get("id") == 1 and "result" in e["msg"]:
        ANSWER = e["msg"]
        break

if "--version" in sys.argv[1:]:
    print(ANSWER["result"]["serverInfo"]["version"])
    sys.exit(0)

def is_response(msg):
    return "id" in msg and ("result" in msg or "error" in msg)

def answer_to(index):
    rid = ENTRIES[index]["msg"]["id"]
    for e in ENTRIES[index + 1:]:
        msg = e["msg"]
        if e["dir"] == "s2c" and msg.get("id") == rid and is_response(msg):
            return msg
    return None

REQUESTS = []
for i, e in enumerate(ENTRIES):
    msg = e["msg"]
    if e["dir"] == "c2s" and "method" in msg and "id" in msg:
        REQUESTS.append((msg["method"], msg.get("params"), answer_to(i)))

INIT_INDEX = next(i for i, e in enumerate(ENTRIES) if e["dir"] == "c2s" and e["msg"].get("method") == "initialized")
STOP = len(ENTRIES)
for i in range(INIT_INDEX + 1, len(ENTRIES)):
    msg = ENTRIES[i]["msg"]
    if ENTRIES[i]["dir"] == "c2s" and "method" in msg and "id" in msg and msg["id"] != ANSWER["id"]:
        STOP = i
        break
PENDING = [ENTRIES[i]["msg"] for i in range(INIT_INDEX + 1, STOP)
           if ENTRIES[i]["dir"] == "s2c" and not is_response(ENTRIES[i]["msg"])]

ROOT = None

def read_message(stream):
    length = None
    while True:
        line = stream.readline()
        if not line:
            return None
        text = line.decode("ascii", "replace").strip()
        if text == "":
            break
        key, _, value = text.partition(":")
        if key.strip().lower() == "content-length":
            length = int(value.strip())
    return json.loads(stream.read(length).decode("utf-8"))

def send(obj):
    body = json.dumps(obj, ensure_ascii=False).replace("${ROOT}", ROOT).encode("utf-8")
    sys.stdout.buffer.write(("Content-Length: %d\\r\\n\\r\\n" % len(body)).encode("ascii") + body)
    sys.stdout.buffer.flush()

while True:
    message = read_message(sys.stdin.buffer)
    if message is None:
        break
    method = message.get("method")
    if method == "initialize":
        ROOT = message["params"]["rootUri"][len("file://"):].rstrip("/")
        answer = dict(ANSWER)
        answer["id"] = message["id"]
        send(answer)
    elif method == "initialized":
        for pending in PENDING:
            send(pending)
    elif method == "exit":
        sys.exit(0)
    elif method is not None and "id" in message:
        params = json.loads(json.dumps(message.get("params")).replace(ROOT, "${ROOT}"))
        found = None
        for recorded_method, recorded_params, recorded_answer in REQUESTS:
            if recorded_method == method and recorded_params == params and recorded_answer is not None:
                found = recorded_answer
                break
        if found is not None:
            reply = dict(found)
            reply["id"] = message["id"]
            send(reply)
        elif method == "shutdown":
            send({"jsonrpc": "2.0", "id": message["id"], "result": None})
        else:
            send({"jsonrpc": "2.0", "id": message["id"],
                  "error": {"code": -32001, "message": "unrecorded request: " + method}})
""";

    private final Path folder;

    private ClangdReplayFolder(Path folder) {
        this.folder = folder;
    }

    /** Makes the folder with the replay clangd, which answers from the recording text given. */
    static ClangdReplayFolder of(String recordingText) {
        try {
            Path dir = Files.createTempDirectory(Paths.get("/tmp"), "jawata-clangd-replay-");
            Files.writeString(dir.resolve("recording.jsonl"), recordingText);
            Path script = dir.resolve("clangd");
            Files.writeString(script, SCRIPT);
            if (!script.toFile().setExecutable(true)) {
                throw new IllegalStateException("the replay is not executable: " + script);
            }
            return new ClangdReplayFolder(dir);
        } catch (IOException e) {
            throw new IllegalStateException("cannot make the replay folder: " + e.getMessage(), e);
        }
    }

    /** The PATH value with the replay's folder first. */
    String pathValue() {
        return folder.toString() + File.pathSeparator + System.getenv("PATH");
    }

    /** Removes the folder. */
    void close() {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            List<Path> all = walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
            for (Path p : all) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot remove " + folder + ": " + e.getMessage(), e);
        }
    }
}
