package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a M9 slice A1: records the real clangd's exchange for the geometry sample (the four requests of the plan
 * check: workspace/symbol, definition, references, implementation), and checks the committed recording without clangd.
 */
class ClangdRecordingCaptureTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RECORDED = "/recorded/geometry-sample.exchange.jsonl";
    private static final String ROOT_MARK = "${ROOT}";
    private static final String REAL_ROOT_PREFIX = "/tmp/jawata-cppsample-";
    private static final Duration BOUND = Duration.ofSeconds(60);
    private static final Set<String> METHODS = Set.of("workspace/symbol", "textDocument/definition",
        "textDocument/references", "textDocument/implementation");

    private static String readResource(String path) {
        try (InputStream in = ClangdRecordingCaptureTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "the resource " + path + " is in the tests bundle");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path + ": " + e.getMessage(), e);
        }
    }

    private static String readSample(String relative) {
        return readResource("/sample/" + relative);
    }

    /** The 0-based line and character of the identifier in the first line that holds the marker. */
    private static int[] positionOf(String text, String marker, String identifier) {
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int at = lines[i].indexOf(marker);
            if (at >= 0) {
                return new int[] {i, at + marker.indexOf(identifier)};
            }
        }
        throw new IllegalStateException("no line holds " + marker);
    }

    private static ObjectNode at(String uri, int[] position) {
        ObjectNode params = JSON.createObjectNode();
        params.putObject("textDocument").put("uri", uri);
        ObjectNode pos = params.putObject("position");
        pos.put("line", position[0]);
        pos.put("character", position[1]);
        return params;
    }

    private static ObjectNode openParams(String uri, String text) {
        ObjectNode params = JSON.createObjectNode();
        ObjectNode doc = params.putObject("textDocument");
        doc.put("uri", uri);
        doc.put("languageId", "cpp");
        doc.put("version", 1);
        doc.put("text", text);
        return params;
    }

    @Test
    void theCaptureRecordsTheExchangeOfTheFourRequests() throws Exception {
        ClangdInstall real = ClangdInstall.find(System.getenv("PATH")).install();
        if (real == null || real.major() < 20) {
            fail("no clangd >= 20 on the machine");
        }
        String reportText = readSample("src/report.cpp");
        String shapeText = readSample("include/geometry/shape.hpp");
        SampleCopy copy = SampleCopy.fresh();
        ClangdTapFolder tap = null;
        ClangdSession session = null;
        try {
            copy.configure();
            tap = ClangdTapFolder.make(real.executable());
            ClangdInstall proxy = ClangdInstall.find(tap.pathValue()).install();
            assertNotNull(proxy, "the proxy folder yields a clangd");
            session = ClangdSession.start(proxy, copy.root(), copy.root().resolve("build"));

            CountDownLatch indexed = new CountDownLatch(1);
            List<String> progress = new ArrayList<>();
            session.addNotificationListener(message -> {
                if (!"$/progress".equals(message.path("method").asText())) {
                    return;
                }
                JsonNode params = message.path("params");
                progress.add(params.toString());
                if ("backgroundIndexProgress".equals(params.path("token").asText())
                    && "end".equals(params.path("value").path("kind").asText())) {
                    indexed.countDown();
                }
            });

            String reportUri = copy.root().resolve("src/report.cpp").toUri().toString();
            String shapeUri = copy.root().resolve("include/geometry/shape.hpp").toUri().toString();
            session.notify("textDocument/didOpen", openParams(reportUri, reportText));
            session.notify("textDocument/didOpen", openParams(shapeUri, shapeText));

            if (!indexed.await(60, TimeUnit.SECONDS)) {
                // no end of background indexing came: repeat the symbol query, bounded, until clangd holds the symbol
                ObjectNode query = JSON.createObjectNode();
                query.put("query", "area");
                boolean holds = false;
                for (int attempt = 0; attempt < 60 && !holds; attempt++) {
                    JsonNode symbols = session.request("workspace/symbol", query, BOUND);
                    holds = symbols.toString().contains("\"area\"");
                }
                assertTrue(holds, "clangd holds the symbol area after no indexing end came");
            }

            ObjectNode symbolQuery = JSON.createObjectNode();
            symbolQuery.put("query", "area");
            session.request("workspace/symbol", symbolQuery, BOUND);
            int[] call = positionOf(reportText, "first.area()", "area");
            session.request("textDocument/definition", at(reportUri, call), BOUND);
            int[] declaration = positionOf(shapeText, "virtual double area() const = 0;", "area");
            ObjectNode references = at(shapeUri, declaration);
            references.putObject("context").put("includeDeclaration", true);
            session.request("textDocument/references", references, BOUND);
            session.request("textDocument/implementation", at(shapeUri, declaration), BOUND);
        } finally {
            if (session != null) {
                session.close();
            }
            if (tap != null) {
                List<String> lines = Files.readAllLines(tap.log(), StandardCharsets.UTF_8);
                String rootText = copy.root().toString();
                List<String> written = lines.stream().map(l -> l.replace(rootText, ROOT_MARK))
                    .collect(Collectors.toList());
                String target = System.getProperty("jawata.cpp.record");
                Path out = target != null ? Paths.get(target) : Paths.get("/tmp", "jawata-cpp-recording.jsonl");
                Files.createDirectories(out.toAbsolutePath().getParent());
                Files.write(out, written, StandardCharsets.UTF_8);
                checkRecording(written);
                tap.delete();
            }
            copy.delete();
        }
    }

    @Test
    void theCommittedRecordingHoldsTheFourRequestsAndTheirAnswers() throws IOException {
        InputStream in = ClangdRecordingCaptureTest.class.getResourceAsStream(RECORDED);
        assertNotNull(in, "the committed recording " + RECORDED + " is in the tests bundle");
        List<String> lines;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            lines = reader.lines().collect(Collectors.toList());
        }
        checkRecording(lines);
    }

    /** Checks a recording: the four requests, each answered later with the same id, and the answers' content. */
    private static void checkRecording(List<String> lines) throws IOException {
        String report = readSample("src/report.cpp");
        String shape = readSample("include/geometry/shape.hpp");
        int callOne = positionOf(report, "first.area()", "area")[0];
        int callTwo = positionOf(report, "second.area()", "area")[0];
        int declaration = positionOf(shape, "virtual double area() const = 0;", "area")[0];

        List<JsonNode> entries = new ArrayList<>();
        for (String line : lines) {
            assertFalse(line.contains(REAL_ROOT_PREFIX), "no line holds a real temp root path: " + line);
            entries.add(JSON.readTree(line));
        }
        Map<String, JsonNode> answers = new HashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            JsonNode request = entries.get(i);
            if (!"c2s".equals(request.path("dir").asText())) {
                continue;
            }
            JsonNode message = request.path("msg");
            String method = message.path("method").asText();
            if (!METHODS.contains(method)) {
                continue;
            }
            long id = message.path("id").asLong(-1);
            assertTrue(id >= 0, method + " carries an id");
            JsonNode answer = null;
            for (int j = i + 1; j < entries.size() && answer == null; j++) {
                JsonNode reply = entries.get(j).path("msg");
                if ("s2c".equals(entries.get(j).path("dir").asText()) && reply.has("result")
                    && reply.path("id").asLong(-1) == id) {
                    answer = reply.get("result");
                }
            }
            assertNotNull(answer, method + " is answered later in the recording with the same id");
            answers.put(method, answer);
        }
        for (String method : METHODS) {
            assertTrue(answers.containsKey(method), method + " was asked and answered");
        }
        assertTrue(answers.get("workspace/symbol").toString().contains("\"area\""),
            "workspace/symbol holds the symbol area");

        Set<String> spots = new HashSet<>();
        for (JsonNode location : answers.get("textDocument/references")) {
            String uri = location.path("uri").asText();
            int line = location.path("range").path("start").path("line").asInt(-1);
            if (uri.endsWith("/src/report.cpp")) {
                spots.add("report:" + line);
            }
            if (uri.endsWith("/include/geometry/shape.hpp")) {
                spots.add("shape:" + line);
            }
        }
        assertTrue(spots.contains("report:" + callOne), "references list report.cpp line " + callOne);
        assertTrue(spots.contains("report:" + callTwo), "references list report.cpp line " + callTwo);
        assertTrue(spots.contains("shape:" + declaration), "references list shape.hpp line " + declaration);
    }
}
