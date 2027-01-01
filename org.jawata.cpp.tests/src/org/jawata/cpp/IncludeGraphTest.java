package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class IncludeGraphTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Path p(String path) {
        Path root = Path.of("").toAbsolutePath().getRoot();
        return root.resolve(path.startsWith("/") ? path.substring(1) : path);
    }

    private static JsonNode json(String text) throws Exception {
        return MAPPER.readTree(text);
    }

    private static final Path SQUARE = p("/p/src/square.cpp");
    private static final Path CIRCLE = p("/p/src/circle.cpp");
    private static final Path REPORT = p("/p/src/report.cpp");
    private static final Path STANDALONE = p("/p/src/standalone.cpp");
    private static final Path SAMPLE_TESTS = p("/p/tests/sample_tests.cpp");
    private static final Path SIXTH = p("/p/src/sixth.cpp");
    private static final Path SHAPE = p("/p/include/geometry/shape.hpp");
    private static final Path UTIL = p("/p/include/geometry/util.hpp");
    private static final Path CSTDDEF = p("/usr/include/c++/12/cstddef");

    private static IncludeGraph sampleGraph() {
        IncludeGraph graph = new IncludeGraph();
        graph.record(SQUARE, List.of(SHAPE));
        graph.record(CIRCLE, List.of(SHAPE));
        graph.record(REPORT, List.of(SHAPE));
        graph.record(SHAPE, List.of(UTIL));
        graph.record(STANDALONE, List.of(CSTDDEF));
        graph.record(SAMPLE_TESTS, List.of());
        return graph;
    }

    private static List<Path> sampleUnits() {
        return List.of(SQUARE, CIRCLE, REPORT, STANDALONE, SAMPLE_TESTS);
    }

    @Test
    void directIncludesReadsTheRecordedShapeIntoTheTargetPath() throws Exception {
        String uri = p("/tmp/x/include/geometry/shape.hpp").toUri().toString();
        JsonNode answer = json("[{\"range\":{\"start\":{\"line\":0,\"character\":0},\"end\":{\"line\":0,\"character\":30}},"
            + "\"target\":\"" + uri + "\"}]");

        assertEquals(List.of(p("/tmp/x/include/geometry/shape.hpp")), IncludeGraph.directIncludes(answer));
    }

    @Test
    void directIncludesPercentDecodesASystemHeaderTarget() throws Exception {
        String uri = p("/usr/include/c++/12/cstddef").toUri().toString().replace("+", "%2B");
        assertTrue(uri.contains("c%2B%2B"), uri);
        JsonNode answer = json("[{\"range\":{},\"target\":\"" + uri + "\"}]");

        assertEquals(List.of(p("/usr/include/c++/12/cstddef")), IncludeGraph.directIncludes(answer));
    }

    @Test
    void directIncludesGivesNothingForAnElementWithoutFileTargetAndNeverThrows() throws Exception {
        JsonNode noTarget = json("[{\"range\":{}}]");
        JsonNode httpTarget = json("[{\"range\":{},\"target\":\"http://x\"}]");
        JsonNode object = json("{\"target\":\"file:///tmp/x/a.hpp\"}");

        assertDoesNotThrow(() -> {
            assertEquals(List.of(), IncludeGraph.directIncludes(noTarget));
            assertEquals(List.of(), IncludeGraph.directIncludes(httpTarget));
            assertEquals(List.of(), IncludeGraph.directIncludes(null));
            assertEquals(List.of(), IncludeGraph.directIncludes(object));
        });
    }

    @Test
    void aChangeToStandaloneAffectsExactlyStandalone() {
        assertEquals(Set.of(STANDALONE), sampleGraph().affected(List.of(STANDALONE), sampleUnits()));
    }

    @Test
    void aChangeToShapeAffectsExactlySquareCircleAndReport() {
        assertEquals(Set.of(SQUARE, CIRCLE, REPORT), sampleGraph().affected(List.of(SHAPE), sampleUnits()));
    }

    @Test
    void aChangeToUtilAffectsExactlySquareCircleAndReportThroughTheHeaders() {
        assertEquals(Set.of(SQUARE, CIRCLE, REPORT), sampleGraph().affected(List.of(UTIL), sampleUnits()));
    }

    @Test
    void aChangeOfAllFiveUnitsAffectsAllFive() {
        assertEquals(Set.copyOf(sampleUnits()), sampleGraph().affected(sampleUnits(), sampleUnits()));
    }

    @Test
    void aUnitNeverRecordedJoinsEveryResult() {
        List<Path> units = List.of(SQUARE, CIRCLE, REPORT, STANDALONE, SAMPLE_TESTS, SIXTH);

        assertEquals(Set.of(STANDALONE, SIXTH), sampleGraph().affected(List.of(STANDALONE), units));
    }

    @Test
    void recordReplacesWhatWasRecordedForAFile() {
        IncludeGraph graph = sampleGraph();
        graph.record(REPORT, List.of(UTIL));

        assertEquals(Set.of(SQUARE, CIRCLE), graph.affected(List.of(SHAPE), sampleUnits()));
        assertTrue(graph.affected(List.of(UTIL), sampleUnits()).contains(REPORT));
    }

    @Test
    void aCycleAnswersAndEnds() {
        Path a = p("/p/include/a.hpp");
        Path b = p("/p/include/b.hpp");
        Path one = p("/p/src/one.cpp");
        IncludeGraph graph = new IncludeGraph();
        graph.record(a, List.of(b));
        graph.record(b, List.of(a));
        graph.record(one, List.of(a));

        assertTimeoutPreemptively(Duration.ofSeconds(10),
            () -> assertEquals(Set.of(one), graph.affected(List.of(a), List.of(one))));
    }
}
