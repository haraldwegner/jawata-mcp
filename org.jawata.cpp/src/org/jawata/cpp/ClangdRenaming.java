package org.jawata.cpp;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.jawata.spi.host.PlainTextChange;
import org.jawata.spi.lang.RenameRefused;
import org.jawata.spi.lang.Renaming;
import org.jawata.spi.lang.SymbolAddress;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The C++ rename: clangd prepares the rename of the symbol at a position and answers the edits it needs, which become one change
 * per file through the plain text change of the spi. Nothing is written until the change is performed.
 */
class ClangdRenaming implements Renaming {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration BOUND = Duration.ofSeconds(60);
    private static final Duration INDEX_BOUND = Duration.ofSeconds(180);

    private final CppWorkspace workspace;

    ClangdRenaming(CppWorkspace workspace) {
        this.workspace = workspace;
    }

    /** Prepares the rename of the symbol at a position; a name or a position clangd refuses is thrown with clangd's own sentence. */
    @Override
    public Renaming.Prepared rename(SymbolAddress at, String newName) {
        if (!(at instanceof SymbolAddress.At position) || position.filePath() == null || position.line() < 0 || position.column() < 0) {
            throw new RenameRefused("A C++ rename needs a position: filePath, line and column.");
        }
        Path file = Path.of(position.filePath()).toAbsolutePath().normalize();
        ClangdSession session = sessionHolding(file)
            .orElseThrow(() -> new RenameRefused("No C++ project holds " + file + "."));
        awaitIndexed(session);
        String where = file + ":" + position.line() + ":" + position.column();
        String oldName = identifierAt(file, position.line(), position.column());
        if (oldName == null) {
            throw new RenameRefused("clangd cannot rename the symbol at " + where + ".");
        }
        String uri = file.toUri().toString();
        ObjectNode open = MAPPER.createObjectNode();
        ObjectNode document = open.putObject("textDocument");
        document.put("uri", uri);
        document.put("languageId", "cpp");
        document.put("version", 1);
        document.put("text", readFile(file));
        session.notify("textDocument/didOpen", open);
        try {
            JsonNode prepared;
            try {
                prepared = session.request("textDocument/prepareRename", positionParams(uri, position.line(), position.column()), BOUND);
            } catch (ClangdSession.Failure failure) {
                throw new RenameRefused(clangdSentence(failure));
            }
            if (prepared.isNull()) {
                throw new RenameRefused("clangd cannot rename the symbol at " + where + ".");
            }
            ObjectNode renameParams = positionParams(uri, position.line(), position.column());
            renameParams.put("newName", newName);
            JsonNode edit;
            try {
                edit = session.request("textDocument/rename", renameParams, BOUND);
            } catch (ClangdSession.Failure failure) {
                throw new RenameRefused(clangdSentence(failure));
            }
            return answer(edit, oldName, newName);
        } finally {
            ObjectNode close = MAPPER.createObjectNode();
            close.putObject("textDocument").put("uri", uri);
            session.notify("textDocument/didClose", close);
        }
    }

    /**
     * Waits for the index to be READY. A clangd that never sends index progress (NOT_SEEN after the bound) goes on; one still
     * INDEXING refuses. Waiting only for "not indexing" let a rename run before clangd's background index had begun.
     */
    private static void awaitIndexed(ClangdSession session) {
        try {
            session.awaitProgress(p -> p.phase() == ClangdSession.IndexProgress.Phase.READY, INDEX_BOUND);
        } catch (ClangdSession.Failure timeout) {
            if (session.indexProgress().indexing()) {
                throw new RenameRefused("C++ project is indexing; ask again when it is done.");
            }
        }
    }

    /** The session of the project whose root holds the file, when a loaded project holds it. */
    private Optional<ClangdSession> sessionHolding(Path file) {
        for (var project : workspace.projects()) {
            if (file.startsWith(project.root())) {
                return workspace.session(project.key());
            }
        }
        return Optional.empty();
    }

    /** The edits of clangd's WorkspaceEdit, one plain text change per file in sorted order, with the summary. */
    private static Renaming.Prepared answer(JsonNode edit, String oldName, String newName) {
        Map<Path, List<JsonNode>> byFile = new TreeMap<>();
        Iterator<Map.Entry<String, JsonNode>> entries = edit.path("changes").fields();
        while (entries.hasNext()) {
            Map.Entry<String, JsonNode> entry = entries.next();
            List<JsonNode> list = byFile.computeIfAbsent(pathOf(entry.getKey()), k -> new ArrayList<>());
            entry.getValue().forEach(list::add);
        }
        for (JsonNode document : edit.path("documentChanges")) {
            if (!document.has("textDocument")) {
                continue;
            }
            List<JsonNode> list = byFile.computeIfAbsent(pathOf(document.path("textDocument").path("uri").asText()), k -> new ArrayList<>());
            document.path("edits").forEach(list::add);
        }
        List<Change> perFile = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        for (Map.Entry<Path, List<JsonNode>> entry : byFile.entrySet()) {
            perFile.add(new PlainTextChange(entry.getKey(), applyEdits(readFile(entry.getKey()), entry.getValue())));
            files.add(entry.getKey());
        }
        String summary = "rename " + oldName + " to " + newName + " in " + files.size() + " files";
        return new Renaming.Prepared(new CompositeChange(summary, perFile.toArray(new Change[0])), files, summary);
    }

    /** Applies the text edits from the last to the first, so that each offset is still right when it is used. */
    private static String applyEdits(String text, List<JsonNode> edits) {
        List<JsonNode> last = new ArrayList<>(edits);
        last.sort((a, b) -> comparePosition(b.path("range").path("start"), a.path("range").path("start")));
        String result = text;
        for (JsonNode edit : last) {
            int start = offsetOf(result, edit.path("range").path("start"));
            int end = offsetOf(result, edit.path("range").path("end"));
            result = result.substring(0, start) + edit.path("newText").asText() + result.substring(end);
        }
        return result;
    }

    /** The offset of an LSP position: a 0-based line, then a UTF-16 character offset within the line. */
    private static int offsetOf(String text, JsonNode position) {
        int line = position.path("line").asInt();
        int character = position.path("character").asInt();
        int at = 0;
        for (int i = 0; i < line; i++) {
            int newline = text.indexOf('\n', at);
            at = newline < 0 ? text.length() : newline + 1;
        }
        return Math.min(text.length(), at + character);
    }

    private static int comparePosition(JsonNode a, JsonNode b) {
        int byLine = Integer.compare(a.path("line").asInt(), b.path("line").asInt());
        return byLine != 0 ? byLine : Integer.compare(a.path("character").asInt(), b.path("character").asInt());
    }

    private static ObjectNode positionParams(String uri, int line, int column) {
        ObjectNode params = MAPPER.createObjectNode();
        params.putObject("textDocument").put("uri", uri);
        ObjectNode position = params.putObject("position");
        position.put("line", line);
        position.put("character", column);
        return params;
    }

    /** The text of clangd's own refusal: the message of the failure without the request it answers. */
    private static String clangdSentence(ClangdSession.Failure failure) {
        String message = failure.getMessage();
        String marker = "with an error: ";
        int at = message.indexOf(marker);
        return at < 0 ? message : message.substring(at + marker.length());
    }

    /** The identifier at a 0-based position of a file, or null when it cannot be read there. */
    private static String identifierAt(Path file, int line, int column) {
        String[] lines = readFile(file).split("\n", -1);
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

    private static Path pathOf(String uri) {
        return Path.of(URI.create(uri)).toAbsolutePath().normalize();
    }

    private static String readFile(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException | RuntimeException e) {
            throw new RenameRefused("cannot read " + file + ": " + e.getMessage());
        }
    }
}
