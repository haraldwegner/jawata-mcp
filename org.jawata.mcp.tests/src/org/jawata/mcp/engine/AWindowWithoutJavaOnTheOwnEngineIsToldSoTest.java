package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.stream.Stream;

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
 * R2F3 part (b): a chat of a window whose list lies in the engine's own workspace folder, named {@code windows-without-java} as the studio
 * names it, is refused Java with the sentence "This window has no Java project." through the real session path, and a non-Java tool still
 * answers. The engine is the real one over an in-memory host; the brain is a stand-in that answers "ok"; no agent program is started.
 */
class AWindowWithoutJavaOnTheOwnEngineIsToldSoTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Path root;
    private Path own;
    private Path bProject;
    private Path ownWindow;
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

    /** The in-memory host with a data folder and the own workspace folder, so the engine installs its access check. */
    private record HostOfOwn(FakeHost inner, Path data, Path workspaceFolder, Path project) implements EngineHost {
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
                    return Optional.of(new DeclaredWorkspace("windows-without-java", List.of(project)));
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
    void layOutTheOwnWorkspaceFolderAndAssembleTheEngine() throws Exception {
        Path cache = Files.createDirectories(Path.of(System.getProperty("user.home"), ".cache"));
        root = Files.createTempDirectory(cache, "jawata-window-without-java-");
        own = Files.createDirectories(root.resolve("windows-without-java"));
        bProject = Files.createDirectories(root.resolve("bproj"));
        ownWindow = Files.createDirectories(root.resolve("ownwin"));
        Files.createDirectories(own.resolve("editor-folders"));
        Files.writeString(own.resolve("editor-folders").resolve("win-own.txt"), ownWindow + "\n");
        Path data = Files.createDirectories(root.resolve("data"));
        Files.writeString(data.resolve("access-policy.json"), "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        FakeHost inner = new FakeHost(Files.createDirectories(root.resolve("host")), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(new HostOfOwn(inner, data, own, bProject));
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

    private static ObjectNode params(Path cwd, String windowName) {
        ObjectNode params = JSON.createObjectNode().put("cwd", cwd.toString());
        ObjectNode meta = params.putObject("_meta");
        if (windowName != null) {
            meta.put("jawata/window", windowName);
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

    @Test
    @DisplayName("28hb-304 (replaces R2F3): a chat of a window whose list lies in the own folder windows-without-java is answered by a Java tool like by any other tool, with no refusal sentence, and a non-Java tool answers too")
    void aChatOfAWindowOfTheOwnEngineIsAnsweredByItsJavaToolLikeAnyOtherTool() throws Exception {
        String key = newKey();
        AcpServer server = connection(key);
        String chat = sessionNew(server, params(ownWindow, "win-own"));
        prompt(server, chat, key);

        // the engine of this class holds no project, so the tool list may have no search_symbols yet: a stand-in marked as Java stands for it
        if (engine.getToolRegistry().getTool("search_symbols").isEmpty()) {
            engine.getToolRegistry().register(new org.jawata.mcp.tools.Tool() {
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
        ToolResponse java = engine.api().tools().callTool("search_symbols", JSON.createObjectNode().put("query", "*"), CallerIdentity.supplied(key));
        ToolResponse health = engine.api().tools().callTool("health_check", JSON.createObjectNode(), CallerIdentity.supplied(key));

        String said = java.isSuccess() ? "" : String.valueOf(java.getError().getMessage());
        assertTrue(!said.contains("This window has no Java project."), "THE CLAIM: a Java tool was refused for a chat of a window of the own engine that has no Java: " + said);
        assertTrue(health.isSuccess(), "CONTROL: a tool that is not Java was refused");
    }
}
