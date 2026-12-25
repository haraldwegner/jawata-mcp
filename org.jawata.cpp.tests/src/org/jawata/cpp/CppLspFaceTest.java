package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.protocol.MessageRoute;
import org.jawata.spi.host.HostCapabilities;
import org.jawata.spi.lang.LanguageProvider;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 35a S6-2: the C++ language face on the /lsp-cpp path. One connection per editor, driven here through its session over the
 * recorded clangd exchange, with the engine stood in by proxies.
 */
class CppLspFaceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RECORDED = "/recorded/geometry-sample.exchange.jsonl";
    private static final long DEBOUNCE_MILLIS = 100;

    private static String recordingText() {
        try (InputStream in = CppLspFaceTest.class.getResourceAsStream(RECORDED)) {
            assertNotNull(in, "the committed recording " + RECORDED + " is in the tests bundle");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + RECORDED + ": " + e.getMessage(), e);
        }
    }

    /** The stand-in engine: its host, and its tools answering get_diagnostics with the rows the test gives. */
    private static EngineApi engine(List<Map<String, Object>> diagnosticRows) {
        HostCapabilities host = new HostCapabilities("test", true, true, true, List.of("cpp"));
        ToolCalls tools = (ToolCalls) Proxy.newProxyInstance(ToolCalls.class.getClassLoader(), new Class<?>[] {ToolCalls.class},
            (proxy, method, args) -> {
                if ("callTool".equals(method.getName())) {
                    return ToolResponse.success(Map.of("diagnostics", diagnosticRows));
                }
                throw new UnsupportedOperationException(method.getName());
            });
        return (EngineApi) Proxy.newProxyInstance(EngineApi.class.getClassLoader(), new Class<?>[] {EngineApi.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "host" -> host;
                case "tools" -> tools;
                default -> null;
            });
    }

    /** A workspace over the replay clangd with one project under a temporary root, and the messages the connection sends the editor. */
    private static final class Fixture implements AutoCloseable {
        final ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        final Path root;
        final CppWorkspace workspace;
        final String projectKey;
        final List<JsonRpcMessage> toEditor = Collections.synchronizedList(new ArrayList<>());

        Fixture() throws IOException {
            root = Files.createTempDirectory(Paths.get("/tmp"), "jawata-cpp-lsp-face-");
            Files.writeString(root.resolve("compile_commands.json"), "[]");
            workspace = new CppWorkspace(replay::pathValue);
            projectKey = workspace.addProjectAt(root).key();
        }

        Path file(String name, String text) throws IOException {
            Path file = root.resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
            return file;
        }

        List<JsonRpcMessage> sentWith(String method) {
            synchronized (toEditor) {
                return toEditor.stream().filter(m -> method.equals(m.getMethod())).toList();
            }
        }

        /** The answer to request {@code id}, waited for: the replay answers on its own reader thread. */
        JsonRpcMessage answerTo(int id) throws InterruptedException {
            long deadline = System.currentTimeMillis() + 5_000;
            while (System.currentTimeMillis() < deadline) {
                synchronized (toEditor) {
                    var found = toEditor.stream().filter(m -> m.getId() != null && Integer.valueOf(id).equals(m.getId())).findFirst();
                    if (found.isPresent()) {
                        return found.get();
                    }
                }
                Thread.sleep(20);
            }
            throw new AssertionError("no answer to request " + id + " within 5 seconds");
        }

        @Override
        public void close() {
            workspace.close();
            replay.close();
            try {
                Files.walk(root).sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
            } catch (IOException e) {
                throw new IllegalStateException("cannot remove " + root + ": " + e.getMessage(), e);
            }
        }
    }

    private static String uriOf(Path file) {
        return file.toUri().toString();
    }

    private static JsonNode params(String json) throws IOException {
        return JSON.readTree(json);
    }

    /** (a) the path is /lsp-cpp and the name lsp-cpp. */
    @Test
    void theFaceIsOnTheCppPathAndNamedCpp() throws Exception {
        try (Fixture f = new Fixture()) {
            CppLspFace face = new CppLspFace(f.workspace, DEBOUNCE_MILLIS);
            assertEquals("/lsp-cpp", face.path());
            assertEquals("lsp-cpp", face.name());
        }
    }

    /** (b) the answer to initialize advertises definition and declaration and no hover, completion, references or rename. */
    @Test
    void initializeAdvertisesOnlyDefinitionAndDeclaration() throws Exception {
        try (Fixture f = new Fixture()) {
            CppLspFace face = new CppLspFace(f.workspace, DEBOUNCE_MILLIS);
            face.attach(engine(List.of()));
            MessageRoute.Session session = face.open(f.toEditor::add);
            session.receive(JsonRpcMessage.request(1, "initialize", params("{\"capabilities\":{}}")));
            JsonNode answer = JSON.valueToTree(f.answerTo(1).getResult());
            JsonNode advertised = answer.get("capabilities");
            assertNotNull(advertised, "the initialize answer carries capabilities");
            assertTrue(advertised.get("definitionProvider").asBoolean(), "definitionProvider is true");
            assertTrue(advertised.get("declarationProvider").asBoolean(), "declarationProvider is true");
            assertFalse(advertised.has("hoverProvider"), "no hoverProvider");
            assertFalse(advertised.has("completionProvider"), "no completionProvider");
            assertFalse(advertised.has("referencesProvider"), "no referencesProvider");
            assertFalse(advertised.has("renameProvider"), "no renameProvider");
            session.closed();
        }
    }

    /** (c) after didOpen of a file of the sample project, a definition request answers the recorded definition for that position. */
    @Test
    void definitionAnswersTheRecordedDefinitionAfterDidOpen() throws Exception {
        try (Fixture f = new Fixture()) {
            Path report = f.file("src/report.cpp", "#include \"geometry/shape.hpp\"\nint report() { return 0; }\n");
            CppLspFace face = new CppLspFace(f.workspace, DEBOUNCE_MILLIS);
            face.attach(engine(List.of()));
            MessageRoute.Session session = face.open(f.toEditor::add);
            session.receive(JsonRpcMessage.request(1, "initialize", params("{\"capabilities\":{}}")));
            session.receive(JsonRpcMessage.notification("textDocument/didOpen", params(
                "{\"textDocument\":{\"uri\":\"" + uriOf(report) + "\",\"languageId\":\"cpp\",\"version\":1,\"text\":\"int report() { return 0; }\"}}")));
            session.receive(JsonRpcMessage.request(3, "textDocument/definition", params(
                "{\"textDocument\":{\"uri\":\"" + uriOf(report) + "\"},\"position\":{\"line\":5,\"character\":27}}")));
            JsonNode result = JSON.valueToTree(f.answerTo(3).getResult());
            assertTrue(result.isArray() && result.size() == 1, "one definition location");
            assertTrue(result.get(0).get("uri").asText().endsWith("include/geometry/shape.hpp"), "the definition is in shape.hpp");
            assertEquals(10, result.get(0).get("range").get("start").get("line").asInt(), "the recorded definition line 10");
            assertEquals(19, result.get(0).get("range").get("start").get("character").asInt(), "the recorded definition character 19");
            session.closed();
        }
    }

    /** (d) a didOpen of a file outside every project answers no error, sends nothing and starts no session. */
    @Test
    void aFileOutsideEveryProjectIsIgnored() throws Exception {
        try (Fixture f = new Fixture()) {
            Path outside = Files.createTempFile(Paths.get("/tmp"), "jawata-cpp-outside-", ".cpp");
            try {
                Files.writeString(outside, "int x;\n");
                CppLspFace face = new CppLspFace(f.workspace, DEBOUNCE_MILLIS);
                face.attach(engine(List.of()));
                int before = f.workspace.sessions(f.projectKey).size();
                MessageRoute.Session session = face.open(f.toEditor::add);
                session.receive(JsonRpcMessage.notification("textDocument/didOpen", params(
                    "{\"textDocument\":{\"uri\":\"" + uriOf(outside) + "\",\"languageId\":\"cpp\",\"version\":1,\"text\":\"int x;\"}}")));
                assertTrue(f.toEditor.stream().noneMatch(m -> m.getError() != null), "no error answered");
                assertTrue(f.toEditor.isEmpty(), "nothing is sent to the editor for a file outside every project");
                assertEquals(before, f.workspace.sessions(f.projectKey).size(), "no session is started");
                session.closed();
            } finally {
                Files.deleteIfExists(outside);
            }
        }
    }

    /** (e) with get_diagnostics rows for the opened file, the face publishes them for that uri after the debounce, once for a quiet file. */
    @Test
    void diagnosticsArePublishedAfterTheDebounceOnceForAQuietFile() throws Exception {
        try (Fixture f = new Fixture()) {
            Path report = f.file("src/report.cpp", "int report() { return 0; }\n");
            List<Map<String, Object>> rows = List.of(Map.of("line", 0, "severity", "error", "message", "expected ';'"));
            CppLspFace face = new CppLspFace(f.workspace, DEBOUNCE_MILLIS);
            face.attach(engine(rows));
            MessageRoute.Session session = face.open(f.toEditor::add);
            session.receive(JsonRpcMessage.notification("textDocument/didOpen", params(
                "{\"textDocument\":{\"uri\":\"" + uriOf(report) + "\",\"languageId\":\"cpp\",\"version\":1,\"text\":\"int report() { return 0; }\"}}")));
            session.receive(JsonRpcMessage.notification("textDocument/didChange", params(
                "{\"textDocument\":{\"uri\":\"" + uriOf(report) + "\",\"version\":2},\"contentChanges\":[{\"text\":\"int report() { return 1; }\"}]}")));
            long deadline = System.currentTimeMillis() + 5_000;
            while (f.sentWith("textDocument/publishDiagnostics").isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            Thread.sleep(DEBOUNCE_MILLIS * 3);
            List<JsonRpcMessage> published = f.sentWith("textDocument/publishDiagnostics");
            assertEquals(1, published.size(), "one publish for the quiet file after the last change");
            JsonNode body = JSON.valueToTree(published.get(0).getParams());
            assertEquals(uriOf(report), body.get("uri").asText(), "the publish is for the opened file's uri");
            assertEquals(1, body.get("diagnostics").size(), "the one diagnostic row is in the protocol form");
            session.closed();
        }
    }

    /** (f) a connection opened when the face is not attached, and one opened when no provider is bound, are each refused with IllegalStateException. */
    @Test
    void aConnectionIsRefusedWhenNotAttachedOrWithNoProvider() throws Exception {
        try (Fixture f = new Fixture()) {
            CppLspFace unattached = new CppLspFace(f.workspace, DEBOUNCE_MILLIS);
            assertThrows(IllegalStateException.class, () -> unattached.open(f.toEditor::add), "not attached to an engine");
            CppLspFace noProvider = new CppLspFace();
            noProvider.attach(engine(List.of()));
            assertThrows(IllegalStateException.class, () -> noProvider.open(f.toEditor::add), "no CppProvider bound");
        }
    }

    /** One document the face opened in a clangd session: the file, the editor's text and the version. */
    private record Opened(Path file, String text, int version) {
    }

    /** A typed sender that only records what the face asks of it: each open with its file, text and version, and each close with its file. */
    private static final class RecordingSender implements CppLanguageAnswers.Sender {
        final List<Opened> opens = Collections.synchronizedList(new ArrayList<>());
        final List<Path> closes = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void open(ClangdSession session, Path file, String text, int version) {
            opens.add(new Opened(file, text, version));
        }

        @Override
        public void change(ClangdSession session, Path file, JsonNode contentChanges, int version) {
            // the tests of this class send no edit
        }

        @Override
        public void close(ClangdSession session, Path file) {
            closes.add(file);
        }
    }

    /** (h) after didOpen, the sender received exactly one textDocument/didOpen with the editor's uri and text. */
    @Test
    void didOpenReachesTheSessionWithTheEditorsText() throws Exception {
        try (Fixture f = new Fixture()) {
            Path report = f.file("src/report.cpp", "int report() { return 0; }\n");
            RecordingSender sender = new RecordingSender();
            CppLspFace face = new CppLspFace(f.workspace, DEBOUNCE_MILLIS, sender);
            face.attach(engine(List.of()));
            MessageRoute.Session session = face.open(f.toEditor::add);
            session.receive(JsonRpcMessage.request(1, "initialize", params("{\"capabilities\":{}}")));
            session.receive(JsonRpcMessage.notification("textDocument/didOpen", params(
                "{\"textDocument\":{\"uri\":\"" + uriOf(report) + "\",\"languageId\":\"cpp\",\"version\":1,\"text\":\"int report() { return 1; }\"}}")));
            assertEquals(1, sender.opens.size(), "exactly one open reaches the typed sender");
            Opened opened = sender.opens.get(0);
            assertEquals(Path.of(java.net.URI.create(uriOf(report))), opened.file(), "its file is the editor's file, as a Path");
            assertEquals("int report() { return 1; }", opened.text(), "its text is the editor's text");
            assertEquals(1, opened.version(), "the first open is version 1");
            session.closed();
        }
    }

    /** (i) when the connection's session is closed, the sender received exactly one textDocument/didClose for that uri. */
    @Test
    void closingTheSessionSendsOneDidCloseForTheOpenedFile() throws Exception {
        try (Fixture f = new Fixture()) {
            Path report = f.file("src/report.cpp", "int report() { return 0; }\n");
            RecordingSender sender = new RecordingSender();
            CppLspFace face = new CppLspFace(f.workspace, DEBOUNCE_MILLIS, sender);
            face.attach(engine(List.of()));
            MessageRoute.Session session = face.open(f.toEditor::add);
            session.receive(JsonRpcMessage.request(1, "initialize", params("{\"capabilities\":{}}")));
            session.receive(JsonRpcMessage.notification("textDocument/didOpen", params(
                "{\"textDocument\":{\"uri\":\"" + uriOf(report) + "\",\"languageId\":\"cpp\",\"version\":1,\"text\":\"int report() { return 0; }\"}}")));
            session.closed();
            assertEquals(1, sender.closes.size(), "exactly one close reaches the typed sender when the connection closes");
            assertEquals(Path.of(java.net.URI.create(uriOf(report))), sender.closes.get(0), "its file is the opened file");
        }
    }

    /** (g) the descriptor names the class, provides EngineFace, references LanguageProvider with bindProvider and unbindProvider, 0..n dynamic, and the manifest lists it. */
    @Test
    void theDescriptorNamesTheFaceAndItsProviderReference() throws Exception {
        try (InputStream in = CppLspFace.class.getResourceAsStream("/OSGI-INF/org.jawata.cpp.CppLspFace.xml")) {
            assertNotNull(in, "the component descriptor must be on the class path");
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            Element root = doc.getDocumentElement();
            assertEquals("org.jawata.cpp.CppLspFace", ((Element) root.getElementsByTagName("implementation").item(0))
                .getAttribute("class"), "implementation class");
            assertEquals("org.jawata.mcp.engine.EngineFace",
                ((Element) root.getElementsByTagName("provide").item(0)).getAttribute("interface"), "provides EngineFace");
            Element reference = (Element) root.getElementsByTagName("reference").item(0);
            assertEquals(LanguageProvider.class.getName(), reference.getAttribute("interface"), "references LanguageProvider");
            assertEquals("bindProvider", reference.getAttribute("bind"), "bind method");
            assertEquals("unbindProvider", reference.getAttribute("unbind"), "unbind method");
            assertEquals("0..n", reference.getAttribute("cardinality"), "cardinality");
            assertEquals("dynamic", reference.getAttribute("policy"), "policy");
        }
        Path manifest = Paths.get("org.jawata.cpp", "META-INF", "MANIFEST.MF");
        assertTrue(Files.isRegularFile(manifest), "the bundle manifest is read from the repository root: " + manifest.toAbsolutePath());
        String header = Files.readString(manifest, StandardCharsets.UTF_8).replace("\n ", "");
        assertTrue(header.contains("OSGI-INF/org.jawata.cpp.CppLspFace.xml"), "the manifest's Service-Component lists the face");
    }
}
