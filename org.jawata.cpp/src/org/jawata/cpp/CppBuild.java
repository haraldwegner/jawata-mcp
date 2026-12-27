package org.jawata.cpp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Checks units by asking clangd for their diagnostics: opens each, collects its own version's answer, closes it. */
final class CppBuild {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** One diagnostic of a unit; severity is clangd's own number, line and column zero-based. */
    record Problem(Path file, int severity, int line, int column, String message) {
    }

    /** The problems of each unit, keyed in the order asked. */
    record Result(Map<Path, List<Problem>> problems) {
    }

    private final ClangdSession session;
    private final IncludeGraph graph;
    private final Duration answerBound;
    private final Path root;
    private final int batchSize = Math.min(Runtime.getRuntime().availableProcessors(), 8);
    private List<Path> lastCompiled = List.of();

    CppBuild(ClangdSession session, IncludeGraph graph, Duration answerBound) {
        this(session, graph, answerBound, null);
    }

    CppBuild(ClangdSession session, IncludeGraph graph, Duration answerBound, Path root) {
        this.session = session;
        this.graph = graph;
        this.answerBound = answerBound;
        this.root = root;
    }

    /**
     * Checks the units in batches: each batch is opened together through the session's withDocuments, each unit is
     * asked for its diagnostics and its includes, and the batch's documents are closed in one finally, also when a step
     * throws. A unit the editor holds is checked at the held version and left open. A unit whose text cannot be read
     * is answered by one problem saying so.
     *
     * @param units the units to check, in the order to answer
     * @return the problems of each unit, keyed in the order asked
     */
    Result check(List<Path> units) {
        lastCompiled = List.copyOf(units);
        Map<Path, List<Problem>> found = new HashMap<>();
        for (int start = 0; start < units.size(); start += batchSize) {
            List<Path> batch = units.subList(start, Math.min(units.size(), start + batchSize));
            Map<Path, String> texts = new LinkedHashMap<>();
            for (Path unit : batch) {
                try {
                    texts.put(unit, Files.readString(unit));
                } catch (IOException e) {
                    found.put(unit, List.of(new Problem(unit, 1, 0, 0,
                        "Cannot read " + absolute(unit) + ": " + e.getMessage() + ".")));
                }
            }
            session.withDocuments(texts, opened -> {
                checkOpened(opened, found);
                return null;
            });
        }
        Map<Path, List<Problem>> problems = new LinkedHashMap<>();
        for (Path unit : units) {
            problems.put(unit, found.get(unit));
        }
        return new Result(problems);
    }

    /**
     * Asks clangd for the diagnostics of each opened unit at the version it was given, then for its includes, and
     * records the unit's problems; a unit whose diagnostics do not come in time gets one problem saying so, and a unit
     * whose documentLink fails keeps its diagnostics and gets one warning. The documents are closed by the caller.
     *
     * @param opened the units of one batch with their held documents
     * @param found where each unit's problems are put
     */
    private void checkOpened(Map<Path, ClangdSession.Held> opened, Map<Path, List<Problem>> found) {
        for (Map.Entry<Path, ClangdSession.Held> entry : opened.entrySet()) {
            Path unit = entry.getKey();
            JsonNode diagnostics = session.diagnosticsOf(entry.getValue(), answerBound);
            if (diagnostics == null) {
                found.put(unit, List.of(new Problem(unit, 1, 0, 0, "clangd gave no answer for " + absolute(unit)
                    + " within " + answerBound.toSeconds() + " s.")));
            } else {
                List<Problem> own = new ArrayList<>(problemsOf(unit, diagnostics));
                try {
                    ObjectNode linkParams = MAPPER.createObjectNode();
                    linkParams.set("textDocument", textDocumentOf(uri(unit)));
                    JsonNode links = session.request("textDocument/documentLink", linkParams, answerBound);
                    List<Path> includes = IncludeGraph.directIncludes(links);
                    graph.record(unit, includes);
                    walkHeaders(includes);
                } catch (ClangdSession.Failure e) {
                    own.add(new Problem(unit, 2, 0, 0, "documentLink gave no answer for " + absolute(unit)
                        + ": " + e.getMessage() + "."));
                }
                found.put(unit, own);
            }
        }
    }

    /** Records the edges of the headers a unit includes, breadth first, for the headers under the root only; a header that gives no answer is left out. */
    private void walkHeaders(List<Path> direct) {
        if (root == null) {
            return;
        }
        Path base = absolute(root);
        Set<Path> visited = new HashSet<>();
        ArrayDeque<Path> open = new ArrayDeque<>(direct);
        while (!open.isEmpty()) {
            Path header = open.poll();
            if (!header.startsWith(base) || !visited.add(header) || graph.knows(header) || !Files.isRegularFile(header)) {
                continue;
            }
            String text;
            try {
                text = Files.readString(header);
            } catch (IOException e) {
                continue;
            }
            List<Path> includes = session.withDocument(header, text, held -> {
                try {
                    ObjectNode linkParams = MAPPER.createObjectNode();
                    linkParams.set("textDocument", textDocumentOf(uri(header)));
                    List<Path> reached = IncludeGraph.directIncludes(session.request("textDocument/documentLink", linkParams, answerBound));
                    graph.record(header, reached);
                    return reached;
                } catch (ClangdSession.Failure e) {
                    return null;
                }
            });
            if (includes != null) {
                open.addAll(includes);
            }
        }
    }

    List<Path> lastCompiled() {
        return lastCompiled;
    }

    /**
     * Turns one publish of clangd's diagnostics for a file into the problems of that file, one per diagnostic, in the
     * order clangd gave them; a publish with no diagnostics array gives none.
     *
     * @param unit the file the publish is for
     * @param publish the params of clangd's publishDiagnostics for that file
     * @return the problems of the file, each with its severity, 0-based line and column, and message
     */
    static List<Problem> problemsOf(Path unit, JsonNode publish) {
        List<Problem> problems = new ArrayList<>();
        JsonNode diagnostics = publish.get("diagnostics");
        if (diagnostics == null || !diagnostics.isArray()) {
            return problems;
        }
        for (JsonNode d : diagnostics) {
            JsonNode start = d.path("range").path("start");
            problems.add(new Problem(unit, d.path("severity").asInt(1), start.path("line").asInt(),
                start.path("character").asInt(), d.path("message").asText()));
        }
        return problems;
    }

    private static ObjectNode textDocumentOf(String uri) {
        ObjectNode textDocument = MAPPER.createObjectNode();
        textDocument.put("uri", uri);
        return textDocument;
    }

    private static String uri(Path unit) {
        return absolute(unit).toUri().toString();
    }

    private static Path absolute(Path unit) {
        return unit.toAbsolutePath().normalize();
    }
}
