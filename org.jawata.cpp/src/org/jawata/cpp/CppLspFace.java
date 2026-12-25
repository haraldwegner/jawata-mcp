package org.jawata.cpp;

import java.net.URI;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.RoutedFace;
import org.jawata.mcp.lsp.LanguageServerConversation;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.protocol.MessageRoute;
import org.jawata.spi.lang.LanguageProvider;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpHandler;

/**
 * The C++ language server as a face of the engine (Sprint 35a S6-2): a routed face on {@code /lsp-cpp} beside the Java one. One
 * conversation per editor connection, each over a {@link CppLanguageAnswers} of the C++ workspace this bundle's provider holds. The
 * face never starts a clangd, and a connection is refused when no engine is attached or no C++ provider is bound.
 */
public final class CppLspFace implements RoutedFace {

    static final String NAME = "lsp-cpp";
    static final String PATH = "/lsp-cpp";

    private static final long KEEPALIVE_SECONDS = 15;

    /** How long a file's text must stay as it is before its problems are asked for. */
    private static final long DEBOUNCE_MILLIS = 300;

    /** Runs the problem checks of every C++ editor connection: one thread, as the Java face has one. */
    private static final ScheduledExecutorService DIAGNOSTICS = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "lsp-cpp-diagnostics");
        t.setDaemon(true);
        return t;
    });

    /**
     * The real sender: the editor's three document messages go to the document table of the clangd session that holds the
     * file, and nothing else is forwarded. Package-private so that {@code CppLspFaceEditorTableTest} can drive the real sender.
     */
    static final CppLanguageAnswers.Sender CLANGD = CppLspFace::sendToClangd;

    private static void sendToClangd(ClangdSession session, String method, JsonNode params) {
        JsonNode document = params.path("textDocument");
        Path file = Path.of(URI.create(document.path("uri").asText()));
        switch (method) {
            case "textDocument/didOpen" -> session.editorOpen(file, document.path("text").asText(), document.path("version").asInt());
            case "textDocument/didChange" -> {
                JsonNode changes = params.path("contentChanges");
                if (!changes.isEmpty()) {
                    session.editorChange(file, changes, document.path("version").asInt());
                }
            }
            case "textDocument/didClose" -> session.editorClose(file);
            default -> {
            }
        }
    }

    private final long debounceMillis;
    private final CppWorkspace fixedWorkspace;
    private final CppLanguageAnswers.Sender sender;
    private final AtomicInteger connections = new AtomicInteger();
    private volatile CppProvider provider;
    private volatile EngineApi engine;

    /** The face as the component runtime builds it: the workspace is whatever the bound C++ provider holds. */
    public CppLspFace() {
        this(null, DEBOUNCE_MILLIS, CLANGD);
    }

    /** A face over the given workspace, for tests, asking for problems {@code debounceMillis} after a change. */
    CppLspFace(CppWorkspace workspace, long debounceMillis) {
        this(workspace, debounceMillis, CLANGD);
    }

    /** A face whose document sync goes through {@code sender}: a test sees what the connection sends to a clangd session. */
    CppLspFace(CppWorkspace workspace, long debounceMillis, CppLanguageAnswers.Sender sender) {
        this.debounceMillis = debounceMillis;
        this.fixedWorkspace = workspace;
        this.sender = sender;
    }

    /** The declarative service's reference: takes the bundle's own C++ provider and ignores every other language. */
    public void bindProvider(LanguageProvider languageProvider) {
        if (languageProvider instanceof CppProvider cpp) {
            this.provider = cpp;
        }
    }

    public void unbindProvider(LanguageProvider languageProvider) {
        if (languageProvider == provider) {
            this.provider = null;
        }
    }

    private CppWorkspace workspace() {
        if (fixedWorkspace != null) {
            return fixedWorkspace;
        }
        CppProvider bound = provider;
        return bound == null ? null : bound.workspace();
    }

    @Override
    public String path() {
        return PATH;
    }

    @Override
    public HttpHandler handler() {
        return route(KEEPALIVE_SECONDS);
    }

    /** The C++ language server's door on the listener: a connection per editor. */
    MessageRoute route(long keepaliveSeconds) {
        return new MessageRoute(PATH, this::open, method -> "$/cancelRequest".equals(method), keepaliveSeconds);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void attach(EngineApi api) {
        this.engine = api;
    }

    @Override
    public void detach() {
        this.engine = null;
    }

    /** Opens one connection: refused when no engine is attached or no C++ workspace is available. */
    MessageRoute.Session open(Consumer<JsonRpcMessage> out) {
        EngineApi attached = engine;
        if (attached == null) {
            throw new IllegalStateException("the C++ language face is not attached to an engine");
        }
        CppWorkspace ws = workspace();
        if (ws == null) {
            throw new IllegalStateException("no C++ provider is bound");
        }
        CallerIdentity caller = CallerIdentity.editor("lsp-cpp-" + connections.incrementAndGet());
        CppLanguageAnswers answers = new CppLanguageAnswers(ws, sender);
        LanguageServerConversation server = new LanguageServerConversation(answers, attached.tools(), caller, out, DIAGNOSTICS,
            debounceMillis);
        return new MessageRoute.Session() {
            @Override
            public void receive(JsonRpcMessage message) {
                server.receive(message);
            }

            @Override
            public void closed() {
                server.closed();
            }
        };
    }
}
