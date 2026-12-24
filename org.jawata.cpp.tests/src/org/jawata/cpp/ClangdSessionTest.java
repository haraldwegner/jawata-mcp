package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 35a M8 slice B1: a ClangdSession starts clangd with the designed flags, initializes it, matches answers
 * by id, bounds a silent request, carries the end of stderr on a failed start, and closes through shutdown and exit.
 * The stand-in clangd is a python3 script written into a fresh folder under /tmp for each test.
 */
class ClangdSessionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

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
    send(reply(rid, method))
""";

    private static ClangdInstall stub(String mode) throws IOException {
        Path dir = Files.createTempDirectory(Path.of("/tmp"), "jawata-clangd-session-");
        Path script = dir.resolve("clangd");
        Files.writeString(script, SCRIPT.replace("%MODE%", mode));
        assertTrue(script.toFile().setExecutable(true), "the stub is executable: " + script);
        return new ClangdInstall(script, "23.1.8");
    }

    private static Path folder() throws IOException {
        return Files.createTempDirectory(Path.of("/tmp"), "jawata-clangd-session-dir-");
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

    @Test
    void startRunsTheStubWithTheDesignedFlags() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        Path cc = folder();
        ClangdSession session = ClangdSession.start(install, folder(), cc);
        try {
            assertEquals(List.of("--compile-commands-dir=" + cc.toString(), "--background-index", "--log=error",
                "--limit-results=0", "--limit-references=0"), Files.readAllLines(dir.resolve("argv.txt")),
                "the flags of the start");
        } finally {
            session.close();
        }
    }

    @Test
    void initializeComesFirstThenInitializedWithTheRootAndProgressCapability() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        Path root = folder();
        ClangdSession session = ClangdSession.start(install, root, folder());
        try {
            session.close();
            List<JsonNode> got = received(dir);
            assertTrue(got.size() >= 2, "the stub received initialize and initialized: " + got.size());
            JsonNode init = got.get(0);
            assertEquals("initialize", init.get("method").asText(), "the first message is initialize");
            assertEquals(root.toUri().toString(), init.get("params").get("rootUri").asText(), "the root uri");
            assertTrue(init.get("params").get("capabilities").get("window").get("workDoneProgress").asBoolean(),
                "the work done progress capability");
            assertEquals("initialized", got.get(1).get("method").asText(), "the second message is initialized");
        } finally {
            session.close();
        }
    }

    @Test
    void resultsAreMatchedByIdNotByArrival() throws Exception {
        ClangdInstall install = stub("reverse");
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            CompletableFuture<JsonNode> a = CompletableFuture.supplyAsync(
                () -> session.request("test/a", MAPPER.createObjectNode(), Duration.ofSeconds(10)));
            Thread.sleep(200);
            CompletableFuture<JsonNode> b = CompletableFuture.supplyAsync(
                () -> session.request("test/b", MAPPER.createObjectNode(), Duration.ofSeconds(10)));
            assertEquals("test/a", a.get(10, TimeUnit.SECONDS).get("echo").asText(), "the test/a sender gets its answer");
            assertEquals("test/b", b.get(10, TimeUnit.SECONDS).get("echo").asText(), "the test/b sender gets its answer");
        } finally {
            session.close();
        }
    }

    @Test
    void anUnansweredRequestFailsAtItsBound() throws IOException {
        ClangdInstall install = stub("silent");
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            ClangdSession.Failure failure = assertThrows(ClangdSession.Failure.class,
                () -> session.request("test/silent", MAPPER.createObjectNode(), Duration.ofMillis(300)));
            assertTrue(failure.getMessage().contains("test/silent"), "the message names the method: " + failure.getMessage());
            assertTrue(failure.getMessage().contains("did not answer"), "the message says no answer: " + failure.getMessage());
            assertTrue(failure.getMessage().contains("300 ms"), "the message names the bound: " + failure.getMessage());
            JsonNode other = session.request("test/other", MAPPER.createObjectNode(), Duration.ofSeconds(10));
            assertEquals("test/other", other.get("echo").asText(), "a later request is still answered");
        } finally {
            session.close();
        }
    }

    @Test
    void aStartThatFailsCarriesTheEndOfStderr() throws IOException {
        ClangdInstall install = stub("noisy");
        ClangdSession.Failure failure = assertThrows(ClangdSession.Failure.class,
            () -> ClangdSession.start(install, folder(), folder()));
        assertTrue(failure.getMessage().contains("STUB-LAST-LINE"), "the message carries the last stderr line: " + failure.getMessage());
        assertTrue(failure.getMessage().length() < 10000, "the message is shorter than 10000 characters");
    }

    @Test
    void closeSendsShutdownThenExitAndTheProcessIsGone() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            long pid = session.pid();
            session.close();
            session.close();
            List<JsonNode> got = received(dir);
            int n = got.size();
            assertTrue(n >= 2, "the stub received shutdown and exit");
            assertEquals("shutdown", got.get(n - 2).get("method").asText(), "shutdown comes second to last");
            assertEquals("exit", got.get(n - 1).get("method").asText(), "exit comes last");
            assertFalse(session.alive(), "the session is not alive after close");
            assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "the process is gone");
        } finally {
            session.close();
        }
    }

    @Test
    void aServerRequestIsAnsweredWithANullResult() throws Exception {
        ClangdInstall install = stub("chatty");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            session.request("test/after", MAPPER.createObjectNode(), Duration.ofSeconds(5));
            boolean answered = false;
            for (JsonNode message : received(dir)) {
                JsonNode id = message.get("id");
                if (id != null && "s1".equals(id.asText()) && message.get("method") == null
                    && message.has("result") && message.get("result").isNull()) {
                    answered = true;
                }
            }
            assertTrue(answered, "the server request s1 is answered with a null result and no method");
        } finally {
            session.close();
        }
    }

    @Test
    void aNotificationReachesTheListenerBeforeTheLaterAnswer() throws Exception {
        ClangdInstall install = stub("chatty");
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        List<JsonNode> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            session.addNotificationListener(seen::add);
            session.request("test/after", MAPPER.createObjectNode(), Duration.ofSeconds(5));
            assertEquals(1, seen.size(), "the listener stored exactly one notification");
            assertEquals("$/progress", seen.get(0).get("method").asText(), "the notification's method");
            assertEquals("backgroundIndexProgress", seen.get(0).get("params").get("token").asText(),
                "the notification's token");
        } finally {
            session.close();
        }
    }

    @Test
    void aClangdThatIgnoresEveryEndingSignalIsDestroyedForcibly() throws IOException {
        ClangdInstall install = stub("deaf");
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        long pid = session.pid();
        try {
            session.close(Duration.ofMillis(300));
            assertFalse(session.alive(), "the deaf clangd is gone after close");
        } finally {
            ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly);
        }
    }
}
