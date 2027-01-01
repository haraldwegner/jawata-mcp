package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a M9 slice A2: the replay clangd answers from the recorded real exchange, and the tests compare its answers
 * with the recording. No real clangd is started by this class.
 */
class ClangdReplayTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RECORDED = "/recorded/geometry-sample.exchange.jsonl";
    private static final String ROOT_MARK = "${ROOT}";
    private static final Duration BOUND = Duration.ofSeconds(5);

    private static String recordingText() {
        try (InputStream in = ClangdReplayTest.class.getResourceAsStream(RECORDED)) {
            assertNotNull(in, "the committed recording " + RECORDED + " is in the tests bundle");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + RECORDED + ": " + e.getMessage(), e);
        }
    }

    /** The recording's lines with the root substituted as the replay clangd substitutes it, parsed. */
    private static List<JsonNode> entriesFor(Path root) throws IOException {
        String text = rootText(root);
        return entriesForText(text);
    }

    private static List<JsonNode> entriesForText(String text) throws JsonProcessingException, JsonMappingException {
        List<JsonNode> entries = new ArrayList<>();
        for (String line : recordingText().split("\n")) {
            if (!line.isBlank()) {
                entries.add(withRoot(JSON.readTree(line), text));
            }
        }
        return entries;
    }

    /**
     * The root as the replay clangd puts it in place of the mark: the session's rootUri without file:// and without
     * the trailing slash. On Linux and macOS that is the path itself; on Windows it is /C:/Users/... with forward
     * slashes, which a plain toString (C:\Users\...) is not.
     */
    private static String rootText(Path root) {
        return root.toUri().toString().substring("file://".length()).replaceAll("/+$", "");
    }

    /** The tree with the root put into every string value in place of the mark; the JSON writer escapes it. */
    private static JsonNode withRoot(JsonNode node, String root) {
        if (node.isTextual()) {
            return JSON.getNodeFactory().textNode(node.asText().replace(ROOT_MARK, root));
        }
        if (node.isObject()) {
            ObjectNode out = JSON.createObjectNode();
            node.fields().forEachRemaining(e -> out.set(e.getKey(), withRoot(e.getValue(), root)));
            return out;
        }
        if (node.isArray()) {
            var out = JSON.createArrayNode();
            for (JsonNode child : node) {
                out.add(withRoot(child, root));
            }
            return out;
        }
        return node;
    }

    /** Every string value in the tree, in order. */
    private static List<String> stringValues(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node.isTextual()) {
            out.add(node.asText());
        }
        for (JsonNode child : node) {
            out.addAll(stringValues(child));
        }
        return out;
    }

    @Test
    void aRootWithBackslashesKeepsItsTextInTheStringValues() throws IOException {
        String root = "/tmp/a\\Users\\b";
        List<JsonNode> entries = entriesForText(root);
        boolean seen = false;
        for (JsonNode entry : entries) {
            for (String text : stringValues(entry)) {
                assertTrue(!text.contains(ROOT_MARK), "no ${ROOT} is left in: " + text);
                seen |= text.contains(root);
            }
        }
        assertTrue(seen, "a string value holds the root text " + root);
    }

    private static JsonNode requestOf(List<JsonNode> entries, String method) {
        for (JsonNode entry : entries) {
            JsonNode message = entry.path("msg");
            if ("c2s".equals(entry.path("dir").asText()) && method.equals(message.path("method").asText())) {
                return message;
            }
        }
        throw new AssertionError("no recorded request " + method);
    }

    private static JsonNode recordedParams(List<JsonNode> entries, String method) {
        return requestOf(entries, method).get("params");
    }

    private static JsonNode recordedResult(List<JsonNode> entries, String method) {
        long id = requestOf(entries, method).path("id").asLong(-1);
        for (JsonNode entry : entries) {
            JsonNode message = entry.path("msg");
            if ("s2c".equals(entry.path("dir").asText()) && message.has("result")
                && message.path("id").asLong(-1) == id) {
                return message.get("result");
            }
        }
        throw new AssertionError("no recorded answer to " + method);
    }

    /** A session over the replay clangd, with the recording of the sample and a temp root; closed by close(). */
    private static final class Fixture implements AutoCloseable {
        final ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        final Path root;
        final List<JsonNode> entries;
        final ClangdSession session;

        Fixture() throws IOException {
            root = Files.createTempDirectory("jawata-replayroot-").toRealPath();
            entries = entriesFor(root);
            ClangdInstall install = ClangdInstall.find(replay.pathValue()).install();
            assertNotNull(install, "the replay yields a clangd");
            session = ClangdSession.start(install, root, root);
        }

        @Override
        public void close() {
            session.close();
            replay.close();
            try {
                Files.deleteIfExists(root);
            } catch (IOException e) {
                throw new IllegalStateException("cannot remove " + root + ": " + e.getMessage(), e);
            }
        }
    }

    @Test
    void theReplayReportsItselfAsClangdOfMajorTwentyThree() {
        ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        try {
            ClangdInstall install = ClangdInstall.find(replay.pathValue()).install();
            assertNotNull(install, "the replay yields a clangd");
            assertEquals(23, install.major());
        } finally {
            replay.close();
        }
    }

    @Test
    void workspaceSymbolAnswersExactlyTheRecordedResult() throws Exception {
        try (Fixture f = new Fixture()) {
            JsonNode result = f.session.request("workspace/symbol",
                recordedParams(f.entries, "workspace/symbol"), BOUND);
            assertEquals(recordedResult(f.entries, "workspace/symbol"), result);
        }
    }

    @Test
    void definitionReferencesAndImplementationAnswerTheirRecordedResults() throws Exception {
        try (Fixture f = new Fixture()) {
            for (String method : List.of("textDocument/definition", "textDocument/implementation")) {
                JsonNode result = f.session.request(method, recordedParams(f.entries, method), BOUND);
                assertEquals(recordedResult(f.entries, method), result, method);
            }
            JsonNode references = f.session.request("textDocument/references",
                recordedParams(f.entries, "textDocument/references"), BOUND);
            assertEquals(recordedResult(f.entries, "textDocument/references"), references);
            String reportUri = "file://" + rootText(f.root) + "/src/report.cpp";
            Set<Integer> lines = new HashSet<>();
            for (JsonNode location : references) {
                if (reportUri.equals(location.path("uri").asText())) {
                    lines.add(location.path("range").path("start").path("line").asInt(-1));
                }
            }
            assertEquals(Set.of(5, 6), lines);
        }
    }

    @Test
    void anUnrecordedRequestFailsWithTheUnrecordedSentence() throws Exception {
        try (Fixture f = new Fixture()) {
            ObjectNode query = JSON.createObjectNode();
            query.put("query", "zzz");
            ClangdSession.Failure failure = assertThrows(ClangdSession.Failure.class,
                () -> f.session.request("workspace/symbol", query, BOUND));
            assertTrue(failure.getMessage().contains("unrecorded request: workspace/symbol"), failure.getMessage());
        }
    }
}
