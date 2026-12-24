package org.jawata.cpp;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jawata.mcp.lsp.LanguageAnswers;
import org.jawata.mcp.lsp.LspRequests;
import org.jawata.mcp.protocol.JsonRpcMessage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a M5 slice S6-1: the C++ face of the language-server conversation. It keeps the text of each open buffer, forwards the
 * document sync to the clangd session of the project that holds the file, and passes definition and declaration through to that
 * session. It never starts a clangd; a file outside every C++ project is ignored.
 */
final class CppLanguageAnswers implements LanguageAnswers {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration BOUND = Duration.ofSeconds(30);
    private static final List<String> GLOBS = List.of(
            "**/*.cpp", "**/*.hpp", "**/*.h", "**/CMakeLists.txt", "**/compile_commands.json");

    /** Sends one notification to the clangd session that holds the file. */
    interface Sender {
        void send(ClangdSession session, String method, JsonNode params);
    }

    private final CppWorkspace workspace;
    private final Sender sender;
    private final Map<String, String> buffers = new HashMap<>();
    private final Map<String, Integer> versions = new HashMap<>();

    CppLanguageAnswers(CppWorkspace workspace, Sender sender) {
        this.workspace = workspace;
        this.sender = sender;
    }

    @Override
    public void register(LspRequests requests, Consumer<JsonRpcMessage> out, Predicate<String> ignored) {
        requests.register("textDocument/definition", "definitionProvider", true,
                params -> forward("textDocument/definition", params));
        requests.register("textDocument/declaration", "declarationProvider", true,
                params -> forward("textDocument/declaration", params));
    }

    @Override
    public boolean holds(String uri) {
        return holding(uri).isPresent();
    }

    @Override
    public void open(String uri, String text) {
        Optional<ClangdSession> session = holding(uri);
        if (session.isEmpty()) {
            return;
        }
        buffers.put(uri, text);
        versions.put(uri, 1);
        ObjectNode document = JSON.createObjectNode();
        document.put("uri", uri);
        document.put("languageId", "cpp");
        document.put("version", 1);
        document.put("text", text);
        ObjectNode params = JSON.createObjectNode();
        params.set("textDocument", document);
        sender.send(session.get(), "textDocument/didOpen", params);
    }

    @Override
    public boolean change(String uri, JsonNode edits) {
        String text = buffers.get(uri);
        Optional<ClangdSession> session = holding(uri);
        if (text == null || session.isEmpty()) {
            return false;
        }
        for (JsonNode edit : edits) {
            text = applyEdit(text, edit);
        }
        buffers.put(uri, text);
        int version = versions.merge(uri, 1, Integer::sum);
        ObjectNode params = JSON.createObjectNode();
        ObjectNode document = params.putObject("textDocument");
        document.put("uri", uri);
        document.put("version", version);
        params.set("contentChanges", edits);
        sender.send(session.get(), "textDocument/didChange", params);
        return true;
    }

    @Override
    public boolean close(String uri) {
        Optional<ClangdSession> session = holding(uri);
        if (!buffers.containsKey(uri) || session.isEmpty()) {
            return false;
        }
        buffers.remove(uri);
        versions.remove(uri);
        ObjectNode params = JSON.createObjectNode();
        params.putObject("textDocument").put("uri", uri);
        sender.send(session.get(), "textDocument/didClose", params);
        return true;
    }

    @Override
    public Optional<String> textOf(String uri) {
        return Optional.ofNullable(buffers.get(uri));
    }

    @Override
    public List<Map<String, Object>> diagnostics(String text, List<Map<String, Object>> rows) {
        String[] lines = text.split("\n", -1);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            int line = ((Number) row.get("line")).intValue();
            int width = line < lines.length ? lines[line].length() : 0;
            Map<String, Object> start = Map.of("line", line, "character", 0);
            Map<String, Object> end = Map.of("line", line, "character", width);
            Map<String, Object> diagnostic = new LinkedHashMap<>();
            diagnostic.put("range", Map.of("start", start, "end", end));
            diagnostic.put("severity", severity(String.valueOf(row.get("severity"))));
            diagnostic.put("message", String.valueOf(row.get("message")));
            out.add(diagnostic);
        }
        return out;
    }

    @Override
    public boolean holdsFolder(Path folder) {
        Path abs = folder.toAbsolutePath().normalize();
        for (var project : workspace.projects()) {
            if (abs.startsWith(project.root())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public List<String> watchedGlobs() {
        return GLOBS;
    }

    @Override
    public List<Map<String, Object>> renameFileFilters() {
        return List.of();
    }

    /** The answer of a request, from the session of the project that holds the document; null when no session holds it. */
    private JsonNode forward(String method, JsonNode params) {
        String uri = params.path("textDocument").path("uri").asText("");
        return holding(uri).map(session -> session.request(method, params, BOUND)).orElse(null);
    }

    /** The live session of the project whose root holds the file, when a loaded project holds it. */
    private Optional<ClangdSession> holding(String uri) {
        Path file;
        try {
            file = Path.of(URI.create(uri));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        for (var project : workspace.projects()) {
            if (file.startsWith(project.root())) {
                return workspace.session(project.key()).filter(ClangdSession::alive);
            }
        }
        return Optional.empty();
    }

    /** One incremental edit applied to the text; an edit with no range replaces the whole text. */
    private static String applyEdit(String text, JsonNode edit) {
        String replacement = edit.path("text").asText("");
        JsonNode range = edit.path("range");
        if (!range.has("start") || !range.has("end")) {
            return replacement;
        }
        int start = offsetOf(text, range.path("start"));
        int end = offsetOf(text, range.path("end"));
        return text.substring(0, start) + replacement + text.substring(end);
    }

    /** The character offset in the text of a line and character position. */
    private static int offsetOf(String text, JsonNode position) {
        int line = position.path("line").asInt(0);
        int character = position.path("character").asInt(0);
        int offset = 0;
        for (int l = 0; l < line; l++) {
            int newline = text.indexOf('\n', offset);
            if (newline < 0) {
                return text.length();
            }
            offset = newline + 1;
        }
        return Math.min(text.length(), offset + character);
    }

    private static int severity(String name) {
        return switch (name) {
            case "error" -> 1;
            case "warning" -> 2;
            case "hint" -> 4;
            default -> 3;
        };
    }
}
