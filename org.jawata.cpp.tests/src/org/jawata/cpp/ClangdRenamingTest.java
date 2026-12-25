package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.ltk.core.refactoring.Change;
import org.jawata.spi.lang.RenameRefused;
import org.jawata.spi.lang.Renaming;
import org.jawata.spi.lang.SymbolAddress;
import org.junit.jupiter.api.Test;

class ClangdRenamingTest {

    private static final String SHAPE = "include/geometry/shape.hpp";

    /** The four files the rename of Shape::area touches, in the order of their sorted absolute paths. */
    private static final String[] FOUR = {
        "include/geometry/shape.hpp", "src/circle.cpp", "src/report.cpp", "src/square.cpp"
    };

    private static CppWorkspace workspaceOf(SampleCopy copy) {
        CppWorkspace workspace = new CppWorkspace(() -> System.getenv("PATH"));
        workspace.addProjectAt(copy.root());
        return workspace;
    }

    private static Path fileOf(SampleCopy copy, String relative) {
        return copy.root().resolve(relative).toAbsolutePath().normalize();
    }

    private static List<byte[]> bytesOf(SampleCopy copy) throws IOException {
        List<byte[]> bytes = new ArrayList<>();
        for (String relative : FOUR) {
            bytes.add(Files.readAllBytes(fileOf(copy, relative)));
        }
        return bytes;
    }

    private static Renaming.Prepared renameArea(CppWorkspace workspace, SampleCopy copy) {
        return new ClangdRenaming(workspace).rename(new SymbolAddress.At(fileOf(copy, SHAPE).toString(), 10, 19), "diameter");
    }

    private static int count(String text, String needle) {
        int n = 0;
        int at = text.indexOf(needle);
        while (at >= 0) {
            n++;
            at = text.indexOf(needle, at + needle.length());
        }
        return n;
    }

    @Test
    void theRenameNamesTheFourFilesAndASummary() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            List<byte[]> before = bytesOf(copy);
            Renaming.Prepared prepared = renameArea(workspace, copy);
            List<Path> expected = new ArrayList<>();
            for (String relative : FOUR) {
                expected.add(fileOf(copy, relative));
            }
            assertEquals(expected, prepared.files());
            assertEquals("rename area to diameter in 4 files", prepared.summary());
            List<byte[]> after = bytesOf(copy);
            for (int i = 0; i < before.size(); i++) {
                assertTrue(Arrays.equals(before.get(i), after.get(i)), "written by the rename: " + FOUR[i]);
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void performingTheChangeWritesTheNewNameInAllFourFiles() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            Renaming.Prepared prepared = renameArea(workspace, copy);
            prepared.change().perform(new NullProgressMonitor());

            String report = Files.readString(fileOf(copy, "src/report.cpp"));
            assertTrue(report.contains("first.diameter()") && report.contains("second.diameter()"), "report.cpp: " + report);
            assertFalse(report.contains(".area()"), "report.cpp still names area");

            String shape = Files.readString(fileOf(copy, SHAPE));
            assertTrue(shape.contains("virtual double diameter() const = 0;"), "shape.hpp: " + shape);
            assertEquals(2, count(shape, "double diameter() const override;"), "shape.hpp overrides");
            assertFalse(shape.contains("double area()"), "shape.hpp still declares area");

            for (String relative : new String[] {"src/square.cpp", "src/circle.cpp"}) {
                String text = Files.readString(fileOf(copy, relative));
                assertTrue(text.contains("::diameter() const"), relative + " lacks ::diameter() const");
                assertFalse(text.contains("::area() const"), relative + " still names ::area() const");
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void theUndoGivesBackByteIdenticalFiles() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            List<byte[]> before = bytesOf(copy);
            Renaming.Prepared prepared = renameArea(workspace, copy);
            Change undo = prepared.change().perform(new NullProgressMonitor());
            assertFalse(Arrays.equals(before.get(0), bytesOf(copy).get(0)), "the performed change wrote nothing to shape.hpp");
            undo.perform(new NullProgressMonitor());
            List<byte[]> after = bytesOf(copy);
            for (int i = 0; i < before.size(); i++) {
                assertTrue(Arrays.equals(before.get(i), after.get(i)), "not byte-identical after undo: " + FOUR[i]);
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aSymbolOfASystemHeaderIsRefusedInClangdsOwnSentence() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path report = fileOf(copy, "src/report.cpp");
        String text = Files.readString(report);
        int body = text.indexOf("report_total");
        int ret = text.indexOf("return", body);
        int lineStart = text.lastIndexOf('\n', ret) + 1;
        String edited = "#include <cstddef>\n" + text.substring(0, lineStart) + "    std::size_t counted = 0;\n" + text.substring(lineStart);
        Files.writeString(report, edited);
        String[] lines = edited.split("\n", -1);
        int line = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains("std::size_t counted")) {
                line = i;
                break;
            }
        }
        final int row = line;
        final int column = lines[line].indexOf("size_t");
        CppWorkspace workspace = workspaceOf(copy);
        try {
            List<byte[]> before = bytesOf(copy);
            RenameRefused refused = assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.At(report.toString(), row, column), "counted_type"));
            assertTrue(refused.getMessage().contains("Cannot rename symbol: symbol is not a supported kind"), refused.getMessage());
            List<byte[]> after = bytesOf(copy);
            for (int i = 0; i < before.size(); i++) {
                assertTrue(Arrays.equals(before.get(i), after.get(i)), "written by a refused rename: " + FOUR[i]);
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aNamedAddressIsRefused() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            RenameRefused refused = assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.Named("geometry::Shape::area"), "diameter"));
            assertEquals("A C++ rename needs a position: filePath, line and column.", refused.getMessage());
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aPositionOutsideEveryProjectIsRefused() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            RenameRefused refused = assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.At("/tmp/jawata-no-such-project/x.cpp", 0, 0), "y"));
            assertEquals("No C++ project holds /tmp/jawata-no-such-project/x.cpp.", refused.getMessage());
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aNameThatIsNoIdentifierIsRefusedAndNothingIsWritten() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            List<byte[]> before = bytesOf(copy);
            RenameRefused refused = assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.At(fileOf(copy, SHAPE).toString(), 10, 19), "not valid"));
            assertFalse(refused.getMessage().isBlank(), "an empty refusal");
            List<byte[]> after = bytesOf(copy);
            for (int i = 0; i < before.size(); i++) {
                assertTrue(Arrays.equals(before.get(i), after.get(i)), "written by a refused name: " + FOUR[i]);
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER = new com.fasterxml.jackson.databind.ObjectMapper();

    /** A stand-in clangd: it records each document notification as method and uri, and answers the rename requests. The mode file says "refuse" to answer prepareRename with an error. */
    private static final String STUB = """
#!/usr/bin/env python3
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
if "--version" in sys.argv[1:]:
    print("clangd version 23.1.8")
    sys.exit(0)
MODE = open(os.path.join(HERE, "mode")).read().strip()

def append(text):
    with open(os.path.join(HERE, "received.log"), "a") as f:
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
    return json.loads(stream.read(length).decode("utf-8"))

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
    if method == "exit":
        break
    if method in ("textDocument/didOpen", "textDocument/didClose"):
        append(method + "\\t" + msg["params"]["textDocument"]["uri"] + "\\n")
        continue
    if method is None:
        continue
    if not method.startswith("test/"):
        append(method + "\\n")
    if method == "initialized" and MODE == "indexing":
        send({"jsonrpc": "2.0", "method": "$/progress", "params": {"token": "backgroundIndexProgress", "value": {"kind": "begin"}}})
        send({"jsonrpc": "2.0", "method": "$/progress", "params": {"token": "backgroundIndexProgress", "value": {"kind": "report", "message": "3/10"}}})
        continue
    if "id" not in msg:
        continue
    rid = msg["id"]
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": rid, "result": {"capabilities": {}}})
    elif method == "shutdown":
        send({"jsonrpc": "2.0", "id": rid, "result": None})
    elif method == "textDocument/prepareRename" and MODE == "refuse":
        send({"jsonrpc": "2.0", "id": rid, "error": {"code": -32600, "message": "stub refuses the name"}})
    elif method == "textDocument/prepareRename":
        send({"jsonrpc": "2.0", "id": rid, "result": {"range": {"start": {"line": 10, "character": 19}, "end": {"line": 10, "character": 23}}, "placeholder": "area"}})
    elif method == "textDocument/rename":
        send({"jsonrpc": "2.0", "id": rid, "result": {"changes": {}}})
    else:
        send({"jsonrpc": "2.0", "id": rid, "result": {"echo": method}})
""";

    /** A directory holding the stand-in clangd, in the given mode. */
    private static Path renamingStub(String mode) throws IOException {
        Path dir = Files.createTempDirectory(Path.of("/tmp"), "jawata-renaming-stub-");
        Path script = dir.resolve("clangd");
        Files.writeString(script, STUB);
        Files.writeString(dir.resolve("mode"), mode);
        assertTrue(script.toFile().setExecutable(true), "the stub is executable: " + script);
        return dir;
    }

    /** A workspace whose clangd, found on the path, is the stand-in. */
    private static CppWorkspace workspaceWithStub(SampleCopy copy, Path stub) {
        CppWorkspace workspace = new CppWorkspace(() -> stub + ":" + System.getenv("PATH"));
        workspace.addProjectAt(copy.root());
        return workspace;
    }

    /** The lines the stand-in has recorded so far. */
    private static List<String> recorded(Path stub) throws IOException {
        Path file = stub.resolve("received.log");
        return Files.exists(file) ? Files.readAllLines(file) : List.of();
    }

    /** Waits until the stand-in has answered a request sent now, so every notification before it is recorded. */
    private static void syncStub(ClangdSession session) {
        session.request("test/sync", MAPPER.createObjectNode(), java.time.Duration.ofSeconds(20));
    }

    @Test
    void aRenameOfAFileTheEditorHoldsSendsNoOpenOrCloseOfItsOwn() throws Exception {
        Path stub = renamingStub("normal");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceWithStub(copy, stub);
        try {
            ClangdSession session = workspace.session(workspace.projects().get(0).key()).orElseThrow();
            Path file = fileOf(copy, SHAPE);
            String uri = file.toUri().toString();
            assertTrue(session.editorOpen(file, Files.readString(file), 1), "the editor opened the file");
            syncStub(session);
            int before = recorded(stub).size();
            Renaming.Prepared prepared = new ClangdRenaming(workspace).rename(new SymbolAddress.At(file.toString(), 10, 19), "diameter");
            syncStub(session);
            List<String> during = recorded(stub).subList(before, recorded(stub).size());
            assertFalse(during.stream().anyMatch(line -> line.contains(uri)),
                "the rename sent a document message of its own for the held file: " + during);
            assertTrue(during.contains("textDocument/rename"), "the rename was still asked: " + during);
            assertTrue(prepared != null, "the rename answered");
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    /** Sprint 35a C2fix-5 piece 9, the closing test: a silent clangd older than the not-begun bound does not hold a rename. */
    @Test
    void aRenameOverASilentClangdOlderThanTheBoundAnswersAtOnce() throws Exception {
        System.setProperty("jawata.cpp.notBegunBoundMillis", "300");
        try {
            Path stub = renamingStub("normal");
            SampleCopy copy = SampleCopy.fresh();
            copy.writeCompileDatabase();
            CppWorkspace workspace = workspaceWithStub(copy, stub);
            try {
                workspace.session(workspace.projects().get(0).key()).orElseThrow();
                Thread.sleep(600);
                Path file = fileOf(copy, SHAPE);
                long began = System.nanoTime();
                org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(20),
                    () -> new ClangdRenaming(workspace).rename(new SymbolAddress.At(file.toString(), 10, 19), "diameter"));
                long elapsedMillis = java.time.Duration.ofNanos(System.nanoTime() - began).toMillis();
                assertTrue(elapsedMillis < 5000, "the rename answered in " + elapsedMillis + " ms, not within 5 s");
            } finally {
                workspace.close();
                copy.delete();
            }
        } finally {
            System.clearProperty("jawata.cpp.notBegunBoundMillis");
        }
    }

    /** Sprint 35a C2fix-5 piece 9: a rename over a clangd still indexing refuses with the readiness sentence. */
    @Test
    void aRenameOverAnIndexingClangdRefusesWithTheIndexingSentence() throws Exception {
        Path stub = renamingStub("indexing");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceWithStub(copy, stub);
        try {
            workspace.session(workspace.projects().get(0).key()).orElseThrow();
            Path file = fileOf(copy, SHAPE);
            RuntimeException refused = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> new ClangdRenaming(workspace, java.time.Duration.ofMillis(400))
                    .rename(new SymbolAddress.At(file.toString(), 10, 19), "diameter"));
            assertEquals("C++ project is indexing, 3 of 10 files; ask again when it is done.", refused.getMessage());
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aRenameOfAFileNobodyHoldsOpensItOnceAndClosesItOnce() throws Exception {
        Path stub = renamingStub("normal");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceWithStub(copy, stub);
        try {
            ClangdSession session = workspace.session(workspace.projects().get(0).key()).orElseThrow();
            Path file = fileOf(copy, SHAPE);
            String uri = file.toUri().toString();
            syncStub(session);
            int before = recorded(stub).size();
            new ClangdRenaming(workspace).rename(new SymbolAddress.At(file.toString(), 10, 19), "diameter");
            syncStub(session);
            List<String> during = recorded(stub).subList(before, recorded(stub).size());
            assertEquals(List.of("textDocument/didOpen\t" + uri, "textDocument/prepareRename", "textDocument/rename",
                "textDocument/didClose\t" + uri), during, "one open, the two requests, one close");
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aRenameClangdRefusesStillClosesTheFileNobodyHolds() throws Exception {
        Path stub = renamingStub("refuse");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceWithStub(copy, stub);
        try {
            ClangdSession session = workspace.session(workspace.projects().get(0).key()).orElseThrow();
            Path file = fileOf(copy, SHAPE);
            String uri = file.toUri().toString();
            syncStub(session);
            int before = recorded(stub).size();
            assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.At(file.toString(), 10, 19), "diameter"));
            syncStub(session);
            List<String> during = recorded(stub).subList(before, recorded(stub).size());
            assertEquals(List.of("textDocument/didOpen\t" + uri, "textDocument/prepareRename", "textDocument/didClose\t" + uri),
                during, "the refusal still closes the file nobody holds");
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aRenameLeavesTheEditorsHoldOnTheFileInPlace() throws Exception {
        Path stub = renamingStub("normal");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceWithStub(copy, stub);
        try {
            ClangdSession session = workspace.session(workspace.projects().get(0).key()).orElseThrow();
            Path file = fileOf(copy, SHAPE);
            assertTrue(session.editorOpen(file, Files.readString(file), 1), "the editor opened the file");
            new ClangdRenaming(workspace).rename(new SymbolAddress.At(file.toString(), 10, 19), "diameter");
            com.fasterxml.jackson.databind.node.ArrayNode changes = MAPPER.createArrayNode();
            changes.addObject().put("text", Files.readString(file));
            assertTrue(session.editorChange(file, changes, 2), "the editor's document is still held after the rename");
        } finally {
            workspace.close();
            copy.delete();
        }
    }
}
