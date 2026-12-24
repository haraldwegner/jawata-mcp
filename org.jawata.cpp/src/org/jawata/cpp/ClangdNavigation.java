package org.jawata.cpp;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.NavigationRefused;
import org.jawata.spi.lang.ReferenceScope;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolRef;
import org.jawata.spi.lang.SymbolRefs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The C++ answers of search and definition, from the clangd sessions the workspace holds: clangd's workspace/symbol answer
 * turned into symbol hits, with the pattern, kind and window of the query applied here. Sprint 35a M9 slice B.
 */
final class ClangdNavigation implements SymbolNavigation {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration BOUND = Duration.ofSeconds(30);

    private final CppWorkspace workspace;

    ClangdNavigation(CppWorkspace workspace) {
        this.workspace = workspace;
    }

    @Override
    public String language() {
        return CppProvider.LANGUAGE;
    }

    @Override
    public List<SymbolHit> search(SymbolQuery query) {
        String pattern = query.pattern() == null ? "" : query.pattern();
        String wire = pattern.replace("*", "").replace("?", "");
        List<ClangdSession> selected = workspace.sessions(query.projectKey());
        refuseWhileIndexing(selected);
        List<SymbolHit> hits = new ArrayList<>();
        for (ClangdSession session : selected) {
            ObjectNode params = MAPPER.createObjectNode();
            params.put("query", wire);
            JsonNode answer = session.request("workspace/symbol", params, BOUND);
            for (JsonNode entry : answer) {
                SymbolHit hit = hitOf(entry);
                if (matches(hit.name(), pattern) && (query.kind() == null || query.kind().equalsIgnoreCase(hit.kind()))) {
                    hits.add(hit);
                }
            }
        }
        int window = Math.max(0, Math.min(query.window(), hits.size()));
        return new ArrayList<>(hits.subList(0, window));
    }

    @Override
    public Optional<SymbolHit> definition(String address, String projectKey) {
        int at = address.lastIndexOf("::");
        String query = at < 0 ? address : address.substring(at + 2);
        return search(new SymbolQuery(query, null, Integer.MAX_VALUE, projectKey)).stream()
            .filter(hit -> address.equals(hit.qualifiedName()))
            .findFirst();
    }

    @Override
    public Set<ReferenceKind> referenceKinds() {
        return EnumSet.of(ReferenceKind.REFERENCES, ReferenceKind.IMPLEMENTATIONS);
    }

    @Override
    public SymbolRefs references(ReferenceKind kind, SymbolAddress at, ReferenceScope scope) {
        if (kind == ReferenceKind.METHOD_REFERENCES) {
            throw new NavigationRefused("NOT_APPLICABLE",
                "method_references is not a C++ question; C++ answers references and implementations.",
                "Use find_references with kind references or implementations.", null, null);
        }
        String projectKey = scope == null ? null : scope.projectKey();
        List<ClangdSession> sessions = workspace.sessions(projectKey);
        if (sessions.isEmpty()) {
            throw new NavigationRefused("PROJECT_NOT_LOADED", "No C++ project is loaded.", "Add one with project(action=add).", null, null);
        }
        refuseWhileIndexing(sessions);
        Place place = at instanceof SymbolAddress.Named named ? placeOfName(named.name(), sessions) : placeOfPosition(at, sessions);
        String uri = place.file().toUri().toString();
        String text = readText(place.file());
        if (text != null) {
            ObjectNode open = MAPPER.createObjectNode();
            ObjectNode document = open.putObject("textDocument");
            document.put("uri", uri);
            document.put("languageId", "cpp");
            document.put("version", 1);
            document.put("text", text);
            place.session().notify("textDocument/didOpen", open);
        }
        String method = kind == ReferenceKind.REFERENCES ? "textDocument/references" : "textDocument/implementation";
        ObjectNode params = MAPPER.createObjectNode();
        params.putObject("textDocument").put("uri", uri);
        ObjectNode position = params.putObject("position");
        position.put("line", place.line());
        position.put("character", place.column());
        if (kind == ReferenceKind.REFERENCES) {
            params.putObject("context").put("includeDeclaration", true);
        }
        JsonNode answer;
        try {
            answer = place.session().request(method, params, BOUND);
        } finally {
            if (text != null) {
                ObjectNode close = MAPPER.createObjectNode();
                close.putObject("textDocument").put("uri", uri);
                place.session().notify("textDocument/didClose", close);
            }
        }
        Map<Path, String[]> lines = new HashMap<>();
        List<SymbolRef> rows = new ArrayList<>();
        for (JsonNode location : answer) {
            Path file = Path.of(URI.create(location.path("uri").asText()));
            JsonNode start = location.path("range").path("start");
            JsonNode end = location.path("range").path("end");
            if (kind == ReferenceKind.REFERENCES) {
                String context = lineText(lines, file, start.path("line").asInt());
                rows.add(new SymbolRef(file.toString(), start.path("line").asInt(), start.path("character").asInt(),
                    end.path("line").asInt(), end.path("character").asInt(), context, "reference", Boolean.TRUE,
                    null, null, null, null, null, null, null, null));
            } else {
                rows.add(new SymbolRef(file.toString(), start.path("line").asInt(), start.path("character").asInt(),
                    null, null, null, null, null, null, null, null, null, place.token(), place.token(), null, "Method"));
            }
        }
        int total = rows.size();
        Integer max = scope == null ? null : scope.maxResults();
        boolean truncated = max != null && max < total;
        if (truncated) {
            rows = new ArrayList<>(rows.subList(0, Math.max(0, max)));
        }
        String symbol = at instanceof SymbolAddress.Named named ? named.name()
            : ((SymbolAddress.At) at).filePath() + ":" + place.line() + ":" + place.column();
        SymbolHit hit = place.hit();
        SymbolRefs.Subject subject = new SymbolRefs.Subject(symbol, hit == null ? null : hit.kind(),
            hit == null ? null : hit.containingType(), null, null,
            kind == ReferenceKind.IMPLEMENTATIONS ? place.token() : null, hit == null ? null : hit.containingType(), List.of());
        return new SymbolRefs(rows, total, truncated, subject);
    }

    /** Where a Named address is: the first hit of the sessions whose qualified name is the address. */
    private Place placeOfName(String name, List<ClangdSession> sessions) {
        int at = name.lastIndexOf("::");
        String query = at < 0 ? name : name.substring(at + 2);
        for (ClangdSession session : sessions) {
            ObjectNode params = MAPPER.createObjectNode();
            params.put("query", query);
            for (JsonNode entry : session.request("workspace/symbol", params, BOUND)) {
                SymbolHit hit = hitOf(entry);
                if (name.equals(hit.qualifiedName())) {
                    return new Place(session, Path.of(hit.filePath()), hit.line(), hit.column(), hit, query);
                }
            }
        }
        throw new NavigationRefused("SYMBOL_NOT_FOUND", "No C++ symbol named " + name + " was found.",
            "Search for it with search_symbols first.", null, null);
    }

    /** Where a position address is: its file, the session of the project holding the file, and the identifier at it. */
    private Place placeOfPosition(SymbolAddress at, List<ClangdSession> sessions) {
        if (!(at instanceof SymbolAddress.At position) || position.filePath() == null || position.line() < 0 || position.column() < 0) {
            throw new NavigationRefused("INVALID_PARAMETER", "A C++ position needs filePath, line and column.", null, null, null);
        }
        Path file = Path.of(position.filePath());
        ClangdSession session = sessions.get(0);
        for (LoadedWorkspace.ProjectInfo project : workspace.projects()) {
            if (file.startsWith(project.root())) {
                session = workspace.session(project.key()).orElse(session);
                break;
            }
        }
        return new Place(session, file, position.line(), position.column(), null, identifierAt(file, position.line(), position.column()));
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The text of one line of a file, trimmed, or null when the file cannot be read. */
    private static String lineText(Map<Path, String[]> cache, Path file, int line) {
        String[] lines = cache.computeIfAbsent(file, f -> {
            String text = readText(f);
            return text == null ? null : text.split("\n", -1);
        });
        if (lines == null || line < 0 || line >= lines.length) {
            return null;
        }
        return lines[line].trim();
    }

    /** The identifier at a 0-based position of a file, or null when it cannot be read there. */
    private static String identifierAt(Path file, int line, int column) {
        String text = readText(file);
        if (text == null) {
            return null;
        }
        String[] lines = text.split("\n", -1);
        if (line >= lines.length || column > lines[line].length()) {
            return null;
        }
        String s = lines[line];
        int end = column;
        while (end < s.length() && (Character.isLetterOrDigit(s.charAt(end)) || s.charAt(end) == '_')) {
            end++;
        }
        return end == column ? null : s.substring(column, end);
    }

    /** The place a references request is sent to: the session, the file, the 0-based position and the name token. */
    private record Place(ClangdSession session, Path file, int line, int column, SymbolHit hit, String token) {
    }

    /** Refuses with PROJECT_LOADING while any of the sessions is still indexing, before any request is sent to it. */
    private static void refuseWhileIndexing(List<ClangdSession> sessions) {
        for (ClangdSession session : sessions) {
            ClangdSession.IndexProgress progress = session.indexProgress();
            if (progress.indexing()) {
                String message = progress.total() >= 0
                    ? "C++ project is indexing, " + progress.done() + " of " + progress.total() + " files; ask again when it is done."
                    : "C++ project is indexing; ask again when it is done.";
                throw new NavigationRefused("PROJECT_LOADING", message, "Call health_check to monitor loading status.", null, null);
            }
        }
    }

    /** One clangd SymbolInformation turned into a symbol hit, with its 0-based position. */
    private static SymbolHit hitOf(JsonNode entry) {
        String name = entry.path("name").asText();
        String container = entry.path("containerName").asText("");
        String kind = kindWord(entry.path("kind").asInt(-1));
        JsonNode start = entry.path("location").path("range").path("start");
        String filePath = Path.of(URI.create(entry.path("location").path("uri").asText())).toString();
        boolean member = "Method".equals(kind) || "Field".equals(kind);
        String containing = member && !container.isEmpty() ? container : null;
        String qualified = container.isEmpty() ? name : container + "::" + name;
        return new SymbolHit(name, kind, filePath, Boolean.FALSE, start.path("line").asInt(), start.path("character").asInt(),
            qualified, null, null, null, containing, containing);
    }

    /** The kind word of an LSP SymbolKind number. */
    private static String kindWord(int kind) {
        switch (kind) {
            case 5:
            case 23:
                return "Class";
            case 6:
            case 9:
            case 12:
                return "Method";
            case 8:
                return "Field";
            case 10:
                return "Enum";
            case 3:
                return "Namespace";
            default:
                return "Other";
        }
    }

    /** Whether a name matches the pattern: a glob as a whole when it has a star or a question mark, else a substring. */
    private static boolean matches(String name, String pattern) {
        if (name == null) {
            return false;
        }
        if (pattern.contains("*") || pattern.contains("?")) {
            StringBuilder regex = new StringBuilder();
            for (char c : pattern.toCharArray()) {
                if (c == '*') {
                    regex.append(".*");
                } else if (c == '?') {
                    regex.append('.');
                } else {
                    regex.append(Pattern.quote(String.valueOf(c)));
                }
            }
            return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(name).matches();
        }
        return name.toLowerCase(Locale.ROOT).contains(pattern.toLowerCase(Locale.ROOT));
    }
}
