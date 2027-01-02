package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.jawata.cpp.CppLspFace;
import org.jawata.cpp.CppProvider;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.fixtures.TransportFixtures;
import org.jawata.mcp.transport.HttpTransport;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 35a C2 fix 5 piece 1: an editor's unsaved buffer held through the C++ face is the text the engine's tools answer for, the
 * edit of a checked buffer still applies, and a header opened beside a unit answers its own rows only.
 */
class CppEditorBufferThroughTheFaceTest {

    private static final String KEY = "tok";
    private static final String PATH = "/lsp-cpp";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PLANTED = "int broken = \"text\";";
    /** The planted line is the fourth line of the buffer, 0-based: the header holds three lines before it. */
    private static final int PLANTED_LINE = 3;
    /** The header of the buffer: circle.cpp's own unit, with a call to Shape::area through a pointer on line 2, 0-based. */
    private static final String HEADER = "#include \"geometry/shape.hpp\"\n\nint measure(geometry::Shape* s) { return s->area(); }\n";
    private static final String BUFFER = HEADER + PLANTED + "\n";

    @TempDir
    Path scratch;

    private FakeHost host;
    private JawataEngine engine;
    private Thread serving;

    @BeforeEach
    void assembleOverAHostThatServesNoJava() {
        host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
    }

    /** The sample copies this test made, deleted only after the engine has stopped (see {@link #deleteAfterStop}). */
    private final List<Path> sampleRoots = new java.util.ArrayList<>();

    @AfterEach
    void stopTheEngine() throws Exception {
        try {
            Runnable stop = engine::stop;
            for (Path root : List.copyOf(sampleRoots)) {
                deleteAfterStop(stop, root);
                stop = () -> { };
            }
            if (sampleRoots.isEmpty()) {
                engine.stop();
            }
        } finally {
            EngineEnvironment.hostedBy(null, null);
            EngineState.current().reset();
            ResidentDegradationTestHooks.clear();
            org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
        }
    }

    /** One editor connected to the face on the engine's listener, and the project it edits. */
    private record Wired(Path root, int port, BlockingQueue<JsonNode> answers) {
    }

    /** A copy of the sample, its compile database written, as CppToolsOverSampleTest makes it. */
    private Path copySample() throws IOException {
        Bundle bundle = FrameworkUtil.getBundle(CppProvider.class);
        if (bundle == null) {
            throw new IllegalStateException("the sample is read only inside the framework: CppProvider has no bundle");
        }
        Enumeration<URL> entries = bundle.findEntries("/sample", "*", true);
        if (entries == null) {
            throw new IllegalStateException("the bundle holds no /sample folder");
        }
        Path root = Files.createTempDirectory("jawata-gate-").toRealPath();
        sampleRoots.add(root);
        String marker = "/sample/";
        while (entries.hasMoreElements()) {
            URL url = entries.nextElement();
            String path = url.getPath();
            int at = path.indexOf(marker);
            if (at < 0) {
                continue;
            }
            String relative = path.substring(at + marker.length());
            if (relative.isEmpty() || relative.endsWith("/")) {
                continue;
            }
            Path target = root.resolve(relative);
            Files.createDirectories(target.getParent());
            try (InputStream in = url.openStream()) {
                Files.copy(in, target);
            }
        }
        writeCompileDatabase(root);
        return root;
    }

    /** The compile database, written by hand as SampleCopy#writeCompileDatabase does: no cmake, no ninja. */
    private static void writeCompileDatabase(Path root) throws IOException {
        SampleCompileDatabase.write(root);
    }

    /**
     * Runs the stop, and only then deletes the tree: the engine's clangd child keeps writing index temp files under the sample copy until the
     * engine has stopped, so a tree deleted first loses the race (NoSuchFileException under build/.cache/clangd). The deletion is tried again until
     * the tree is gone, for at most 10 seconds; a file that vanishes or a folder that is not empty yet during the walk ends that try, not the test.
     *
     * @param stop what ends every writer under the tree
     * @param root the tree to delete
     */
    static void deleteAfterStop(Runnable stop, Path root) throws IOException, InterruptedException {
        stop.run();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (Files.exists(root) && System.nanoTime() < deadline) {
            try {
                deleteTree(root);
            } catch (java.nio.file.FileSystemException | java.io.UncheckedIOException straggler) {
                Thread.sleep(50);
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static Path fileOf(Path root, String relative) {
        return root.resolve(relative).toAbsolutePath().normalize();
    }

    private static String uriOf(Path file) {
        return file.toUri().toString();
    }

    /** Binds the C++ provider to the engine and the face, adds the copy as the provider's project, and serves the engine. */
    private Wired wire(Path root) throws Exception {
        CppProvider provider = new CppProvider();
        engine.whiteboard().bindProvider(provider);
        Reconciler reconciler = new FakeHost.Counting();
        ProviderContext ports = new ProviderContext() {
            @Override
            public Reconciler reconciler() {
                return reconciler;
            }

            @Override
            public WorkspaceWrites writes() {
                return WorkspaceWrites.DIRECT;
            }
        };
        LoadedWorkspace workspace = provider.workspace(ports).orElseThrow();
        workspace.addProjectAt(root);
        CppLspFace face = new CppLspFace();
        face.bindProvider(provider);
        engine.whiteboard().bindFace(face);
        HttpTransport transport = startAndServe();
        int port = transport.getActualPort();
        return new Wired(root, port, stream(port, "a", KEY));
    }

    /** Starts the engine and serves it on a listener on a daemon thread; waits until the listener has a port. */
    private HttpTransport startAndServe() throws Exception {
        engine.start();
        HttpTransport transport = new HttpTransport(TransportFixtures.plainEndpoint(0, "127.0.0.1", KEY),
            new TransportFixtures.RecordingLifecycle());
        serving = new Thread(() -> {
            try {
                engine.serve(transport);
            } catch (Exception ignored) {
                // the listener closed under the test; the test's own asserts report what it did not answer
            }
        }, "cpp-editor-buffer-serve");
        serving.setDaemon(true);
        serving.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (transport.getActualPort() <= 0 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(transport.getActualPort() > 0, "the listener came up with a port within 20 seconds");
        return transport;
    }

    /** Opens the stream of one connection and collects each message it sends the editor. */
    private static BlockingQueue<JsonNode> stream(int port, String conn, String key) {
        BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        Thread reader = new Thread(() -> {
            try {
                HttpRequest events = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + PATH + "/events?conn=" + conn))
                    .header("Authorization", "Bearer " + key).GET().build();
                HTTP.send(events, HttpResponse.BodyHandlers.ofLines()).body().forEach(line -> {
                    if (line.startsWith("data: ")) {
                        try {
                            messages.add(JSON.readTree(line.substring("data: ".length())));
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    }
                });
            } catch (Exception ignored) {
                // a stream the resident closed ends here either way
            }
        }, "cpp-editor-buffer-stream-" + conn);
        reader.setDaemon(true);
        reader.start();
        return messages;
    }

    /** Sends one message the way the editor does: a POST to the face's path, on the connection's key. */
    private static void send(Wired wired, Map<String, Object> message) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + wired.port() + PATH + "?conn=a"))
            .header("Authorization", "Bearer " + KEY)
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(message))).build();
        int status = HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        assertEquals(202, status, "the face accepts the editor's message");
    }

    private static void initialize(Wired wired) throws Exception {
        send(wired, Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Map.of("capabilities", Map.of())));
        JsonNode answer = awaitAnswer(wired, 1);
        assertTrue(answer.path("result").has("capabilities"), "initialize answers the capabilities: " + answer);
    }

    private static void didOpen(Wired wired, Path file, String text) throws Exception {
        send(wired, Map.of("jsonrpc", "2.0", "method", "textDocument/didOpen", "params",
            Map.of("textDocument", Map.of("uri", uriOf(file), "languageId", "cpp", "version", 1, "text", text))));
    }

    private static void didChange(Wired wired, Path file, int version, String text) throws Exception {
        send(wired, Map.of("jsonrpc", "2.0", "method", "textDocument/didChange", "params",
            Map.of("textDocument", Map.of("uri", uriOf(file), "version", version), "contentChanges", List.of(Map.of("text", text)))));
    }

    private static void didClose(Wired wired, Path file) throws Exception {
        send(wired, Map.of("jsonrpc", "2.0", "method", "textDocument/didClose", "params",
            Map.of("textDocument", Map.of("uri", uriOf(file)))));
    }

    /** The answer to request {@code id}, waited for at most 30 seconds; other messages on the stream are passed over. */
    private static JsonNode awaitAnswer(Wired wired, int id) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            JsonNode message = wired.answers().poll(200, TimeUnit.MILLISECONDS);
            if (message != null && message.path("id").asInt(-1) == id) {
                return message;
            }
        }
        fail("no answer to request " + id + " within 30 seconds: the index or clangd did not answer");
        return null;
    }

    /** The diagnostics the engine's get_diagnostics answers for a file, waited for at most 30 seconds. */
    private Map<?, ?> diagnostics(Path file) throws Exception {
        String last = "no call made";
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            var answer = engine.api().tools().callTool("get_diagnostics", JSON.createObjectNode().put("filePath", file.toString()));
            if (answer.isSuccess() && answer.getData() instanceof Map<?, ?> data && data.get("diagnostics") instanceof List<?>) {
                return data;
            }
            last = String.valueOf(answer.getError());
            Thread.sleep(100);
        }
        fail("get_diagnostics did not answer for " + file + " within 30 seconds: " + last);
        return null;
    }

    private static List<?> rowsOf(Map<?, ?> data) {
        return (List<?>) data.get("diagnostics");
    }

    private static boolean hasPlantedError(List<?> rows) {
        return hasErrorAt(rows, PLANTED_LINE);
    }

    private static boolean hasErrorAt(List<?> rows, int line) {
        return rows.stream().anyMatch(o -> o instanceof Map<?, ?> d && "error".equals(d.get("severity"))
            && d.get("line") instanceof Number n && n.intValue() == line);
    }

    /** The rows of get_diagnostics for a file, polled until an error row at the given line appears; fails after 30 seconds. */
    private List<?> rowsWithErrorAt(Path file, int line) throws Exception {
        String last = "no call made";
        List<?> lastRows = List.of();
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            var answer = engine.api().tools().callTool("get_diagnostics", JSON.createObjectNode().put("filePath", file.toString()));
            if (answer.isSuccess() && answer.getData() instanceof Map<?, ?> data && data.get("diagnostics") instanceof List<?> rows) {
                lastRows = rows;
                if (hasErrorAt(rows, line)) {
                    return rows;
                }
            } else {
                last = String.valueOf(answer.getError());
            }
            Thread.sleep(100);
        }
        fail("the 30-second bound expired with no error row at line " + line + " for " + file + "; last answer rows: " + lastRows
            + " (last tool error: " + last + ")");
        return lastRows;
    }

    /** Closes the opened buffers; the sample copy is deleted by {@link #stopTheEngine()} once the engine, and with it clangd, has stopped. */
    private static void closeAndDelete(Wired wired, Path... opened) throws Exception {
        for (Path file : opened) {
            didClose(wired, file);
        }
    }

    /**
     * The sample copy goes only after the engine has stopped: a stand-in writer that keeps creating files and renaming them under a folder (as
     * the engine's clangd child does under build/.cache) is ended by the stop, and only then is the folder deleted. The stop ran before anything
     * was deleted (the folder still held every file seen before the call when the stop ran), and the folder is gone at the end, with nothing thrown.
     */
    @Test
    void theSampleCopyIsDeletedOnlyAfterTheStopThatEndsItsWriter() throws Exception {
        Path folder = Files.createDirectories(scratch.resolve("clangd-index"));
        java.util.concurrent.atomic.AtomicBoolean stopFlag = new java.util.concurrent.atomic.AtomicBoolean();
        Thread writer = new Thread(() -> {
            int n = 0;
            while (!stopFlag.get()) {
                try {
                    Path temp = folder.resolve("temp-stream-" + n);
                    Files.writeString(temp, "x");
                    Files.move(temp, folder.resolve("index-" + n));
                    n++;
                } catch (IOException folderGoneOrRacing) {
                    Thread.onSpinWait();
                }
            }
        }, "stand-in-writer");
        writer.start();
        long until = System.currentTimeMillis() + 10_000;
        while (entriesIn(folder) < 20 && System.currentTimeMillis() < until) {
            Thread.sleep(5);
        }
        int before = entriesIn(folder);
        assertTrue(before >= 20, "CONTROL: the stand-in writer did not write 20 files: " + before);
        java.util.concurrent.atomic.AtomicInteger stops = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger entriesWhenStopped = new java.util.concurrent.atomic.AtomicInteger(-1);

        deleteAfterStop(() -> {
            stops.incrementAndGet();
            entriesWhenStopped.set(entriesIn(folder));
            stopFlag.set(true);
            try {
                writer.join(10_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }, folder);

        assertEquals(1, stops.get(), "the stop did not run exactly once");
        assertTrue(entriesWhenStopped.get() >= before,
            "something was deleted before the stop ran: the folder held " + before + " entries before the call and " + entriesWhenStopped.get() + " when the stop ran");
        assertTrue(!Files.exists(folder), "the folder is still there after deleteAfterStop");
    }

    /** The number of entries directly in the folder; 0 when it is not there. */
    private static int entriesIn(Path folder) {
        try (Stream<Path> list = Files.list(folder)) {
            return (int) list.count();
        } catch (IOException | java.io.UncheckedIOException gone) {
            return 0;
        }
    }

    /** (a) an unsaved buffer with a planted error answers that error through get_diagnostics, though the disk holds none. */
    @Test
    void getDiagnosticsOfAnOpenBufferAnswersTheBuffersPlantedError() throws Exception {
        Path root = copySample();
        Wired wired = wire(root);
        Path circle = fileOf(root, "src/circle.cpp");
        try {
            assertTrue(!Files.readString(circle).contains(PLANTED), "the disk holds no planted line in circle.cpp");
            initialize(wired);
            didOpen(wired, circle, BUFFER);
            List<?> rows = rowsWithErrorAt(circle, PLANTED_LINE);
            assertTrue(hasPlantedError(rows),
                "get_diagnostics of circle.cpp answers no error at the buffer's planted line " + PLANTED_LINE + ": the disk does not hold "
                    + "that line, so these rows are the saved file's answer, not the buffer's: " + rows);
        } finally {
            closeAndDelete(wired, circle);
        }
    }

    /** (b) after a check of circle.cpp, a didChange applies, and a definition on the edited text answers the edited position. */
    @Test
    void aDidChangeAfterACheckStillAppliesToTheDefinitionOfTheEditedText() throws Exception {
        Path root = copySample();
        Wired wired = wire(root);
        Path circle = fileOf(root, "src/circle.cpp");
        try {
            initialize(wired);
            didOpen(wired, circle, BUFFER);
            diagnostics(circle);
            // the edit inserts one line above the call, so the name area moves from line 2 to line 3, character 44
            didChange(wired, circle, 2, "\n" + BUFFER);
            send(wired, Map.of("jsonrpc", "2.0", "id", 3, "method", "textDocument/definition", "params",
                Map.of("textDocument", Map.of("uri", uriOf(circle)), "position", Map.of("line", 3, "character", 44))));
            JsonNode result = awaitAnswer(wired, 3).path("result");
            boolean atTheDefinition = result.isArray() && result.size() == 1
                && result.get(0).path("uri").asText().endsWith("include/geometry/shape.hpp")
                && result.get(0).path("range").path("start").path("line").asInt(-1) == 10
                && result.get(0).path("range").path("start").path("character").asInt(-1) == 19;
            assertTrue(atTheDefinition,
                "the definition on the edited text (line 3, character 44) must be shape.hpp line 10 character 19; it answered: " + result);
        } finally {
            closeAndDelete(wired, circle);
        }
    }

    /** (c) shape.hpp opened beside circle.cpp answers only its own rows, and circle.cpp keeps its planted error row. */
    @Test
    void aHeaderOpenedBesideTheUnitAnswersOnlyItsOwnRows() throws Exception {
        Path root = copySample();
        Wired wired = wire(root);
        Path circle = fileOf(root, "src/circle.cpp");
        Path shape = fileOf(root, "include/geometry/shape.hpp");
        try {
            initialize(wired);
            didOpen(wired, shape, Files.readString(shape));
            didOpen(wired, circle, BUFFER);
            // The open reaches the engine on the face's own thread; the face's publish of circle.cpp says it was applied, so
            // the engine is asked only then, as an editor would, and not by a second route that can overtake the open.
            boolean circleOpened = false;
            long openDeadline = System.currentTimeMillis() + 60_000;
            while (!circleOpened && System.currentTimeMillis() < openDeadline) {
                JsonNode message = wired.answers().poll(200, TimeUnit.MILLISECONDS);
                circleOpened = message != null && "textDocument/publishDiagnostics".equals(message.path("method").asText())
                    && message.path("params").path("uri").asText("").endsWith("/circle.cpp");
            }
            assertTrue(circleOpened, "the face published nothing for circle.cpp within 60 seconds of its open");
            List<?> shapeRows = rowsOf(diagnostics(shape));
            boolean otherFile = shapeRows.stream().anyMatch(o -> o instanceof Map<?, ?> d
                && !RowPaths.endsWithPath(d.get("filePath"), "geometry/shape.hpp"));
            assertTrue(!otherFile, "shape.hpp answers a row of another file: " + shapeRows);
            List<?> circleRows = rowsWithErrorAt(circle, PLANTED_LINE);
            assertTrue(hasPlantedError(circleRows),
                "circle.cpp lost its planted error row at line " + PLANTED_LINE + " while shape.hpp was open: " + circleRows);
        } finally {
            closeAndDelete(wired, circle, shape);
        }
    }

    /** (d) shape.hpp held by the editor with a planted-error buffer answers that error row through get_diagnostics, and no row of another file. */
    @Test
    void aHeaderTheEditorHoldsAnswersItsOwnPlantedErrorRow() throws Exception {
        Path root = copySample();
        Wired wired = wire(root);
        Path shape = fileOf(root, "include/geometry/shape.hpp");
        try {
            String disk = Files.readString(shape);
            String buffer = disk + (disk.endsWith("\n") ? "" : "\n") + "int planted = undeclared_name;\n";
            int plantedLine = buffer.split("\n").length - 1;
            assertTrue(!disk.contains("undeclared_name"), "the disk copy of shape.hpp holds no planted line");
            initialize(wired);
            didOpen(wired, shape, buffer);
            List<?> rows = rowsWithErrorAt(shape, plantedLine);
            boolean otherFile = rows.stream().anyMatch(o -> o instanceof Map<?, ?> d
                && !RowPaths.endsWithPath(d.get("filePath"), "geometry/shape.hpp"));
            assertTrue(!otherFile, "shape.hpp answers a row of another file: " + rows);
        } finally {
            closeAndDelete(wired, shape);
        }
    }

    /** Control: an error planted on the disk copy alone, with no editor buffer, is answered within the 30-second bound. */
    @Test
    void anErrorOnDiskIsAnsweredWithoutAnyEditorBuffer() throws Exception {
        Path root = copySample();
        Wired wired = wire(root);
        Path circle = fileOf(root, "src/circle.cpp");
        try {
            Files.writeString(circle, Files.readString(circle) + "\n" + PLANTED + "\n");
            int line = Files.readAllLines(circle).indexOf(PLANTED);
            assertTrue(line >= 0, "the planted line is on the disk copy of circle.cpp");
            rowsWithErrorAt(circle, line);
        } finally {
            closeAndDelete(wired);
        }
    }

    /** Runs the step, retrying while the folder is still busy; the last failure is rethrown, never swallowed. */
    static void retryHeld(java.util.concurrent.Callable<Void> step, int attempts) throws Exception {
        for (int i = 1; ; i++) {
            try {
                step.call();
                return;
            } catch (java.nio.file.FileSystemException | java.io.UncheckedIOException busy) {
                if (i >= attempts) {
                    throw busy;
                }
                Thread.sleep(250);
            }
        }
    }

    /** A step that throws a held-file error twice and then succeeds must succeed. */
    @Test
    void aHeldFileErrorIsRetriedUntilItClears() throws Exception {
        int[] calls = {0};
        retryHeld(() -> {
            calls[0]++;
            if (calls[0] <= 2) {
                throw new java.nio.file.FileSystemException("held");
            }
            return null;
        }, 20);
        assertTrue(calls[0] == 3, "the step ran three times: " + calls[0]);
    }

    /** A step that always throws a held-file error must rethrow it after the last attempt. */
    @Test
    void aFolderThatStaysHeldFailsWithTheLastError() {
        int[] calls = {0};
        try {
            retryHeld(() -> {
                calls[0]++;
                throw new java.nio.file.FileSystemException("held");
            }, 3);
            throw new AssertionError("a folder that stays held must fail");
        } catch (java.nio.file.FileSystemException expected) {
            assertTrue(calls[0] == 3, "the step ran three times before the error: " + calls[0]);
        } catch (Exception other) {
            throw new AssertionError("wrong error: " + other, other);
        }
    }

    /** A Windows row path with backslashes ends with the forward-slash tail, and a file whose name only ends alike does not. */
    @Test
    void aBackslashRowPathEndsWithItsForwardSlashTail() {
        assertTrue(RowPaths.endsWithPath("include\\geometry\\shape.hpp", "geometry/shape.hpp"),
            "the Windows row text names geometry/shape.hpp");
        assertTrue(!RowPaths.endsWithPath("include\\geometry\\xshape.hpp", "geometry/shape.hpp"),
            "a file named xshape.hpp is not shape.hpp");
    }

    @Test
    void failureDetailCarriesEachPartOfTheDiagnosticText() {
        String detail = failureDetail("circle.cpp", 7, 42, "LAST-UNIT-ANSWER", "COMPANION-HEADER-ANSWER", "FRESH-UNIT-ANSWER");
        assertTrue(detail.contains("polls made: 42"), "polls made missing: " + detail);
        assertTrue(detail.contains("LAST-UNIT-ANSWER"), "whole last answer for the unit missing: " + detail);
        assertTrue(detail.contains("COMPANION-HEADER-ANSWER"), "whole answer for the header missing: " + detail);
        assertTrue(detail.contains("FRESH-UNIT-ANSWER"), "fresh answer for the unit missing: " + detail);
        assertTrue(detail.contains("diagnostics for the unit at failure"), "fresh-answer label missing: " + detail);
        assertTrue(detail.contains("clangd's own published diagnostics are not exposed by the engine"),
            "published-diagnostics sentence missing: " + detail);
    }

    private String failureDetail(String file, int line, int polls, String lastAnswer, String companionAnswer,
            String freshAnswer) {
        return "no error row at line " + line + " for " + file
            + "; polls made: " + polls
            + "; whole last answer for the unit: " + lastAnswer
            + "; whole last answer for the header: " + companionAnswer
            + "; diagnostics for the unit at failure: " + freshAnswer
            + "; clangd's own published diagnostics are not exposed by the engine";
    }
}
