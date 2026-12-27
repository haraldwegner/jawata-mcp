package org.jawata.mcp.lsp;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * One language-server conversation (Sprint 28h, S16a; split from the Java server in Sprint 35a, M5): what an editor says arrives as
 * {@link JsonRpcMessage}s through {@link #receive}, in the order it was said, and what the server says goes out through the consumer
 * it was given. It knows nothing of streams or HTTP: a transport reads frames and feeds this, and writes what comes out.
 *
 * <p>The conversation owns the protocol: initialize, shutdown and exit, the dispatch of requests, the files the editor has open, the
 * debounced problems and the progress. Everything that depends on a language's model is asked of the {@link LanguageAnswers} it was
 * given: the text of an open buffer, the requests the language answers, the protocol form of a problem.</p>
 *
 * <p>A file the language does not hold (outside every loaded project) is ignored, and the editor is not told it failed, because an
 * editor opens every file it has.</p>
 *
 * <p>Whatever the engine's tools can answer is asked of the tools through the one gate every call goes through, as the editor's own
 * caller. The problems of an open file are asked of {@code get_diagnostics} a moment after the person stops typing, and the answer is
 * published only if the text is still the text it was asked about.</p>
 */
public final class LanguageServerConversation {

    private static final Logger log = LoggerFactory.getLogger(LanguageServerConversation.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    public static final int INVALID_REQUEST = -32600;
    public static final int METHOD_NOT_FOUND = -32601;

    private static final int MOST_PROBLEMS_PER_FILE = 500;

    private final LanguageAnswers answers;
    private final ToolCalls tools;
    private final CallerIdentity caller;
    private final Consumer<JsonRpcMessage> out;
    private final ScheduledExecutorService scheduler;
    private final long debounceMillis;
    private final Map<String, ScheduledFuture<?>> pendingDiagnostics = new ConcurrentHashMap<>();
    /** The files this editor has open and the language holds: what is checked again when something else on disk changes. */
    private final Set<String> openFiles = ConcurrentHashMap.newKeySet();
    private boolean shuttingDown;
    private final LspRequests requests;
    private boolean editorTakesWatchRequests;
    private boolean editorTakesProgress;
    private final AtomicInteger progressTokens = new AtomicInteger();
    /** The folders the editor named when it started; loaded once it has said it is ready. */
    private List<String> startFolders = List.of();

    /**
     * @param answers        what the language answers
     * @param tools          the engine's one gate to its tools
     * @param caller         who this conversation's tool calls are recorded as
     * @param out            where the server's messages go
     * @param scheduler      runs the diagnostics a moment after the last change; shared by the conversations of one engine
     * @param debounceMillis how long the text must stay unchanged before its problems are asked for
     */
    public LanguageServerConversation(LanguageAnswers answers, ToolCalls tools, CallerIdentity caller, Consumer<JsonRpcMessage> out,
            ScheduledExecutorService scheduler, long debounceMillis) {
        this.answers = answers;
        this.tools = tools;
        this.caller = caller;
        this.out = out;
        this.scheduler = scheduler;
        this.debounceMillis = debounceMillis;
        this.requests = new LspRequests(out);
        answers.register(requests, out, openFiles::contains);
    }

    /**
     * Handles one message from the editor.
     *
     * @return false once the editor has said {@code exit}, when the conversation is over
     */
    public boolean receive(JsonRpcMessage message) {
        String method = message.getMethod();
        if (method == null) {
            return true; // an answer to something this server asked: nothing asked yet
        }
        if ("exit".equals(method)) {
            pendingDiagnostics.values().forEach(pending -> pending.cancel(false));
            pendingDiagnostics.clear();
            requests.closeAll();
            return false;
        }
        try {
            if (message.isRequest()) {
                request(message);
            } else {
                notification(message);
            }
        } catch (Exception e) {
            log.warn("The language server failed on {}", method, e);
            if (message.isRequest()) {
                out.accept(JsonRpcMessage.errorResponse(message.getId(), JsonRpcMessage.JsonRpcError.INTERNAL_ERROR, String.valueOf(e), null));
            }
        }
        return true;
    }

    /**
     * The editor's connection is gone, with or without a {@code didClose} for each file: the checks still waiting are dropped and the
     * files the editor had open are released, so an agent is not refused a write by text nobody can save any more.
     */
    public void closed() {
        pendingDiagnostics.values().forEach(pending -> pending.cancel(false));
        pendingDiagnostics.clear();
        requests.closeAll();
        for (String uri : List.copyOf(openFiles)) {
            openFiles.remove(uri);
            try {
                answers.close(uri);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private void request(JsonRpcMessage message) {
        Object id = message.getId();
        if (shuttingDown) {
            out.accept(JsonRpcMessage.errorResponse(id, INVALID_REQUEST, "the server is shutting down", null));
            return;
        }
        switch (message.getMethod()) {
            case "initialize" -> {
                JsonNode params = message.getParams();
                editorTakesWatchRequests = params != null
                    && params.path("capabilities").path("workspace").path("didChangeWatchedFiles").path("dynamicRegistration").asBoolean(false);
                editorTakesProgress = params != null && params.path("capabilities").path("window").path("workDoneProgress").asBoolean(false);
                startFolders = foldersOf(params);
                Map<String, Object> result = initializeResult();
                @SuppressWarnings("unchecked")
                Map<String, Object> capabilities = (Map<String, Object>) result.get("capabilities");
                capabilities.putAll(requests.capabilities());
                out.accept(JsonRpcMessage.successResponse(id, result));
            }
            case "shutdown" -> {
                shuttingDown = true;
                out.accept(JsonRpcMessage.successResponse(id, null));
            }
            default -> {
                if (requests.handles(message.getMethod())) {
                    requests.dispatch(message);
                } else {
                    out.accept(JsonRpcMessage.errorResponse(id, METHOD_NOT_FOUND, "method not found: " + message.getMethod(), null));
                }
            }
        }
    }

    private void notification(JsonRpcMessage message) throws Exception {
        JsonNode params = message.getParams();
        switch (message.getMethod()) {
            case "textDocument/didOpen" -> {
                JsonNode document = params.path("textDocument");
                String uri = document.path("uri").asText();
                if (answers.holds(uri)) {
                    answers.open(uri, document.path("text").asText(""));
                    requests.textChanged(uri);
                    openFiles.add(uri);
                    askForProblems(uri);
                }
            }
            case "textDocument/didChange" -> {
                String uri = params.path("textDocument").path("uri").asText();
                if (answers.change(uri, params.get("contentChanges"))) {
                    requests.textChanged(uri);
                    openFiles.forEach(this::askForProblems); // the other open files may use what changed, and the buffers share one owner, so they see it
                }
            }
            case "textDocument/didClose" -> {
                String uri = params.path("textDocument").path("uri").asText();
                if (answers.holds(uri)) {
                    cancelPending(uri);
                    requests.textChanged(uri);
                    openFiles.remove(uri);
                    if (answers.close(uri)) {
                        publish(uri, List.of()); // a closed file has no problems of the editor's to show
                    }
                }
            }
            case "$/cancelRequest" -> requests.cancel(params.path("id"));
            case "initialized" -> {
                askEditorToWatchTheSources();
                loadFolders(startFolders);
            }
            case "workspace/didChangeWorkspaceFolders" -> loadFolders(addedFolders(params));
            case "workspace/didChangeWatchedFiles" -> openFiles.forEach(this::askForProblems); // a file other than these changed, and may have broken them
            case "workspace/didChangeConfiguration" -> configurationChanged(params);
            default -> {
                // $/cancelRequest and other notifications: nothing to do yet, and an unknown notification is not an error
            }
        }
    }

    /**
     * Hands one configuration notification to the engine's settings and to the language's own part (28l S10c). A failure is logged and
     * never reaches the editor.
     */
    private void configurationChanged(JsonNode params) {
        JsonNode settings = params.path("settings");
        try {
            org.jawata.mcp.engine.EditorSettings.apply(settings);
            answers.configurationChanged(settings);
        } catch (RuntimeException e) {
            log.warn("the editor's configuration could not be applied: {}", e.getMessage());
        }
    }

    /**
     * Asks the editor to tell the server when a source file or a build file changes on disk, when the editor says it can be asked. Files
     * the person changes in another program are then noticed, instead of only the ones open in this editor.
     */
    private void askEditorToWatchTheSources() {
        if (!editorTakesWatchRequests) {
            return;
        }
        List<Map<String, Object>> watchers = new ArrayList<>();
        for (String glob : answers.watchedGlobs()) {
            watchers.add(Map.of("globPattern", glob));
        }
        out.accept(JsonRpcMessage.request("jawata-watched-files", "client/registerCapability", JSON.valueToTree(Map.of("registrations", List.of(
            Map.of("id", "jawata-watched-files", "method", "workspace/didChangeWatchedFiles", "registerOptions", Map.of("watchers", watchers)))))));
    }

    // ---- workspace folders and progress -------------------------------------------------------------------------------------------------

    /** The folders the editor opened with: its workspace folders, or its root when it named no folders. */
    private static List<String> foldersOf(JsonNode params) {
        List<String> uris = new ArrayList<>();
        if (params != null) {
            for (JsonNode folder : params.path("workspaceFolders")) {
                uris.add(folder.path("uri").asText());
            }
            if (uris.isEmpty() && params.path("rootUri").isTextual()) {
                uris.add(params.path("rootUri").asText());
            }
        }
        return uris;
    }

    /** The folders a {@code didChangeWorkspaceFolders} adds; the ones it removes are not acted on, because the engine's projects are shared with agents. */
    private static List<String> addedFolders(JsonNode params) {
        List<String> uris = new ArrayList<>();
        for (JsonNode folder : params.path("event").path("added")) {
            uris.add(folder.path("uri").asText());
        }
        return uris;
    }

    /**
     * Makes the engine hold the folders an editor has open: a folder inside a project the engine already holds is left as it is, any
     * other is added as a project through the gate's {@code project} tool, with progress shown while it loads when the editor takes
     * progress. A folder the engine cannot take (not a project of the language) is skipped, because an editor opens folders of every kind.
     *
     * <p>What is sent to the client: when the engine does not take a folder, or the add fails with an exception, the editor is sent one
     * {@code window/showMessage} of type Warning naming the folder and the cause, once per failed folder. A folder the engine already
     * holds, a non-file folder and a folder that loads are not reported.</p>
     */
    private void loadFolders(List<String> uris) {
        for (String uri : uris) {
            Path folder;
            try {
                folder = Path.of(URI.create(uri));
            } catch (RuntimeException e) {
                continue; // not a file folder
            }
            if (answers.holdsFolder(folder)) {
                continue;
            }
            String progress = beginProgress("Loading " + folder.getFileName());
            try {
                ToolResponse answer = tools.callTool("project", JSON.createObjectNode().put("action", "add").put("projectPath", folder.toString()), caller);
                if (!answer.isSuccess()) {
                    String cause = answer.getError() == null || answer.getError().getMessage() == null
                        ? "the engine gave no reason" : answer.getError().getMessage();
                    log.warn("The engine did not take the folder {}: {}", folder, cause);
                    warnFolderNotTaken(folder, cause);
                }
            } catch (ToolNotFoundException | RuntimeException e) {
                String cause = e.getMessage() != null ? e.getMessage() : e.getClass().getName();
                log.warn("The folder {} could not be added: {}", folder, cause, e);
                warnFolderNotTaken(folder, cause);
            } finally {
                endProgress(progress);
            }
        }
    }

    /**
     * Tells the editor that a folder the engine did not take is not loaded: one {@code window/showMessage} of type Warning (2) naming the
     * folder and the cause. Called once per failed folder by {@link #loadFolders}; nothing else sends this message.
     */
    private void warnFolderNotTaken(Path folder, String cause) {
        out.accept(JsonRpcMessage.notification("window/showMessage",
            JSON.valueToTree(Map.of("type", 2, "message", "Jawata did not load the folder " + folder + ": " + cause))));
    }

    /** Opens a progress report in an editor that takes progress and returns its token; null when the editor does not take progress. */
    private String beginProgress(String title) {
        if (!editorTakesProgress) {
            return null;
        }
        String token = "jawata-" + progressTokens.incrementAndGet();
        out.accept(JsonRpcMessage.request(token, "window/workDoneProgress/create", JSON.valueToTree(Map.of("token", token))));
        out.accept(JsonRpcMessage.notification("$/progress", JSON.valueToTree(Map.of("token", token, "value", Map.of("kind", "begin", "title", title)))));
        return token;
    }

    private void endProgress(String token) {
        if (token != null) {
            out.accept(JsonRpcMessage.notification("$/progress", JSON.valueToTree(Map.of("token", token, "value", Map.of("kind", "end")))));
        }
    }

    private Map<String, Object> initializeResult() {
        Map<String, Object> sync = new LinkedHashMap<>();
        sync.put("openClose", true);
        sync.put("change", 2); // incremental
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("textDocumentSync", sync);
        capabilities.put("workspace", Map.of(
            "workspaceFolders", Map.of("supported", true, "changeNotifications", true),
            "fileOperations", Map.of("willRename", Map.of("filters", answers.renameFileFilters()))));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("capabilities", capabilities);
        result.put("serverInfo", Map.of("name", "jawata"));
        return result;
    }

    // ---- problems --------------------------------------------------------------------------------------------------------------------

    /** Asks for the file's problems once the text has stayed as it is for the debounce time; a newer change replaces an earlier ask. */
    private void askForProblems(String uri) {
        ScheduledFuture<?> later = scheduler.schedule(() -> {
            try {
                publishProblemsOf(uri);
            } catch (Exception e) {
                log.warn("The problems of {} could not be published", uri, e);
            }
        }, debounceMillis, TimeUnit.MILLISECONDS);
        ScheduledFuture<?> earlier = pendingDiagnostics.put(uri, later);
        if (earlier != null) {
            earlier.cancel(false);
        }
    }

    private void cancelPending(String uri) {
        ScheduledFuture<?> earlier = pendingDiagnostics.remove(uri);
        if (earlier != null) {
            earlier.cancel(false);
        }
    }

    @SuppressWarnings("unchecked")
    private void publishProblemsOf(String uri) throws Exception {
        Optional<String> asked = answers.textOf(uri);
        if (asked.isEmpty()) {
            return; // closed since it was asked for
        }
        String text = asked.get();
        ToolResponse answer = tools.callTool("get_diagnostics", JSON.createObjectNode()
            .put("filePath", Path.of(URI.create(uri)).toString()).put("maxResults", MOST_PROBLEMS_PER_FILE), caller);
        if (!answer.isSuccess()) {
            log.debug("get_diagnostics refused {}: {}", uri, answer);
            return; // no answer is not a clean file: nothing is published, and the editor keeps what it has
        }
        Optional<String> now = answers.textOf(uri);
        if (now.isEmpty() || !text.equals(now.get())) {
            return; // the text moved on while the problems were found; the change that moved it asked again
        }
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ((Map<String, Object>) answer.getData()).get("diagnostics");
        publish(uri, answers.diagnostics(text, rows));
    }

    private void publish(String uri, List<Map<String, Object>> diagnostics) {
        out.accept(JsonRpcMessage.notification("textDocument/publishDiagnostics",
            JSON.valueToTree(Map.of("uri", uri, "diagnostics", diagnostics))));
    }
}
