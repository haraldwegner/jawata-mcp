package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jawata.spi.lang.NavigationRefused;
import org.jawata.spi.lang.ReferenceScope;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolNavigation.ReferenceKind;
import org.jawata.spi.lang.SymbolNavigation.SymbolHit;
import org.jawata.spi.lang.SymbolNavigation.SymbolQuery;
import org.jawata.spi.lang.SymbolRefs;
import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M9 slice B: the search and definition of the C++ navigation, over the replay clangd of slice A2, which answers
 * from the recorded real exchange of the geometry sample. No real clangd is started by this class.
 */
class ClangdNavigationTest {

    private static final String RECORDED = "/recorded/geometry-sample.exchange.jsonl";
    private static final String COMPILE_COMMANDS = "[{\"directory\":\"/tmp\",\"file\":\"x.cpp\",\"command\":\"c++ -c x.cpp\"}]";

    private static String recordingText() {
        try (InputStream in = ClangdNavigationTest.class.getResourceAsStream(RECORDED)) {
            assertNotNull(in, "the committed recording " + RECORDED + " is in the tests bundle");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + RECORDED + ": " + e.getMessage(), e);
        }
    }

    private static List<String> names(List<SymbolHit> hits) {
        return hits.stream().map(SymbolHit::name).collect(Collectors.toList());
    }

    private static void deleteTree(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path p : walk.sorted((a, b) -> b.compareTo(a)).collect(Collectors.toList())) {
                Files.deleteIfExists(p);
            }
        }
    }

    /** A workspace over the replay clangd with one project folder added; closed by close(). */
    private static final class Fixture implements AutoCloseable {
        final ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        final CppWorkspace workspace = new CppWorkspace(() -> replay.pathValue());
        final ClangdNavigation navigation = new ClangdNavigation(workspace);
        final Path project;

        Fixture() throws IOException {
            project = Files.createTempDirectory(Path.of("/tmp"), "jawata-navproject-");
            Files.writeString(project.resolve("compile_commands.json"), COMPILE_COMMANDS);
            workspace.addProjectAt(project);
            for (ClangdSession session : workspace.sessions(null)) {
                session.awaitProgress(p -> p.phase() == ClangdSession.IndexProgress.Phase.READY, Duration.ofSeconds(10));
            }
        }

        @Override
        public void close() {
            workspace.close();
            replay.close();
            try {
                deleteTree(project);
            } catch (IOException e) {
                throw new IllegalStateException("cannot remove " + project + ": " + e.getMessage(), e);
            }
        }
    }

    @Test
    void searchAreaGivesTheFiveRecordedHitsInTheRecordedOrder() throws Exception {
        try (Fixture f = new Fixture()) {
            List<SymbolHit> hits = f.navigation.search(new SymbolQuery("area", null, 100, null));
            assertEquals(5, hits.size());
            assertEquals(List.of("area", "area", "area", "circle_area", "square_area"), names(hits));
            SymbolHit shape = hits.get(2);
            assertEquals("area", shape.name());
            assertEquals("Method", shape.kind());
            assertEquals("geometry::Shape::area", shape.qualifiedName());
            assertEquals("geometry::Shape", shape.containingType());
            assertEquals(Boolean.FALSE, shape.binary());
            assertEquals(Integer.valueOf(10), shape.line());
            assertEquals(Integer.valueOf(19), shape.column());
            assertEquals(f.project.resolve("include/geometry/shape.hpp").toString(), shape.filePath());
        }
    }

    @Test
    void theGlobPatternKeepsOnlyTheNamesItMatchesAsAWhole() throws Exception {
        try (Fixture f = new Fixture()) {
            assertEquals(List.of("area", "area", "area"),
                names(f.navigation.search(new SymbolQuery("area*", null, 100, null))));
            assertEquals(List.of("area", "area", "area", "circle_area", "square_area"),
                names(f.navigation.search(new SymbolQuery("*area", null, 100, null))));
        }
    }

    @Test
    void theKindKeepsOnlyTheHitsOfThatKindIgnoringCase() throws Exception {
        try (Fixture f = new Fixture()) {
            assertEquals(5, f.navigation.search(new SymbolQuery("area", "Method", 100, null)).size());
            assertTrue(f.navigation.search(new SymbolQuery("area", "Class", 100, null)).isEmpty());
            assertEquals(5, f.navigation.search(new SymbolQuery("area", "method", 100, null)).size());
        }
    }

    @Test
    void theWindowGivesTheFirstHitsOnly() throws Exception {
        try (Fixture f = new Fixture()) {
            List<SymbolHit> all = f.navigation.search(new SymbolQuery("area", null, 100, null));
            List<SymbolHit> two = f.navigation.search(new SymbolQuery("area", null, 2, null));
            assertEquals(all.subList(0, 2), two);
        }
    }

    @Test
    void definitionAnswersTheHitOfTheAddressOrNothing() throws Exception {
        try (Fixture f = new Fixture()) {
            Optional<SymbolHit> found = f.navigation.definition("geometry::Shape::area", null);
            assertTrue(found.isPresent(), "the definition of geometry::Shape::area is found");
            assertEquals(Integer.valueOf(10), found.get().line());
            assertEquals(f.project.resolve("include/geometry/shape.hpp").toString(), found.get().filePath());
            assertFalse(f.navigation.definition("geometry::Nope::area", null).isPresent());
        }
    }

    @Test
    void aWorkspaceWithoutAProjectAndAnUnknownProjectKeyAnswerNoHits() throws Exception {
        ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        try {
            ClangdNavigation empty = new ClangdNavigation(new CppWorkspace(() -> replay.pathValue()));
            assertTrue(empty.search(new SymbolQuery("area", null, 100, null)).isEmpty());
        } finally {
            replay.close();
        }
        try (Fixture f = new Fixture()) {
            assertTrue(f.navigation.search(new SymbolQuery("area", null, 100, "no-such-project")).isEmpty());
        }
    }

    @Test
    void theReferenceKindsAreExactlyReferencesAndImplementations() {
        ClangdNavigation empty = new ClangdNavigation(new CppWorkspace(() -> ""));
        assertEquals(Set.of(ReferenceKind.REFERENCES, ReferenceKind.IMPLEMENTATIONS), empty.referenceKinds());
    }

    @Test
    void referencesOfTheNamedMethodGiveTheFiveRecordedRowsInTheRecordedOrder() throws Exception {
        try (Fixture f = new Fixture()) {
            writeSources(f.project);
            SymbolRefs refs = f.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.Named("geometry::Shape::area"), null);
            assertFiveRecordedRows(f, refs);
            assertEquals("geometry::Shape::area", refs.subject().symbol());
            assertEquals("Method", refs.subject().symbolKind());
            assertEquals("geometry::Shape", refs.subject().containingType());
        }
    }

    @Test
    void referencesOfThePositionGiveTheSameFiveRows() throws Exception {
        try (Fixture f = new Fixture()) {
            writeSources(f.project);
            SymbolRefs refs = f.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.At(f.project.resolve("include/geometry/shape.hpp").toString(), 10, 19), null);
            assertFiveRecordedRows(f, refs);
            assertEquals(f.project.resolve("include/geometry/shape.hpp") + ":10:19", refs.subject().symbol());
            assertEquals(null, refs.subject().symbolKind());
            assertEquals(null, refs.subject().containingType());
        }
    }

    @Test
    void implementationsOfTheNamedMethodGiveTheTwoOverridesOfTheRecording() throws Exception {
        try (Fixture f = new Fixture()) {
            writeSources(f.project);
            SymbolRefs refs = f.navigation.references(ReferenceKind.IMPLEMENTATIONS,
                new SymbolAddress.Named("geometry::Shape::area"), null);
            String shape = f.project.resolve("include/geometry/shape.hpp").toString();
            assertEquals(2, refs.rows().size());
            assertEquals(2, refs.total());
            assertFalse(refs.truncated());
            assertEquals(shape, refs.rows().get(0).filePath());
            assertEquals(Integer.valueOf(16), refs.rows().get(0).line());
            assertEquals(Integer.valueOf(11), refs.rows().get(0).column());
            assertEquals(Integer.valueOf(25), refs.rows().get(1).line());
            assertEquals(Integer.valueOf(11), refs.rows().get(1).column());
            assertEquals("Method", refs.rows().get(0).kind());
            assertEquals("area", refs.rows().get(0).name());
            assertEquals("area", refs.rows().get(0).method());
            assertEquals("area", refs.subject().method());
        }
    }

    @Test
    void theMaxResultsCutsTheRowsAndSaysSo() throws Exception {
        try (Fixture f = new Fixture()) {
            writeSources(f.project);
            SymbolRefs refs = f.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.Named("geometry::Shape::area"), new ReferenceScope(null, null, 2));
            assertEquals(2, refs.rows().size());
            assertEquals(5, refs.total());
            assertTrue(refs.truncated());
        }
    }

    @Test
    void methodReferencesIsRefusedAsNotApplicableToC() throws Exception {
        try (Fixture f = new Fixture()) {
            NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
                f.navigation.references(ReferenceKind.METHOD_REFERENCES, new SymbolAddress.Named("geometry::Shape::area"), null));
            assertEquals("NOT_APPLICABLE", refused.code());
        }
    }

    @Test
    void anUnknownNameAndAPositionWithoutAFileAreRefused() throws Exception {
        try (Fixture f = new Fixture()) {
            NavigationRefused unknown = assertThrows(NavigationRefused.class, () ->
                f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.Named("geometry::Nope::area"), null));
            assertEquals("SYMBOL_NOT_FOUND", unknown.code());
            NavigationRefused noFile = assertThrows(NavigationRefused.class, () ->
                f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.At(null, -1, -1), null));
            assertEquals("INVALID_PARAMETER", noFile.code());
        }
    }

    @Test
    void aWorkspaceWithoutAProjectRefusesWithProjectNotLoaded() {
        ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        try {
            ClangdNavigation empty = new ClangdNavigation(new CppWorkspace(() -> replay.pathValue()));
            NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
                empty.references(ReferenceKind.REFERENCES, new SymbolAddress.Named("geometry::Shape::area"), null));
            assertEquals("PROJECT_NOT_LOADED", refused.code());
        } finally {
            replay.close();
        }
    }

    /** The two sources the references read, written with the texts the recording opened them with. */
    private static void writeSources(Path project) throws IOException {
        Files.createDirectories(project.resolve("include/geometry"));
        Files.createDirectories(project.resolve("src"));
        Files.writeString(project.resolve("include/geometry/shape.hpp"), SHAPE_HPP);
        Files.writeString(project.resolve("src/report.cpp"), REPORT_CPP);
    }

    /** The five recorded rows of the references of geometry::Shape::area, in the recorded order, with their subject. */
    private static void assertFiveRecordedRows(Fixture f, SymbolRefs refs) {
        String shape = f.project.resolve("include/geometry/shape.hpp").toString();
        String report = f.project.resolve("src/report.cpp").toString();
        assertEquals(5, refs.total());
        assertFalse(refs.truncated());
        assertEquals(5, refs.rows().size());
        assertEquals(shape, refs.rows().get(0).filePath());
        assertEquals(Integer.valueOf(10), refs.rows().get(0).line());
        assertEquals(Integer.valueOf(19), refs.rows().get(0).column());
        assertEquals(Integer.valueOf(23), refs.rows().get(0).endColumn());
        assertEquals(Integer.valueOf(16), refs.rows().get(1).line());
        assertEquals(Integer.valueOf(25), refs.rows().get(2).line());
        assertEquals(report, refs.rows().get(3).filePath());
        assertEquals(Integer.valueOf(5), refs.rows().get(3).line());
        assertEquals(Integer.valueOf(27), refs.rows().get(3).column());
        assertEquals(Integer.valueOf(31), refs.rows().get(3).endColumn());
        assertEquals("const double a = first.area();", refs.rows().get(3).context());
        assertEquals(report, refs.rows().get(4).filePath());
        assertEquals(Integer.valueOf(6), refs.rows().get(4).line());
        assertEquals(Integer.valueOf(28), refs.rows().get(4).column());
        assertEquals(Integer.valueOf(32), refs.rows().get(4).endColumn());
        assertEquals("const double b = second.area();", refs.rows().get(4).context());
        for (int i = 0; i < 5; i++) {
            assertEquals("reference", refs.rows().get(i).referenceKind());
            assertEquals(Boolean.TRUE, refs.rows().get(i).resolved());
        }
    }

    private static final String SHAPE_HPP = String.join("\n",
        "#ifndef GEOMETRY_SHAPE_HPP",
        "#define GEOMETRY_SHAPE_HPP",
        "",
        "#include \"geometry/util.hpp\"",
        "",
        "namespace geometry {",
        "",
        "class Shape {",
        "public:",
        "    virtual ~Shape() = default;",
        "    virtual double area() const = 0;",
        "};",
        "",
        "class Square : public Shape {",
        "public:",
        "    explicit Square(double side);",
        "    double area() const override;",
        "",
        "private:",
        "    double side_;",
        "};",
        "",
        "class Circle : public Shape {",
        "public:",
        "    explicit Circle(double radius);",
        "    double area() const override;",
        "",
        "private:",
        "    double radius_;",
        "};",
        "",
        "double square_area(double side);",
        "double circle_area(double radius);",
        "double standalone_value();",
        "double report_total(const Shape& first, const Shape& second);",
        "",
        "}  // namespace geometry",
        "",
        "#endif  // GEOMETRY_SHAPE_HPP",
        "");

    private static final String REPORT_CPP = String.join("\n",
        "#include \"geometry/shape.hpp\"",
        "",
        "namespace geometry {",
        "",
        "double report_total(const Shape& first, const Shape& second) {",
        "    const double a = first.area();",
        "    const double b = second.area();",
        "    return a + b;",
        "}",
        "",
        "}  // namespace geometry",
        "");

    @Test
    void searchWhileTheProjectIsIndexingIsRefusedWithTheCount() throws Exception {
        NavigationRefused refused = refusalWhileLoading(n -> n.search(new SymbolQuery("area", null, 100, null)));
        assertEquals("PROJECT_LOADING", refused.code());
        assertTrue(refused.getMessage().contains("5 of 6"), refused.getMessage());
    }

    @Test
    void referencesWhileTheProjectIsIndexingAreRefusedWithTheCount() throws Exception {
        NavigationRefused refused = refusalWhileLoading(n ->
            n.references(ReferenceKind.REFERENCES, new SymbolAddress.Named("geometry::Shape::area"), null));
        assertEquals("PROJECT_LOADING", refused.code());
        assertTrue(refused.getMessage().contains("5 of 6"), refused.getMessage());
    }

    @Test
    void definitionWhileTheProjectIsIndexingIsRefusedWithTheCount() throws Exception {
        NavigationRefused refused = refusalWhileLoading(n -> n.definition("geometry::Shape::area", null));
        assertEquals("PROJECT_LOADING", refused.code());
        assertTrue(refused.getMessage().contains("5 of 6"), refused.getMessage());
    }

    /** Sprint 35a C2fix-5 piece 9: the sessions of this class answer the not-begun bound of 100 ms, so a silent clangd is ready. */
    @org.junit.jupiter.api.BeforeAll
    static void notBegunBoundIsAHundredMillis() {
        System.setProperty("jawata.cpp.notBegunBoundMillis", "100");
    }

    @org.junit.jupiter.api.AfterAll
    static void notBegunBoundIsCleared() {
        System.clearProperty("jawata.cpp.notBegunBoundMillis");
    }

    /**
     * A stand-in clangd for the readiness tests of piece 9. Mode "indexing" answers initialized with a begin and a report of
     * 3/10; mode "silent" sends no progress. Every request is answered with an empty result.
     */
    private static final String READINESS_STUB = """
#!/usr/bin/env python3
import json, os, sys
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

stdin = sys.stdin.buffer
while True:
    msg = read_message(stdin)
    if msg is None:
        break
    method = msg.get("method")
    if method == "exit":
        break
    if method == "initialized" and MODE == "indexing":
        send({"jsonrpc": "2.0", "method": "$/progress", "params": {"token": "backgroundIndexProgress", "value": {"kind": "begin"}}})
        send({"jsonrpc": "2.0", "method": "$/progress", "params": {"token": "backgroundIndexProgress", "value": {"kind": "report", "message": "3/10"}}})
        continue
    if method is None or "id" not in msg:
        continue
    rid = msg["id"]
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": rid, "result": {"capabilities": {}}})
    elif method == "shutdown":
        send({"jsonrpc": "2.0", "id": rid, "result": None})
    else:
        send({"jsonrpc": "2.0", "id": rid, "result": []})
""";

    /** A folder holding the readiness stand-in clangd in the given mode. */
    private static Path readinessStub(String mode) throws IOException {
        Path dir = Files.createTempDirectory(Path.of("/tmp"), "jawata-navstub-");
        Path script = dir.resolve("clangd");
        Files.writeString(script, READINESS_STUB);
        Files.writeString(dir.resolve("mode"), mode);
        assertTrue(script.toFile().setExecutable(true), "the stub is executable: " + script);
        return dir;
    }

    /** Sprint 35a C2fix-5 piece 9: references over an indexing 3/10 clangd refuse with the count sentence. */
    @Test
    void referencesOverAnIndexingClangdRefuseWithTheCountSentence() throws Exception {
        Path stub = readinessStub("indexing");
        CppWorkspace workspace = new CppWorkspace(() -> stub + ":" + System.getenv("PATH"));
        Path project = newProject();
        try {
            workspace.addProjectAt(project);
            for (ClangdSession session : workspace.sessions(null)) {
                session.awaitProgress(p -> p.indexing(), Duration.ofSeconds(10));
            }
            ClangdNavigation navigation = new ClangdNavigation(workspace);
            NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
                navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.Named("geometry::Shape::area"), null));
            assertEquals("PROJECT_LOADING", refused.code());
            assertEquals("C++ project is indexing, 3 of 10 files; ask again when it is done.", refused.getMessage());
        } finally {
            workspace.close();
            deleteTree(project);
        }
    }

    /**
     * Sprint 35a C2fix-5 piece 9: over a silent clangd younger than the bound, navigation and rename answer the same
     * not-begun sentence.
     */
    @Test
    void referencesAndRenameOverASilentYoungClangdAnswerTheSameNotBegunSentence() throws Exception {
        String notBegun = "C++ project has not begun indexing yet; ask again in a moment.";
        System.setProperty("jawata.cpp.notBegunBoundMillis", "30000");
        Path stub = readinessStub("silent");
        CppWorkspace workspace = new CppWorkspace(() -> stub + ":" + System.getenv("PATH"));
        Path project = newProject();
        try {
            workspace.addProjectAt(project);
            workspace.sessions(null);
            NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
                new ClangdNavigation(workspace).references(ReferenceKind.REFERENCES, new SymbolAddress.Named("geometry::Shape::area"), null));
            assertEquals("PROJECT_LOADING", refused.code());
            assertEquals(notBegun, refused.getMessage());
            RuntimeException renameRefused = assertThrows(RuntimeException.class, () ->
                new ClangdRenaming(workspace, Duration.ofMillis(400))
                    .rename(new SymbolAddress.At(project.resolve("a.cpp").toString(), 0, 0), "diameter"));
            assertEquals(notBegun, renameRefused.getMessage());
        } finally {
            workspace.close();
            deleteTree(project);
            System.setProperty("jawata.cpp.notBegunBoundMillis", "100");
        }
    }

    /** The recording without its end line, so the replay never reports the index finished. */
    private static String recordingWithoutEnd() {
        return recordingText().lines().filter(line -> !line.contains("\"kind\": \"end\""))
            .collect(Collectors.joining("\n")) + "\n";
    }

    /** A new project folder holding the compile database the replay expects. */
    private static Path newProject() throws IOException {
        Path project = Files.createTempDirectory(Path.of("/tmp"), "jawata-navproject-");
        Files.writeString(project.resolve("compile_commands.json"), COMPILE_COMMANDS);
        return project;
    }

    /** Runs the call over a workspace that is still indexing five of six files, and returns the refusal it gives. */
    private static NavigationRefused refusalWhileLoading(java.util.function.Function<ClangdNavigation, Object> call) throws IOException {
        ClangdReplayFolder replay = ClangdReplayFolder.of(recordingWithoutEnd());
        CppWorkspace workspace = new CppWorkspace(() -> replay.pathValue());
        Path project = newProject();
        try {
            workspace.addProjectAt(project);
            for (ClangdSession session : workspace.sessions(null)) {
                session.awaitProgress(p -> p.indexing() && p.done() == 5, Duration.ofSeconds(10));
            }
            ClangdNavigation navigation = new ClangdNavigation(workspace);
            return assertThrows(NavigationRefused.class, () -> call.apply(navigation));
        } finally {
            workspace.close();
            replay.close();
            deleteTree(project);
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON_MAPPER = new com.fasterxml.jackson.databind.ObjectMapper();

    /** A stand-in clangd: it records each didOpen and didClose by uri, and answers references and implementation with one location in the file asked about; the mode file "refuse" answers them with an error. */
    private static final String NAV_STUB = """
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
    if "id" not in msg:
        continue
    rid = msg["id"]
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": rid, "result": {"capabilities": {}}})
    elif method == "shutdown":
        send({"jsonrpc": "2.0", "id": rid, "result": None})
    elif method in ("textDocument/references", "textDocument/implementation") and MODE == "refuse":
        send({"jsonrpc": "2.0", "id": rid, "error": {"code": -32600, "message": "stub refuses the request"}})
    elif method in ("textDocument/references", "textDocument/implementation"):
        uri = msg["params"]["textDocument"]["uri"]
        send({"jsonrpc": "2.0", "id": rid, "result": [{"uri": uri, "range": {"start": {"line": 1, "character": 4}, "end": {"line": 1, "character": 8}}}]})
    else:
        send({"jsonrpc": "2.0", "id": rid, "result": {"echo": method}})
""";

    /** A project with one source file, a stand-in clangd on the path, and the navigation over that workspace; closed by close(). */
    private static final class StubFixture implements AutoCloseable {
        final Path stub;
        final Path project;
        final Path file;
        final CppWorkspace workspace;
        final ClangdNavigation navigation;

        StubFixture(String mode) throws IOException {
            stub = Files.createTempDirectory(Path.of("/tmp"), "jawata-navstub-");
            Path script = stub.resolve("clangd");
            Files.writeString(script, NAV_STUB);
            Files.writeString(stub.resolve("mode"), mode);
            assertTrue(script.toFile().setExecutable(true), "the stub is executable: " + script);
            project = newProject();
            file = project.resolve("shape.cpp");
            Files.writeString(file, "int area() { return 0; }\nint use() { return area(); }\n");
            workspace = new CppWorkspace(() -> stub + ":" + System.getenv("PATH"));
            workspace.addProjectAt(project);
            navigation = new ClangdNavigation(workspace);
        }

        ClangdSession session() {
            return workspace.sessions(null).get(0);
        }

        /** The lines the stand-in has recorded so far. */
        List<String> recorded() throws IOException {
            Path log = stub.resolve("received.log");
            return Files.exists(log) ? Files.readAllLines(log) : List.of();
        }

        /** Waits until the stand-in has answered a request sent now, so every earlier notification is recorded. */
        void sync() {
            session().request("test/sync", JSON_MAPPER.createObjectNode(), Duration.ofSeconds(20));
        }

        @Override
        public void close() {
            workspace.close();
            try {
                deleteTree(project);
                deleteTree(stub);
            } catch (IOException e) {
                throw new IllegalStateException("cannot remove a fixture folder: " + e.getMessage(), e);
            }
        }
    }

    @Test
    void referencesOfAFileTheEditorHoldsSendNoOpenOrCloseOfTheirOwn() throws Exception {
        try (StubFixture f = new StubFixture("normal")) {
            String uri = f.file.toUri().toString();
            assertTrue(f.session().editorOpen(f.file, Files.readString(f.file), 1), "the editor opened the file");
            f.sync();
            f.session().awaitReady(java.time.Duration.ofSeconds(5));
            int before = f.recorded().size();
            SymbolRefs refs = f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.At(f.file.toString(), 1, 4), null);
            f.sync();
            List<String> during = f.recorded().subList(before, f.recorded().size());
            assertFalse(during.stream().anyMatch(line -> line.contains(uri)), "references sent a document message of its own: " + during);
            assertEquals(1, refs.rows().size(), "the rows still answer");
        }
    }

    @Test
    void referencesOfAFileNobodyHoldsOpensItOnceAndClosesItOnce() throws Exception {
        try (StubFixture f = new StubFixture("normal")) {
            String uri = f.file.toUri().toString();
            f.sync();
            f.session().awaitReady(java.time.Duration.ofSeconds(5));
            int before = f.recorded().size();
            f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.At(f.file.toString(), 1, 4), null);
            f.sync();
            List<String> during = f.recorded().subList(before, f.recorded().size());
            assertEquals(List.of("textDocument/didOpen\t" + uri, "textDocument/references", "textDocument/didClose\t" + uri), during,
                "one open, the request, one close");
        }
    }

    @Test
    void aFailingReferencesRequestStillClosesTheFileNobodyHoldsAndThrowsWhatItThrew() throws Exception {
        try (StubFixture f = new StubFixture("refuse")) {
            String uri = f.file.toUri().toString();
            f.sync();
            f.session().awaitReady(java.time.Duration.ofSeconds(5));
            int before = f.recorded().size();
            assertThrows(ClangdSession.Failure.class,
                () -> f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.At(f.file.toString(), 1, 4), null));
            f.sync();
            List<String> during = f.recorded().subList(before, f.recorded().size());
            assertEquals(List.of("textDocument/didOpen\t" + uri, "textDocument/references", "textDocument/didClose\t" + uri), during,
                "the failure still closes the file nobody holds");
        }
    }

    @Test
    void referencesLeavesTheEditorsHoldOnTheFileInPlace() throws Exception {
        try (StubFixture f = new StubFixture("normal")) {
            assertTrue(f.session().editorOpen(f.file, Files.readString(f.file), 1), "the editor opened the file");
            f.session().awaitReady(java.time.Duration.ofSeconds(5));
            f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.At(f.file.toString(), 1, 4), null);
            com.fasterxml.jackson.databind.node.ArrayNode changes = JSON_MAPPER.createArrayNode();
            changes.addObject().put("text", Files.readString(f.file));
            assertTrue(f.session().editorChange(f.file, changes, 2), "the editor's document is still held after the references");
        }
    }

    @Test
    void referencesOfAFileThatCannotBeReadSendNoOpenOrCloseAndStillSendTheRequest() throws Exception {
        try (StubFixture f = new StubFixture("normal")) {
            Path unreadable = f.project.resolve("unreadable.cpp");
            Files.createDirectories(unreadable);
            String uri = unreadable.toUri().toString();
            f.sync();
            f.session().awaitReady(java.time.Duration.ofSeconds(5));
            int before = f.recorded().size();
            f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.At(unreadable.toString(), 0, 0), null);
            f.sync();
            List<String> during = f.recorded().subList(before, f.recorded().size());
            assertEquals(List.of("textDocument/references"), during, "no open and no close of the file that cannot be read: " + uri);
        }
    }
}
