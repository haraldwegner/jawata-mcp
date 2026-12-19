package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.jawata.mcp.agent.AcpServer;
import org.jawata.mcp.agent.AgentBrain;
import org.jawata.mcp.agent.AgentFace;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.tools.Tool;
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
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.jawata.standin.FakeLanguageProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * L4 of interim cut B1: a chat that names folders in its session/new, to an engine that has no window list for it, is held by this engine
 * when a project loaded in this engine lies inside (or is) one of those folders, so the engine's Java answers it; where no loaded project
 * touches its folders, or the chat names no folder, the window stays one without Java on this engine. The engine is the real one over an
 * in-memory host; the brain is a stand-in that answers "ok" (the host's stand-in brain and hire brains are in force, so no agent program is
 * started); the loaded project is what a bound language's workspace reports.
 */
class AChatWindowWithNoListIsHeldByTheEngineThatLoadsItsFoldersTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Path root;
    private Path own;
    private Path parent;
    private Path project;
    private Path elsewhere;
    private JawataEngine engine;
    private AgentFace face;
    private LanguageProvider language;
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

    /** The stand-in language with one difference: its workspace holds the one project it is given. */
    private record WithOneProject(FakeLanguageProvider inner, Path projectRoot) implements LanguageProvider, ToolSource {
        @Override
        public String language() {
            return inner.language();
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            return inner.verdict(context);
        }

        @Override
        public ChangePaths paths(ProviderContext context) {
            return inner.paths(context);
        }

        @Override
        public SymbolAnchors anchors(ProviderContext context) {
            return inner.anchors(context);
        }

        @Override
        public Optional<TestRuntime> tests(ProviderContext context) {
            return inner.tests(context);
        }

        @Override
        public List<Tool> tools(ToolNeeds needs) {
            return inner.tools(needs);
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            LoadedWorkspace.ProjectInfo info = new LoadedWorkspace.ProjectInfo("proj", projectRoot, "maven", 1, 1, 0, 0, Instant.EPOCH, "proj");
            // every answer is the one of a workspace with nothing loaded, except the list of projects
            return Optional.of((LoadedWorkspace) Proxy.newProxyInstance(LoadedWorkspace.class.getClassLoader(), new Class<?>[] {LoadedWorkspace.class},
                (proxy, method, args) -> "projects".equals(method.getName()) ? List.of(info) : method.invoke(LoadedWorkspace.NONE, args)));
        }
    }

    /** The in-memory host with a data folder and the own workspace folder, so the engine installs its access check and reads the window lists. */
    private record HostOfOwn(FakeHost inner, Path data, Path workspaceFolder) implements EngineHost {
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
                    return Optional.of(new DeclaredWorkspace("ws-own", List.of()));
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
    void layOutTheScratchAndAssembleTheEngineWithOneLoadedProject() throws Exception {
        Path cache = Files.createDirectories(Path.of(System.getProperty("user.home"), ".cache"));
        root = Files.createTempDirectory(cache, "jawata-chat-no-list-").toRealPath();
        own = Files.createDirectories(root.resolve("own-workspace"));
        // no window list is written: the folder of the lists exists and is empty
        Files.createDirectories(own.resolve("editor-folders"));
        parent = Files.createDirectories(root.resolve("parent"));
        project = Files.createDirectories(parent.resolve("proj"));
        elsewhere = Files.createDirectories(root.resolve("elsewhere"));
        Path data = Files.createDirectories(root.resolve("data"));
        Files.writeString(data.resolve("access-policy.json"), "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        FakeHost inner = new FakeHost(Files.createDirectories(root.resolve("host")), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(new HostOfOwn(inner, data, own));
        EngineState.current().booted();
        language = new WithOneProject(new FakeLanguageProvider(), project);
        engine.whiteboard().bindProvider(language);
        face = new AgentFace();
        face.attach(engine.api());
    }

    @AfterEach
    void stopTheEngineAndRemoveTheScratch() throws IOException {
        opened.forEach(AcpServer::closed);
        engine.whiteboard().unbindProvider(language);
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

    /** The parameters of a session/new: the working folder when given, and in its _meta the window's name and folders when given. */
    private static ObjectNode params(Path cwd, String windowName, List<Path> folders) {
        ObjectNode params = JSON.createObjectNode();
        if (cwd != null) {
            params.put("cwd", cwd.toString());
        }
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

    /** Drives one prompt through the connection, so that main's key speaks for the chat session. */
    private void prompt(AcpServer server, String chatSession, String mainKey) throws InterruptedException {
        ObjectNode prompt = JSON.createObjectNode().put("sessionId", chatSession);
        prompt.putArray("prompt").addObject().put("type", "text").put("text", "hello");
        server.receive(JsonRpcMessage.request(++ids, "session/prompt", prompt));
        for (int waited = 0; waited < 10000 && !chatSession.equals(HireRegistry.shared().rootOf(mainKey)); waited += 20) {
            Thread.sleep(20);
        }
        assertEquals(chatSession, HireRegistry.shared().rootOf(mainKey), "the prompt did not make main's key speak for the chat session");
    }

    /** A tool marked as one that answers about Java, standing for search_symbols, which the stand-in language does not publish. */
    private void registerJavaStandIn() {
        if (engine.getToolRegistry().getTool("search_symbols").isEmpty()) {
            engine.getToolRegistry().register(new Tool() {
                @Override public String getName() {
                    return "search_symbols";
                }
                @Override public String getDescription() {
                    return "a stand-in for a tool marked as one that answers about Java";
                }
                @Override public Map<String, Object> getInputSchema() {
                    return Map.of();
                }
                @Override public java.util.Set<String> languages() {
                    return java.util.Set.of("java");
                }
                @Override public ToolResponse execute(JsonNode arguments) {
                    return ToolResponse.success(Map.of("projects", "this engine's"));
                }
            });
        }
    }

    private ToolResponse javaToolOf(String key) throws Exception {
        registerJavaStandIn();
        return engine.api().tools().callTool("search_symbols", JSON.createObjectNode().put("query", "*"), CallerIdentity.supplied(key));
    }

    /** What the access check holds as the workspace of the chat main's key speaks for, the engine's one loaded project being the project. */
    private List<Path> workspaceOfTheChat(String key) {
        return engine.getToolRegistry().sessionFolders().workspaceOf(key, List.of(project), List.of(), List.of());
    }

    /**
     * Whether the workspace of the chat holds the project. The access check keeps its places in lower case where the file system ignores case (macOS, Windows),
     * so a place is the project when it is the same file, not when it is the same spelling (CI run 50122442643, macOS).
     */
    private boolean workspaceOfTheChatHoldsTheProject(String key) throws IOException {
        for (Path place : workspaceOfTheChat(key)) {
            if (Files.exists(place) && Files.isSameFile(place, project)) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("L4 (1): a chat that names a folder a loaded project lies inside, to an engine with no list for its window, is held: its Java tool answers and its workspace holds the project")
    void aChatWhoseFolderHoldsALoadedProjectIsHeldByThisEngine() throws Exception {
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(parent, null, List.of(parent)));
        prompt(server, chat, key);

        ToolResponse java = javaToolOf(key);

        assertTrue(java.isSuccess(), "a Java tool refused a chat whose folder holds a project loaded in this engine: "
            + (java.getError() == null ? "" : java.getError().getMessage()));
        assertTrue(workspaceOfTheChatHoldsTheProject(key), "the chat's workspace does not hold the loaded project's root: " + workspaceOfTheChat(key));
    }

    @Test
    @DisplayName("28hb-304 (replaces L4 (2)): a chat that names a folder no loaded project touches, with no list, is served its folders and not the project, and its Java tool is not refused")
    void aChatWhoseFolderNoLoadedProjectTouchesIsServedItsFoldersAndNotTheProject() throws Exception {
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(elsewhere, null, List.of(elsewhere)));
        prompt(server, chat, key);

        ToolResponse java = javaToolOf(key);

        assertTrue(java.isSuccess() || !String.valueOf(java.getError().getMessage()).contains("This window has no Java project."),
            "THE CLAIM: a Java tool was refused a chat whose folders no loaded project of this engine touches");
        assertFalse(workspaceOfTheChatHoldsTheProject(key), "the chat's workspace holds a project its folders do not touch: " + workspaceOfTheChat(key));
    }

    @Test
    @DisplayName("28hb-304 (replaces L4 (3)): a chat that names only a window, or only a working folder, and no folder, with no list, is served no project of this engine, and its Java tool is not refused")
    void aChatThatNamesNoFolderIsServedNoProjectOfThisEngine() throws Exception {
        // only a window name, no working folder and no folders: declared, not held, told the window has no Java project
        String namedKey = newKey();
        AcpServer namedServer = connection(namedKey);
        String named = sessionNew(namedServer, params(null, "a-window-with-no-list", List.of()));
        prompt(namedServer, named, namedKey);

        ToolResponse java = javaToolOf(namedKey);

        assertTrue(java.isSuccess() || !String.valueOf(java.getError().getMessage()).contains("This window has no Java project."),
            "THE CLAIM: a Java tool was refused a chat that named only a window");
        assertFalse(workspaceOfTheChatHoldsTheProject(namedKey),"the workspace of a chat that named only a window holds the project");

        // only a working folder that holds the project, no window and no folders: nothing is declared, the chat is not held
        String cwdKey = newKey();
        AcpServer cwdServer = connection(cwdKey);
        String cwdChat = sessionNew(cwdServer, params(parent, null, List.of()));
        prompt(cwdServer, cwdChat, cwdKey);

        assertFalse(engine.getToolRegistry().sessionFolders().isDeclared(cwdChat), "a chat that named only a working folder was declared");
    }
}
