package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import org.jawata.mcp.agent.AcpServer;
import org.jawata.mcp.agent.AgentBrain;
import org.jawata.mcp.agent.AgentFace;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.SelfEndpoint;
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
 * Row 28hb-292, step E2: a chat session opened on an engine declares its window from the disk, and the engine's real access decision then
 * follows the declaration, for main's key and for a hire of main. Two sibling workspace folders A and B lie under a scratch root that is not
 * under the system temp folder; A holds the list of window {@code win-a} (naming {@code w}) and publishes {@code p/a}; the engine under test
 * is B, whose own project is {@code bproj}. The engine is the real one over an in-memory host with a data folder, so it installs the access
 * check; the brain is a stand-in that answers "ok". No test here starts a real agent: no agent program is named, and the host starts none.
 */
class ASessionIsDeclaredFromTheDiskTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Path root;
    private Path a;
    private Path b;
    private Path window;
    private Path published;
    private Path bProject;
    private Path ownWindow;
    private Path otherWindow;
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

    /**
     * A stand-in main brain that, when its session is prepared, asks the engine for the door of its own key and records it. The door is
     * what the main brain's agent is given; the chat it names is the one the registry ties the key to at that time.
     */
    private record DoorBrain(String key, Function<String, SelfEndpoint.Door> doors, List<SelfEndpoint.Door> seen) implements AgentBrain {
        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            chunks.accept("ok");
        }

        @Override
        public Optional<String> toolSessionKey() {
            return Optional.of(key);
        }

        @Override
        public void prepare(Runnable whenReady) {
            seen.add(doors.apply(key));
            whenReady.run();
        }
    }

    @BeforeEach
    void layOutTwoWorkspaceFoldersAndAssembleTheEngineOfB() throws Exception {
        Path cache = Files.createDirectories(Path.of(System.getProperty("user.home"), ".cache"));
        root = Files.createTempDirectory(cache, "jawata-session-declared-");
        a = Files.createDirectories(root.resolve("A"));
        b = Files.createDirectories(root.resolve("B"));
        window = Files.createDirectories(root.resolve("w"));
        published = Files.createDirectories(root.resolve("p").resolve("a"));
        bProject = Files.createDirectories(root.resolve("bproj"));
        ownWindow = Files.createDirectories(root.resolve("ownwin"));
        otherWindow = Files.createDirectories(root.resolve("otherwin"));
        noList = Files.createDirectories(root.resolve("nolist"));
        Files.createDirectories(a.resolve("editor-folders"));
        Files.createDirectories(b.resolve("editor-folders"));
        Files.writeString(a.resolve("editor-folders").resolve("win-a.txt"), window + "\n");
        Files.writeString(a.resolve("engine-access.txt"), published.toString());
        Files.writeString(b.resolve("editor-folders").resolve("win-b.txt"), ownWindow + "\n");
        Files.writeString(b.resolve("editor-folders").resolve("win-other.txt"), otherWindow + "\n");
        Path data = Files.createDirectories(root.resolve("data"));
        Files.writeString(data.resolve("access-policy.json"), "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        FakeHost inner = new FakeHost(Files.createDirectories(root.resolve("host")), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true",
            DoorSource.PROGRAM_SETTING, "/opt/door/jawata-forwarder",
            DoorSource.ROUTES_SETTING, "/opt/door/routes.json"));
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

    private static String newKey() {
        return "principal-test-" + UUID.randomUUID();
    }

    private AcpServer connection(String mainKey) {
        AcpServer server = face.open(new StandIn(mainKey), message -> said.add(JSON.valueToTree(message)), null);
        opened.add(server);
        return server;
    }

    private AcpServer connectionOf(AgentBrain brain) {
        AcpServer server = face.open(brain, message -> said.add(JSON.valueToTree(message)), null);
        opened.add(server);
        return server;
    }

    private static ObjectNode params(Path cwd, String windowName, List<Path> folders) {
        ObjectNode params = JSON.createObjectNode().put("cwd", cwd.toString());
        ObjectNode meta = params.putObject("_meta");
        if (windowName != null) {
            meta.put("jawata/window", windowName);
        }
        if (!folders.isEmpty()) {
            folders.forEach(folder -> meta.putArray("jawata/folders").add(folder.toString()));
        }
        return params;
    }

    private String answerTo(int id, String field) {
        return said.stream().filter(m -> m.path("id").asInt(-1) == id && m.path("result").has(field)).findFirst().orElseThrow()
            .path("result").path(field).asText();
    }

    /** Sends session/new and answers the chat session's id. */
    private String sessionNew(AcpServer server, ObjectNode params) {
        int id = ++ids;
        server.receive(JsonRpcMessage.request(id, "session/new", params));
        return answerTo(id, "sessionId");
    }

    /** Drives one prompt through the connection, so that main's key speaks for the chat session, and waits until the registry knows it. */
    private void prompt(AcpServer server, String chatSession, String mainKey) throws InterruptedException {
        ObjectNode prompt = JSON.createObjectNode().put("sessionId", chatSession);
        prompt.putArray("prompt").addObject().put("type", "text").put("text", "hello");
        server.receive(JsonRpcMessage.request(++ids, "session/prompt", prompt));
        for (int waited = 0; waited < 10000 && !chatSession.equals(HireRegistry.shared().rootOf(mainKey)); waited += 20) {
            Thread.sleep(20);
        }
        assertEquals(chatSession, HireRegistry.shared().rootOf(mainKey), "the prompt did not make main's key speak for the chat session");
    }

    /** Whether the engine's real access decision refuses {@code caller} a write of a file in {@code folder}. */
    private boolean refused(String caller, Path folder) throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "write").put("path", folder.resolve("note.md").toString()).put("content", "x");
        ToolResponse answer = engine.api().tools().callTool("files", arguments, CallerIdentity.supplied(caller));
        return !answer.isSuccess() && answer.getError() != null && "ACCESS_DENIED".equals(answer.getError().getCode());
    }

    private void assertTheWindowOfA(String caller) throws Exception {
        assertFalse(refused(caller, window), "a write in the window's folder was refused");
        assertFalse(refused(caller, published), "a write in the folder A's engine publishes was refused");
        assertTrue(refused(caller, bProject), "B's own project was allowed to the chat of A's window");
        assertTrue(refused(caller, noList), "a folder in no list was allowed");
    }

    @Test
    @DisplayName("a chat opened with session/new on B, naming a window whose list lies in A, and a prompt: main's key writes in the window and in what A publishes, and is refused B's own project and a folder in no list")
    void aNewSessionOfAWindowOfASiblingIsDeclared() throws Exception {
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(window, "win-a", List.of()));
        prompt(server, chat, key);

        assertTheWindowOfA(key);
    }

    @Test
    @DisplayName("E6b: a chat opened with session/new naming the window win-a and the cwd w answers that window name and that cwd, and so does a hire of main")
    void aNewSessionAnswersItsWindowNameAndCwd() throws Exception {
        String key = newKey();
        String hire = "hire-of-main-" + UUID.randomUUID();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(window, "win-a", List.of()));
        prompt(server, chat, key);
        HireRegistry.shared().speaksFor(hire, key);

        var sessionFolders = engine.getToolRegistry().sessionFolders();
        assertEquals(Optional.of(new org.jawata.mcp.access.SessionFolders.ChatWindow("win-a", window.toString())), sessionFolders.windowOf(chat),
            "the chat did not answer the window name and the cwd it was opened with");
        assertEquals(sessionFolders.windowOf(chat), sessionFolders.windowOf(hire), "a hire of main did not answer its chat's window");
    }

    @Test
    @DisplayName("the same through session/load: the loaded session, given a prompt, declares its window")
    void aLoadedSessionOfAWindowOfASiblingIsDeclared() throws Exception {
        String firstKey = newKey();
        AcpServer first = connection(firstKey);
        String chat = sessionNew(first, params(noList, null, List.of()));
        prompt(first, chat, firstKey);
        first.closed();

        String key = newKey();
        AcpServer second = connection(key);
        int id = ++ids;
        second.receive(JsonRpcMessage.request(id, "session/load", params(window, "win-a", List.of()).put("sessionId", chat)));
        assertEquals(chat, answerTo(id, "sessionId"), "session/load did not answer the loaded session: " + said);
        prompt(second, chat, key);

        assertTheWindowOfA(key);
    }

    @Test
    @DisplayName("a hire of main, a caller registered as speaking for main's key, gets the same answers as main")
    void aHireOfMainGetsTheAnswersOfMain() throws Exception {
        String key = newKey();
        String hire = "hire-of-main-" + UUID.randomUUID();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(window, "win-a", List.of()));
        prompt(server, chat, key);
        HireRegistry.shared().speaksFor(hire, key);

        assertEquals(chat, HireRegistry.shared().rootOf(hire), "a hire of main does not trace back to the chat session");
        assertTheWindowOfA(hire);
    }

    @Test
    @DisplayName("a caller that is no chat session keeps today's union: B's own project and the folders B's lists hold, and not a folder of A's window")
    void aCallerOfNoChatKeepsTheUnion() throws Exception {
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(window, "win-a", List.of()));
        prompt(server, chat, key);

        String stranger = "stranger-" + UUID.randomUUID();
        assertFalse(refused(stranger, bProject), "B's own project was refused to a caller of no chat");
        assertFalse(refused(stranger, ownWindow), "a folder of B's own window list was refused to a caller of no chat");
        assertTrue(refused(stranger, window), "a folder of A's window was allowed to a caller of no chat");
    }

    @Test
    @DisplayName("a window whose list lies in B itself but whose folders share no folder with B's workspace: the chat gets its own folders only, not B's own project and not another window's folders (28hb-304: the workspace is added only where the window and the workspace share a folder)")
    void aWindowHeldByBThatSharesNoFolderWithItGetsItsFoldersAndNotBsProject() throws Exception {
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(ownWindow, "win-b", List.of()));
        prompt(server, chat, key);

        assertFalse(refused(key, ownWindow), "a write in the held window's folder was refused");
        assertTrue(refused(key, bProject), "B's own project was allowed to the chat of a window that shares no folder with B's workspace");
        assertTrue(refused(key, otherWindow), "the folder of another window of B was allowed to the chat of this one");
        assertTrue(refused(key, window), "the folder of A's window was allowed to the chat of B's");
    }

    @Test
    @DisplayName("a chat with no window found and no folders given declares nothing: main's key keeps today's union")
    void aChatWithNoWindowFoundDeclaresNothing() throws Exception {
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(noList, null, List.of()));
        prompt(server, chat, key);

        assertFalse(refused(key, bProject), "B's own project was refused to a chat that declared nothing");
        assertFalse(refused(key, otherWindow), "a folder of B's lists was refused to a chat that declared nothing");
        assertTrue(refused(key, window), "a folder of A's window was allowed to a chat that declared nothing");
    }

    @Test
    @DisplayName("a chat of a window whose list lies in a sibling workspace folder named other-ws is answered by a Java tool like by any other tool: nothing is refused for a window whose Java lies elsewhere (28hb-304)")
    void aChatOfAWindowOfASiblingIsAnsweredByAJavaToolLikeAnyOther() throws Exception {
        Path otherWs = Files.createDirectories(root.resolve("other-ws"));
        Path elsewhere = Files.createDirectories(root.resolve("elsewhere-window"));
        Files.createDirectories(otherWs.resolve("editor-folders"));
        Files.writeString(otherWs.resolve("editor-folders").resolve("win-x.txt"), elsewhere + "\n");
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(elsewhere, "win-x", List.of()));
        prompt(server, chat, key);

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
        ToolResponse java = engine.api().tools().callTool("search_symbols", JSON.createObjectNode().put("query", "*"), CallerIdentity.supplied(key));
        ToolResponse health = engine.api().tools().callTool("health_check", JSON.createObjectNode(), CallerIdentity.supplied(key));

        assertEquals("NOT_APPLICABLE", java.getError().getCode(), "a Java tool in an engine with no Java project is refused by the one check as NOT_APPLICABLE, not by ACCESS: " + java);
        assertEquals(List.of("java"), ((Map<?, ?>) java.getData()).get("toolLanguages"), "the NOT_APPLICABLE answer names the language it applies to: " + java);
        assertTrue(health.isSuccess(), "CONTROL: a tool that is not Java was refused");
    }

    @Test
    @DisplayName("after the connection's closed the same key is back on today's union")
    void aClosedConnectionForgetsTheDeclaration() throws Exception {
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(window, "win-a", List.of()));
        prompt(server, chat, key);
        assertTrue(refused(key, bProject), "CONTROL: the declaration was not in force before the connection closed");

        server.closed();

        assertFalse(refused(key, bProject), "B's own project is still refused after the connection closed");
        assertTrue(refused(key, window), "A's window is still allowed after the connection closed");
    }

    @Test
    @DisplayName("before any prompt the main brain's door carries the chat it opened: the chat session, the window name and the cwd the chat declared")
    void theDoorOfMainBeforeAnyPromptCarriesItsChatsWindowAndCwd() throws Exception {
        String key = newKey();
        List<SelfEndpoint.Door> seen = new CopyOnWriteArrayList<>();
        AcpServer server = connectionOf(new DoorBrain(key, engine.doorSource(), seen));
        String chat = sessionNew(server, params(window, "win-a", List.of(window)));

        assertEquals(1, seen.size(), "the brain was not prepared once for the chat");
        assertEquals(chat, seen.get(0).chatSession(), "the door of main carries main's own key, not the chat it opened");
        assertEquals("win-a", seen.get(0).window(), "the door of main names no window of the chat");
        assertEquals(window.toString(), seen.get(0).cwd(), "the door of main names no cwd of the chat");
    }

    @Test
    @DisplayName("the door of main names the Java workspace of its chat's window when another workspace holds it, and none where the host holds it or there is no window")
    void theDoorOfMainNamesTheJavaWorkspaceOfItsChatOnlyWhenAnotherWorkspaceHoldsIt() throws Exception {
        String key = newKey();
        List<SelfEndpoint.Door> seen = new CopyOnWriteArrayList<>();
        AcpServer server = connectionOf(new DoorBrain(key, engine.doorSource(), seen));
        sessionNew(server, params(window, "win-a", List.of(window)));
        sessionNew(server, params(ownWindow, "win-b", List.of(ownWindow)));
        sessionNew(server, params(noList, null, List.of()));

        assertFalse(seen.get(0).javaWorkspace().isEmpty(), "the window whose Java another workspace holds has no Java workspace in its door");
        assertEquals("B", seen.get(1).javaWorkspace(), "the window whose Java workspace B holds did not name B in its door");
        assertEquals("", seen.get(2).javaWorkspace(), "a chat with no window names a Java workspace in its door");
    }

    @Test
    @DisplayName("a second chat opened on the same main brain gets its own window in the door built at its session/new, and a prompt in it leaves the tie as it is")
    void aSecondChatOnTheSameMainBrainGetsItsOwnWindowInItsDoor() throws Exception {
        String key = newKey();
        List<SelfEndpoint.Door> seen = new CopyOnWriteArrayList<>();
        AcpServer server = connectionOf(new DoorBrain(key, engine.doorSource(), seen));
        sessionNew(server, params(window, "win-a", List.of(window)));
        String second = sessionNew(server, params(ownWindow, "win-b", List.of(ownWindow)));

        assertEquals(2, seen.size(), "the brain was not prepared once for each chat");
        assertEquals(second, seen.get(1).chatSession(), "the door built for the second chat does not carry the second chat");
        assertEquals("win-b", seen.get(1).window(), "the door built for the second chat does not name the second chat's window");
        prompt(server, second, key);
        assertEquals(second, HireRegistry.shared().rootOf(key), "a prompt in the second chat changed the tie made at its session/new");
    }

    @Test
    @DisplayName("a side session is not tied: the main brain is not prepared for it and the registry keeps no entry for main's key")
    void aSideSessionIsNotTiedToMainsKey() throws Exception {
        String key = newKey();
        List<SelfEndpoint.Door> seen = new CopyOnWriteArrayList<>();
        AcpServer server = connectionOf(new DoorBrain(key, engine.doorSource(), seen));
        ObjectNode side = params(window, "win-a", List.of(window));
        side.with("_meta").put("jawata/side", true);
        sessionNew(server, side);

        assertTrue(seen.isEmpty(), "a side session prepared the main brain");
        assertEquals(key, HireRegistry.shared().rootOf(key), "the registry has an entry for main's key after a side session");
    }
}
