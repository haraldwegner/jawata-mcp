package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;

/**
 * Sprint 35a C2fix-5 piece 9: the readiness a session answers, over a stand-in clangd that sends no progress, one that
 * indexes at 3 of 10, and one that ends its indexing after about half a second. No real clangd is started by this class.
 */
class ClangdReadinessTest {

    private static final String BOUND = "jawata.cpp.notBegunBoundMillis";

    /**
     * A stand-in clangd. Mode "silent" sends no progress. Mode "indexing" answers initialized with a begin and a report
     * of 3/10 and nothing more. Mode "ending" does the same, then sends the end after about 500 ms.
     */
    private static final String STUB = """
#!/usr/bin/env python3
import json, os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
if "--version" in sys.argv[1:]:
    print("clangd version 23.1.8")
    sys.exit(0)
MODE = open(os.path.join(HERE, "mode")).read().strip()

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

def progress(kind, message=None):
    value = {"kind": kind}
    if message is not None:
        value["message"] = message
    send({"jsonrpc": "2.0", "method": "$/progress", "params": {"token": "backgroundIndexProgress", "value": value}})

stdin = sys.stdin.buffer
while True:
    msg = read_message(stdin)
    if msg is None:
        break
    method = msg.get("method")
    if method == "exit":
        break
    if method == "initialized" and MODE in ("indexing", "ending"):
        progress("begin")
        progress("report", "3/10")
        if MODE == "ending":
            time.sleep(0.5)
            progress("end")
        continue
    if method is None or "id" not in msg:
        continue
    rid = msg["id"]
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": rid, "result": {"capabilities": {}}})
    elif method == "shutdown":
        send({"jsonrpc": "2.0", "id": rid, "result": None})
    else:
        send({"jsonrpc": "2.0", "id": rid, "result": {"echo": method}})
""";

    /** A directory holding the stand-in clangd, in the given mode. */
    private static Path stub(String mode) throws IOException {
        Path dir = Files.createTempDirectory(Path.of("/tmp"), "jawata-readiness-stub-");
        Path script = dir.resolve("clangd");
        Files.writeString(script, STUB);
        Files.writeString(dir.resolve("mode"), mode);
        assertTrue(script.toFile().setExecutable(true), "the stub is executable: " + script);
        return dir;
    }

    /** Starts a session on the stand-in; the caller closes it. */
    private static ClangdSession start(Path stub) throws IOException {
        Path root = Files.createTempDirectory(Path.of("/tmp"), "jawata-readiness-root-");
        return ClangdSession.start(new ClangdInstall(stub.resolve("clangd"), "23.1.8"), root, root);
    }

    private static final String NOT_BEGUN_SENTENCE = "C++ project has not begun indexing yet; ask again in a moment.";

    @Test
    void aSilentClangdYoungerThanTheBoundIsNotBegun() throws Exception {
        ClangdSession session = start(stub("silent"));
        try {
            ClangdSession.Readiness readiness = session.readiness();
            assertEquals(ClangdSession.Readiness.Phase.NOT_BEGUN, readiness.phase());
            assertEquals(NOT_BEGUN_SENTENCE, readiness.sentence());
        } finally {
            session.close();
        }
    }

    @Test
    void aSilentClangdOlderThanTheBoundIsReady() throws Exception {
        System.setProperty(BOUND, "300");
        try {
            ClangdSession session = start(stub("silent"));
            try {
                Thread.sleep(600);
                ClangdSession.Readiness readiness = session.readiness();
                assertEquals(ClangdSession.Readiness.Phase.READY, readiness.phase());
                assertEquals("", readiness.sentence());
            } finally {
                session.close();
            }
        } finally {
            System.clearProperty(BOUND);
        }
    }

    @Test
    void anIndexingClangdAnswersIndexingWithItsCount() throws Exception {
        ClangdSession session = start(stub("indexing"));
        try {
            session.awaitProgress(p -> p.indexing() && p.done() == 3, Duration.ofSeconds(10));
            ClangdSession.Readiness readiness = session.readiness();
            assertEquals(ClangdSession.Readiness.Phase.INDEXING, readiness.phase());
            assertEquals(3, readiness.done());
            assertEquals(10, readiness.total());
            assertEquals("C++ project is indexing, 3 of 10 files; ask again when it is done.", readiness.sentence());
        } finally {
            session.close();
        }
    }

    @Test
    void awaitReadyAnswersReadyAfterTheEnd() throws Exception {
        ClangdSession session = start(stub("ending"));
        try {
            ClangdSession.Readiness readiness = session.awaitReady(Duration.ofSeconds(5));
            assertEquals(ClangdSession.Readiness.Phase.READY, readiness.phase());
        } finally {
            session.close();
        }
    }

    @Test
    void awaitReadyOverASilentClangdEndsAtTheBoundNotTheWholeWait() throws Exception {
        System.setProperty(BOUND, "300");
        try {
            ClangdSession session = start(stub("silent"));
            try {
                long began = System.nanoTime();
                ClangdSession.Readiness readiness = session.awaitReady(Duration.ofSeconds(10));
                long elapsedMillis = Duration.ofNanos(System.nanoTime() - began).toMillis();
                assertEquals(ClangdSession.Readiness.Phase.READY, readiness.phase());
                assertTrue(elapsedMillis < 3000, "awaitReady answered in " + elapsedMillis + " ms, not within 3 s");
            } finally {
                session.close();
            }
        } finally {
            System.clearProperty(BOUND);
        }
    }

    @Test
    void awaitReadyOverAnIndexingClangdAnswersIndexingWhenItsBoundIsSpent() throws Exception {
        ClangdSession session = start(stub("indexing"));
        try {
            long began = System.nanoTime();
            ClangdSession.Readiness readiness = session.awaitReady(Duration.ofMillis(400));
            long elapsedMillis = Duration.ofNanos(System.nanoTime() - began).toMillis();
            assertEquals(ClangdSession.Readiness.Phase.INDEXING, readiness.phase());
            assertTrue(elapsedMillis >= 300 && elapsedMillis < 2000,
                "awaitReady answered after " + elapsedMillis + " ms, not after about 400 ms");
        } finally {
            session.close();
        }
    }
}
