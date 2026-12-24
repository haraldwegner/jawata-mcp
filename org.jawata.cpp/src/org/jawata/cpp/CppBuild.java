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
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Checks units by asking clangd for their diagnostics: opens each, collects its own version's answer, closes it. */
final class CppBuild {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PUBLISH = "textDocument/publishDiagnostics";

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
    private final Map<String, JsonNode> answers = new HashMap<>();
    private int nextVersion = 2;
    private List<Path> lastCompiled = List.of();

    CppBuild(ClangdSession session, IncludeGraph graph, Duration answerBound) {
        this(session, graph, answerBound, null);
    }

    CppBuild(ClangdSession session, IncludeGraph graph, Duration answerBound, Path root) {
        this.session = session;
        this.graph = graph;
        this.answerBound = answerBound;
        this.root = root;
        session.addNotificationListener(this::onNotification);
    }

    Result check(List<Path> units) {
        lastCompiled = List.copyOf(units);
        Map<Path, List<Problem>> found = new HashMap<>();
        for (int start = 0; start < units.size(); start += batchSize) {
            List<Path> batch = units.subList(start, Math.min(units.size(), start + batchSize));
            List<Path> opened = new ArrayList<>();
            Map<Path, Integer> versions = new HashMap<>();
            for (Path unit : batch) {
                String text;
                try {
                    text = Files.readString(unit);
                } catch (IOException e) {
                    found.put(unit, List.of(new Problem(unit, 1, 0, 0,
                        "Cannot read " + absolute(unit) + ": " + e.getMessage() + ".")));
                    continue;
                }
                ObjectNode closeFirst = MAPPER.createObjectNode();
                closeFirst.set("textDocument", textDocumentOf(uri(unit)));
                session.notify("textDocument/didClose", closeFirst);
                int version = nextVersion++;
                ObjectNode textDocument = MAPPER.createObjectNode();
                textDocument.put("uri", uri(unit));
                textDocument.put("languageId", "cpp");
                textDocument.put("version", version);
                textDocument.put("text", text);
                ObjectNode params = MAPPER.createObjectNode();
                params.set("textDocument", textDocument);
                session.notify("textDocument/didOpen", params);
                opened.add(unit);
                versions.put(unit, version);
            }
            for (Path unit : opened) {
                JsonNode diagnostics = awaitDiagnostics(key(uri(unit), versions.get(unit)));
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
                ObjectNode closeParams = MAPPER.createObjectNode();
                closeParams.set("textDocument", textDocumentOf(uri(unit)));
                session.notify("textDocument/didClose", closeParams);
            }
        }
        Map<Path, List<Problem>> problems = new LinkedHashMap<>();
        for (Path unit : units) {
            problems.put(unit, found.get(unit));
        }
        return new Result(problems);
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
            ObjectNode textDocument = MAPPER.createObjectNode();
            textDocument.put("uri", uri(header));
            textDocument.put("languageId", "cpp");
            textDocument.put("version", nextVersion++);
            textDocument.put("text", text);
            ObjectNode openParams = MAPPER.createObjectNode();
            openParams.set("textDocument", textDocument);
            session.notify("textDocument/didOpen", openParams);
            List<Path> includes = null;
            try {
                ObjectNode linkParams = MAPPER.createObjectNode();
                linkParams.set("textDocument", textDocumentOf(uri(header)));
                includes = IncludeGraph.directIncludes(session.request("textDocument/documentLink", linkParams, answerBound));
                graph.record(header, includes);
            } catch (ClangdSession.Failure e) {
                includes = null;
            }
            ObjectNode closeParams = MAPPER.createObjectNode();
            closeParams.set("textDocument", textDocumentOf(uri(header)));
            session.notify("textDocument/didClose", closeParams);
            if (includes != null) {
                open.addAll(includes);
            }
        }
    }

    List<Path> lastCompiled() {
        return lastCompiled;
    }

    /** Keeps the first publish carrying a version, so the wait for that version gets its own answer. */
    private synchronized void onNotification(JsonNode message) {
        if (!PUBLISH.equals(message.path("method").asText())) {
            return;
        }
        JsonNode params = message.get("params");
        if (params == null || !params.path("version").isInt()) {
            return;
        }
        answers.putIfAbsent(key(params.path("uri").asText(), params.get("version").asInt()), params);
        notifyAll();
    }

    /** Waits at most the answer bound for the publish of one version; null when none came in time. */
    private synchronized JsonNode awaitDiagnostics(String key) {
        long deadline = System.nanoTime() + answerBound.toNanos();
        while (!answers.containsKey(key)) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return null;
            }
            try {
                wait(Math.max(1, TimeUnit.NANOSECONDS.toMillis(left)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return answers.remove(key);
    }

    private static List<Problem> problemsOf(Path unit, JsonNode publish) {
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

    private static String key(String uri, int version) {
        return uri + "#" + version;
    }

    private static String uri(Path unit) {
        return absolute(unit).toUri().toString();
    }

    private static Path absolute(Path unit) {
        return unit.toAbsolutePath().normalize();
    }
}
