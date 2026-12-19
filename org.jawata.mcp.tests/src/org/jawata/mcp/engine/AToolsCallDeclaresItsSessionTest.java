package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.jawata.mcp.access.SessionFolders;
import org.jawata.mcp.agent.AcpServer;
import org.jawata.mcp.agent.AgentBrain;
import org.jawata.mcp.agent.AgentFace;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.spi.host.DeclaredWorkspace;
import org.jawata.spi.host.EndpointPolicy;
import org.jawata.spi.host.EngineDirectories;
import org.jawata.spi.host.EngineHost;
import org.jawata.spi.host.EngineLifecycle;
import org.jawata.spi.host.EngineSettings;
import org.jawata.spi.host.HostCapabilities;
import org.jawata.spi.host.HostWorkspace;
import org.jawata.spi.host.Instruments;
import org.jawata.spi.host.LanguageBinding;
import org.jawata.spi.host.PersonChannel;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Row 28hb-292, step E5b (one declaration, two transports): a {@code tools/call} that carries the window in {@code params._meta}
 * ({@code jawata/root}, {@code jawata/window}, {@code jawata/cwd}) declares the session of its caller on this engine, so that an engine
 * that never heard of the caller judges it by the window's workspace and not by its own union. Two sibling workspace folders A and B lie under
 * a scratch root that is not under the system temp folder; A holds the list of window {@code win-a} (naming {@code w}) and publishes
 * {@code p/a}; the engine under test is B, whose own project is {@code bproj}. The engine is the real one over an in-memory host with a data
 * folder, the calls go through its protocol handler as JSON-RPC requests, and the brain of the one test that opens a chat is a stand-in that
 * answers "ok". No test here starts a real agent: no agent program is named, and the host starts none.
 */
class AToolsCallDeclaresItsSessionTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Path root;
    private Path a;
    private Path b;
    private Path window;
    private Path published;
    private Path bProject;
    private Path ownWindow;
    private Path noList;
    private JawataEngine engine;
    private AgentFace face;
    private final List<AcpServer> opened = new ArrayList<>();
    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private int ids;

    /** The stand-in main brain: answers every prompt with "ok" and presents the key it was given on its tool calls. */
    private record StandIn(String key) implements AgentBrain {
        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            chunks.accept("ok");
        }

        @Override
        public Optional<String> toolSessionKey() {
            return Optional.of(key);
        }
    }

    /** The in-memory host with a data folder and B as its workspace folder, so the engine installs its access check. */
    private record HostOfB(FakeHost inner, Path data, Path workspaceFolder, Path project) implements EngineHost {
        @Override
        public HostWorkspace workspace() {
            return inner.workspace();
        }

        @Override
        public EngineLifecycle lifecycle() {
            return inner.lifecycle();
        }

        @Override
        public EndpointPolicy endpoint() {
            return inner.endpoint();
        }

        @Override
        public EngineSettings settings() {
            return inner.settings();
        }

        @Override
        public EngineDirectories directories() {
            EngineDirectories own = inner.directories();
            return new EngineDirectories() {
                @Override
                public Path runtimeDir() {
                    return own.runtimeDir();
                }

                @Override
                public Path coverageDir() {
                    return own.coverageDir();
                }

                @Override
                public Path toolsDir() {
                    return own.toolsDir();
                }

                @Override
                public Path sharedStoreDir() {
                    return own.sharedStoreDir();
                }

                @Override
                public Optional<Path> dataDir() {
                    return Optional.of(data);
                }

                @Override
                public Optional<Path> workspaceRoot() {
                    return Optional.of(workspaceFolder);
                }

                @Override
                public Optional<DeclaredWorkspace> declared() {
                    return Optional.of(new DeclaredWorkspace("B", List.of(project)));
                }

                @Override
                public Path fieldDir() {
                    return own.fieldDir();
                }

                @Override
                public List<Path> memoryRoots() {
                    return own.memoryRoots();
                }
            };
        }

        @Override
        public Reconciler reconciler() {
            return inner.reconciler();
        }

        @Override
        public WorkspaceWrites writes() {
            return inner.writes();
        }

        @Override
        public PersonChannel person() {
            return inner.person();
        }

        @Override
        public Instruments instruments() {
            return inner.instruments();
        }

        @Override
        public HostCapabilities capabilities() {
            return inner.capabilities();
        }

        @Override
        public <T extends LanguageBinding> Optional<T> binding(Class<T> kind) {
            return inner.binding(kind);
        }
    }

    @BeforeEach
    void layOutTwoWorkspaceFoldersAndAssembleTheEngineOfB() throws Exception {
        Path cache = Files.createDirectories(Path.of(System.getProperty("user.home"), ".cache"));
        root = Files.createTempDirectory(cache, "jawata-call-declares-");
        a = Files.createDirectories(root.resolve("A"));
        b = Files.createDirectories(root.resolve("B"));
        window = Files.createDirectories(root.resolve("w"));
        published = Files.createDirectories(root.resolve("p").resolve("a"));
        bProject = Files.createDirectories(root.resolve("bproj"));
        ownWindow = Files.createDirectories(root.resolve("ownwin"));
        noList = Files.createDirectories(root.resolve("nolist"));
        Files.createDirectories(a.resolve("editor-folders"));
        Files.createDirectories(b.resolve("editor-folders"));
        Files.writeString(a.resolve("editor-folders").resolve("win-a.txt"), window + "\n");
        Files.writeString(a.resolve("engine-access.txt"), published.toString());
        Files.writeString(b.resolve("editor-folders").resolve("win-b.txt"), ownWindow + "\n");
        Path data = Files.createDirectories(root.resolve("data"));
        Files.writeString(data.resolve("access-policy.json"), "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        FakeHost inner = new FakeHost(Files.createDirectories(root.resolve("host")), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true",
            "jawata.agent.brain", "{\"command\":[\"/bin/true\"],\"env\":{}}",
            "jawata.agent.hireBrains", "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"Haiku 5.5\"}}"));
        engine = JawataEngine.assemble(new HostOfB(inner, data, b, bProject));
        EngineState.current().booted();
        face = new AgentFace();
        face.attach(engine.api());
    }

    @AfterEach
    void stopTheEngineAndRemoveTheScratch() throws IOException {
        opened.forEach(AcpServer::closed);
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
        try (Stream<Path> all = Files.walk(root)) {
            all.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        }
    }

    private static String stranger() {
        return "stranger-" + UUID.randomUUID();
    }

    /** The {@code _meta} the door puts into a call: the chat's id, the window's name and the chat's working folder. */
    private static ObjectNode meta(String windowName, Path cwd) {
        ObjectNode meta = JSON.createObjectNode().put("jawata/root", "chat-1");
        if (windowName != null) {
            meta.put("jawata/window", windowName);
        }
        if (cwd != null) {
            meta.put("jawata/cwd", cwd.toString());
        }
        return meta;
    }

    /** One {@code tools/call} through the engine's protocol handler as {@code caller}; answers the tool's own response as text. */
    private String call(String caller, String tool, ObjectNode arguments, ObjectNode meta) throws Exception {
        ObjectNode params = JSON.createObjectNode().put("name", tool);
        params.set("arguments", arguments);
        if (meta != null) {
            params.set("_meta", meta);
        }
        ObjectNode request = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", ++ids).put("method", "tools/call");
        request.set("params", params);
        String reply = engine.getProtocolHandler().processMessage(JSON.writeValueAsString(request), CallerIdentity.supplied(caller));
        JsonNode answer = JSON.readTree(reply);
        assertTrue(answer.has("result"), "the protocol handler answered no result: " + reply);
        return answer.path("result").path("content").get(0).path("text").asText();
    }

    /** Whether the engine's real access decision refuses a write of a file in {@code folder}, asked as a {@code tools/call} of {@code caller}. */
    private boolean refused(String caller, Path folder, ObjectNode meta) throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "write").put("path", folder.resolve("note.md").toString()).put("content", "x");
        return call(caller, "files", arguments, meta).contains("ACCESS_DENIED");
    }

    private void assertTheWindowOfA(String caller, ObjectNode meta) throws Exception {
        assertFalse(refused(caller, window, meta), "a write in the window's folder was refused");
        assertFalse(refused(caller, published, meta), "a write in the folder A's engine publishes was refused");
        assertTrue(refused(caller, bProject, meta), "B's own project was allowed to the caller of A's window");
        assertTrue(refused(caller, noList, meta), "a folder in no list was allowed");
    }

    @Test
    @DisplayName("a tools/call of a caller B does not know, carrying the _meta of A's window win-a: a write in the window's folder and in what A publishes is allowed, B's own project and a folder in no list are refused")
    void aCallOfAnUnknownCallerIsJudgedByTheWindowItCarries() throws Exception {
        assertTheWindowOfA(stranger(), meta("win-a", window));
    }

    @Test
    @DisplayName("the _meta names only the working folder, which lies in the list of win-a: the same window is found")
    void aCallThatCarriesOnlyTheWorkingFolderIsJudgedByTheListThatHoldsIt() throws Exception {
        assertTheWindowOfA(stranger(), meta(null, window));
    }

    @Test
    @DisplayName("parity: the same calls with no _meta are judged as today, by B's union: B's own project and the folders of B's lists are allowed, the folder of A's window is refused")
    void aCallWithNoMetaIsJudgedByTheUnion() throws Exception {
        String caller = stranger();
        assertFalse(refused(caller, bProject, null), "B's own project was refused to a call with no _meta");
        assertFalse(refused(caller, ownWindow, null), "a folder of B's own list was refused to a call with no _meta");
        assertTrue(refused(caller, window, null), "a folder of A's window was allowed to a call with no _meta");
    }

    @Test
    @DisplayName("a _meta with a root only and no window and no working folder declares nothing: the caller keeps B's union")
    void aMetaWithNoWindowAndNoFolderDeclaresNothing() throws Exception {
        String caller = stranger();
        assertFalse(refused(caller, bProject, meta(null, null)), "B's own project was refused to a call whose _meta names no window");
        assertTrue(refused(caller, window, meta(null, null)), "a folder of A's window was allowed to a call whose _meta names no window");
    }

    @Test
    @DisplayName("a caller that session/new already declared is not overwritten by a _meta carrying another window: not the chat's id, and not main's key that speaks for the chat")
    void aCallerThatSessionNewDeclaredIsNotOverwrittenByMeta() throws Exception {
        String key = "principal-test-" + UUID.randomUUID();
        AcpServer server = face.open(new StandIn(key), message -> said.add(JSON.valueToTree(message)), null);
        opened.add(server);
        ObjectNode newParams = JSON.createObjectNode().put("cwd", window.toString());
        newParams.putObject("_meta").put("jawata/window", "win-a");
        int newId = ++ids;
        server.receive(JsonRpcMessage.request(newId, "session/new", newParams));
        String chat = said.stream().filter(m -> m.path("id").asInt(-1) == newId && m.path("result").has("sessionId")).findFirst().orElseThrow()
            .path("result").path("sessionId").asText();
        ObjectNode prompt = JSON.createObjectNode().put("sessionId", chat);
        prompt.putArray("prompt").addObject().put("type", "text").put("text", "hello");
        server.receive(JsonRpcMessage.request(++ids, "session/prompt", prompt));
        for (int waited = 0; waited < 10000 && !chat.equals(HireRegistry.shared().rootOf(key)); waited += 20) {
            Thread.sleep(20);
        }
        assertEquals(chat, HireRegistry.shared().rootOf(key), "the prompt did not make main's key speak for the chat session");
        ObjectNode other = meta("win-b", ownWindow);

        assertTheWindowOfA(chat, other);
        assertTheWindowOfA(key, other);
    }

    @Test
    @DisplayName("a Java tool called with the _meta of a window whose list lies in a sibling workspace folder named other-ws runs like any other tool and is not refused with a sentence about where the window's Java is held")
    void aJavaToolCalledWithTheMetaOfAWindowHeldElsewhereRunsLikeAnyOtherTool() throws Exception {
        Path otherWs = Files.createDirectories(root.resolve("other-ws"));
        Path elsewhere = Files.createDirectories(root.resolve("elsewhere-window"));
        Files.createDirectories(otherWs.resolve("editor-folders"));
        Files.writeString(otherWs.resolve("editor-folders").resolve("win-x.txt"), elsewhere + "\n");
        // the engine of this class holds no project, so the tool list has no search_symbols yet: a stand-in marked as Java stands for it
        if (engine.getToolRegistry().getTool("search_symbols").isEmpty()) {
            engine.getToolRegistry().register(new org.jawata.mcp.tools.Tool() {
                @Override public String getName() {
                    return "search_symbols";
                }
                @Override public String getDescription() {
                    return "a stand-in for a tool marked as one that answers about Java";
                }
                @Override public java.util.Map<String, Object> getInputSchema() {
                    return java.util.Map.of();
                }
                @Override public java.util.Set<String> languages() {
                    return java.util.Set.of("java");
                }
                @Override public ToolResponse execute(JsonNode arguments) {
                    return ToolResponse.success(java.util.Map.of("projects", "this engine's"));
                }
            });
        }
        String caller = stranger();
        ObjectNode meta = meta("win-x", elsewhere);

        String java = call(caller, "search_symbols", JSON.createObjectNode().put("query", "*"), meta);
        String health = call(caller, "health_check", JSON.createObjectNode(), meta);

        JsonNode javaAnswer = JSON.readTree(java);
        assertEquals("NOT_APPLICABLE", javaAnswer.path("error").path("code").asText(), "a Java tool of a window whose Java lies elsewhere must be refused by the one check as NOT_APPLICABLE, not by access: " + java);
        assertEquals("[\"java\"]", javaAnswer.path("data").path("toolLanguages").toString(), "the NOT_APPLICABLE answer names the language java: " + java);
        assertFalse(java.contains("This window's Java is held by"), "a Java tool was refused with the held-elsewhere sentence, which is no longer a rule: " + java);
        assertFalse(health.contains("This window's Java is held by"), "CONTROL: a tool that is not Java was refused: " + health);
    }

    @Test
    @DisplayName("a window list changed on disk between two calls with _meta is followed by the second call")
    void aWindowListChangedOnDiskIsFollowedByTheNextCall() throws Exception {
        Path moved = Files.createDirectories(root.resolve("moved"));
        String caller = stranger();
        // the working folder is always part of the declared folders, so this call names the window only: what the list holds is what decides
        ObjectNode meta = meta("win-a", null);
        assertFalse(refused(caller, window, meta), "CONTROL: the first call was not judged by the window's list");
        assertTrue(refused(caller, moved, meta), "CONTROL: a folder not yet in the list was allowed");

        Path list = a.resolve("editor-folders").resolve("win-a.txt");
        Files.writeString(list, moved + "\n");
        Files.setLastModifiedTime(list, FileTime.fromMillis(System.currentTimeMillis() + 10_000));

        assertFalse(refused(caller, moved, meta), "the folder the list now names was refused to the second call");
        assertTrue(refused(caller, window, meta), "the folder the list no longer names was still allowed to the second call");
    }

    @Test
    @DisplayName("the sessions declared by a call stay at the bound after more than the bound of different callers have called, and the one that called longest ago is the one forgotten")
    void theSessionsDeclaredByACallStayAtTheBound() throws Exception {
        SessionFolders sessions = engine.getToolRegistry().sessionFolders();
        int callers = SessionFolders.CALL_DECLARED_BOUND + 20;
        String first = "caller-0-" + UUID.randomUUID();
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (int i = 0; i < callers; i++) {
            String id = i == 0 ? first : "caller-" + i + "-" + UUID.randomUUID();
            ids.add(id);
            call(id, "health_check", JSON.createObjectNode(), meta("win-a", window));
        }
        String last = ids.get(ids.size() - 1);

        long declared = ids.stream().filter(sessions::isDeclared).count();
        assertEquals(SessionFolders.CALL_DECLARED_BOUND, declared, "the number of sessions declared by a call is not at the bound");
        assertTrue(sessions.isDeclared(last), "the caller that called last is not declared");
        assertFalse(sessions.isDeclared(first), "the caller that called longest ago is still declared");
    }

    @Test
    @DisplayName("E4 over the HTTP transport: a Java tool sent with a client's Mcp-Session-Id and the _meta of a window held by other-ws runs like any other tool, a tool that is not Java answers, and the same call with no client id is not refused either")
    void aJavaToolOverHttpWithTheMetaOfAWindowHeldElsewhereRunsLikeAnyOtherTool() throws Exception {
        Path otherWs = Files.createDirectories(root.resolve("other-ws"));
        Path elsewhere = Files.createDirectories(root.resolve("elsewhere-window"));
        Files.createDirectories(otherWs.resolve("editor-folders"));
        Files.writeString(otherWs.resolve("editor-folders").resolve("win-x.txt"), elsewhere + "\n");
        registerJavaStandIn();
        ObjectNode meta = meta("win-x", elsewhere);
        String client = "client-" + UUID.randomUUID();
        org.jawata.mcp.transport.HttpTransport transport = new org.jawata.mcp.transport.HttpTransport(
            org.jawata.mcp.fixtures.TransportFixtures.residentEndpoint(0, "127.0.0.1", HTTP_TOKEN),
            new org.jawata.mcp.fixtures.TransportFixtures.RecordingLifecycle());
        Thread runner = new Thread(() -> {
            try {
                transport.run(engine.getProtocolHandler()::processMessage);
            } catch (Exception ignored) {
                // run() returns on close
            }
        }, "AToolsCallDeclaresItsSessionTest-http");
        runner.setDaemon(true);
        runner.start();
        try {
            int port = transport.getActualPort();
            String java = httpCall(port, client, "search_symbols", meta);
            String health = httpCall(port, client, "health_check", meta);
            String unnamed = httpCall(port, null, "search_symbols", meta);

            JsonNode javaAnswer = JSON.readTree(JSON.readTree(java).path("result").path("content").get(0).path("text").asText());
            assertEquals("NOT_APPLICABLE", javaAnswer.path("error").path("code").asText(),
                "a Java tool sent over HTTP with the client's id and the _meta of a window whose Java lies elsewhere must be refused by the one check as NOT_APPLICABLE, not by access: " + java);
            assertEquals("[\"java\"]", javaAnswer.path("data").path("toolLanguages").toString(),
                "the NOT_APPLICABLE answer sent over HTTP names the language java: " + java);
            assertFalse(java.contains("This window's Java is held by"),
                "a Java tool sent over HTTP was refused with the held-elsewhere sentence, which is no longer a rule: " + java);
            assertTrue(health.contains("\"result\""), "a tool that is not Java was not answered over HTTP: " + health);
            assertFalse(health.contains("This window's Java is held by"), "CONTROL: a tool that is not Java was refused: " + health);
            assertFalse(unnamed.contains("This window's Java is held by"),
                "CONTROL: a call with no client id was declared by _meta and refused: " + unnamed);
        } finally {
            transport.close();
            runner.join(5000);
        }
    }

    private static final String HTTP_TOKEN = "test-token-e4-over-http";

    /** The one stand-in Java tool this engine lacks: a tool marked as one that answers about Java, so the Java refusal can be reached. */
    private void registerJavaStandIn() {
        if (engine.getToolRegistry().getTool("search_symbols").isEmpty()) {
            engine.getToolRegistry().register(new org.jawata.mcp.tools.Tool() {
                @Override public String getName() {
                    return "search_symbols";
                }
                @Override public String getDescription() {
                    return "a stand-in for a tool marked as one that answers about Java";
                }
                @Override public java.util.Map<String, Object> getInputSchema() {
                    return java.util.Map.of();
                }
                @Override public java.util.Set<String> languages() {
                    return java.util.Set.of("java");
                }
                @Override public ToolResponse execute(JsonNode arguments) {
                    return ToolResponse.success(java.util.Map.of("projects", "this engine's"));
                }
            });
        }
    }

    /** One tools/call as a real HTTP POST to the transport; the client's session id header is sent only when given. Answers the body. */
    private String httpCall(int port, String sessionId, String tool, ObjectNode meta) throws Exception {
        ObjectNode params = JSON.createObjectNode().put("name", tool);
        params.set("arguments", JSON.createObjectNode());
        params.set("_meta", meta);
        ObjectNode request = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 7).put("method", "tools/call");
        request.set("params", params);
        java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder()
            .uri(java.net.URI.create("http://127.0.0.1:" + port + "/mcp"))
            .header("Authorization", "Bearer " + HTTP_TOKEN)
            .POST(java.net.http.HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(request)));
        if (sessionId != null) {
            builder.header("Mcp-Session-Id", sessionId);
        }
        return java.net.http.HttpClient.newHttpClient()
            .send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString()).body();
    }
}
