package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jawata.spi.lang.NavigationRefused;
import org.jawata.spi.lang.ReferenceScope;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolNavigation.ReferenceKind;
import org.jawata.spi.lang.SymbolNavigation.SymbolHit;
import org.jawata.spi.lang.SymbolNavigation.SymbolQuery;
import org.jawata.spi.lang.SymbolRefs;
import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M9 slice B: the search and definition of the C++ navigation, over the replay clangd of slice A2, which answers
 * from the recorded real exchange of the geometry sample. No real clangd is started by this class.
 */
class ClangdNavigationTest {

    private static final String RECORDED = "/recorded/geometry-sample.exchange.jsonl";
    private static final String COMPILE_COMMANDS = "[{\"directory\":\"/tmp\",\"file\":\"x.cpp\",\"command\":\"c++ -c x.cpp\"}]";

    private static String recordingText() {
        try (InputStream in = ClangdNavigationTest.class.getResourceAsStream(RECORDED)) {
            assertNotNull(in, "the committed recording " + RECORDED + " is in the tests bundle");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + RECORDED + ": " + e.getMessage(), e);
        }
    }

    private static List<String> names(List<SymbolHit> hits) {
        return hits.stream().map(SymbolHit::name).collect(Collectors.toList());
    }

    private static void deleteTree(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path p : walk.sorted((a, b) -> b.compareTo(a)).collect(Collectors.toList())) {
                Files.deleteIfExists(p);
            }
        }
    }

    /** A workspace over the replay clangd with one project folder added; closed by close(). */
    private static final class Fixture implements AutoCloseable {
        final ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        final CppWorkspace workspace = new CppWorkspace(() -> replay.pathValue());
        final ClangdNavigation navigation = new ClangdNavigation(workspace);
        final Path project;

        Fixture() throws IOException {
            project = Files.createTempDirectory(Path.of("/tmp"), "jawata-navproject-");
            Files.writeString(project.resolve("compile_commands.json"), COMPILE_COMMANDS);
            workspace.addProjectAt(project);
            for (ClangdSession session : workspace.sessions(null)) {
                session.awaitProgress(p -> p.phase() == ClangdSession.IndexProgress.Phase.READY, Duration.ofSeconds(10));
            }
        }

        @Override
        public void close() {
            workspace.close();
            replay.close();
            try {
                deleteTree(project);
            } catch (IOException e) {
                throw new IllegalStateException("cannot remove " + project + ": " + e.getMessage(), e);
            }
        }
    }

    @Test
    void searchAreaGivesTheFiveRecordedHitsInTheRecordedOrder() throws Exception {
        try (Fixture f = new Fixture()) {
            List<SymbolHit> hits = f.navigation.search(new SymbolQuery("area", null, 100, null));
            assertEquals(5, hits.size());
            assertEquals(List.of("area", "area", "area", "circle_area", "square_area"), names(hits));
            SymbolHit shape = hits.get(2);
            assertEquals("area", shape.name());
            assertEquals("Method", shape.kind());
            assertEquals("geometry::Shape::area", shape.qualifiedName());
            assertEquals("geometry::Shape", shape.containingType());
            assertEquals(Boolean.FALSE, shape.binary());
            assertEquals(Integer.valueOf(10), shape.line());
            assertEquals(Integer.valueOf(19), shape.column());
            assertEquals(f.project.resolve("include/geometry/shape.hpp").toString(), shape.filePath());
        }
    }

    @Test
    void theGlobPatternKeepsOnlyTheNamesItMatchesAsAWhole() throws Exception {
        try (Fixture f = new Fixture()) {
            assertEquals(List.of("area", "area", "area"),
                names(f.navigation.search(new SymbolQuery("area*", null, 100, null))));
            assertEquals(List.of("area", "area", "area", "circle_area", "square_area"),
                names(f.navigation.search(new SymbolQuery("*area", null, 100, null))));
        }
    }

    @Test
    void theKindKeepsOnlyTheHitsOfThatKindIgnoringCase() throws Exception {
        try (Fixture f = new Fixture()) {
            assertEquals(5, f.navigation.search(new SymbolQuery("area", "Method", 100, null)).size());
            assertTrue(f.navigation.search(new SymbolQuery("area", "Class", 100, null)).isEmpty());
            assertEquals(5, f.navigation.search(new SymbolQuery("area", "method", 100, null)).size());
        }
    }

    @Test
    void theWindowGivesTheFirstHitsOnly() throws Exception {
        try (Fixture f = new Fixture()) {
            List<SymbolHit> all = f.navigation.search(new SymbolQuery("area", null, 100, null));
            List<SymbolHit> two = f.navigation.search(new SymbolQuery("area", null, 2, null));
            assertEquals(all.subList(0, 2), two);
        }
    }

    @Test
    void definitionAnswersTheHitOfTheAddressOrNothing() throws Exception {
        try (Fixture f = new Fixture()) {
            Optional<SymbolHit> found = f.navigation.definition("geometry::Shape::area", null);
            assertTrue(found.isPresent(), "the definition of geometry::Shape::area is found");
            assertEquals(Integer.valueOf(10), found.get().line());
            assertEquals(f.project.resolve("include/geometry/shape.hpp").toString(), found.get().filePath());
            assertFalse(f.navigation.definition("geometry::Nope::area", null).isPresent());
        }
    }

    @Test
    void aWorkspaceWithoutAProjectAndAnUnknownProjectKeyAnswerNoHits() throws Exception {
        ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        try {
            ClangdNavigation empty = new ClangdNavigation(new CppWorkspace(() -> replay.pathValue()));
            assertTrue(empty.search(new SymbolQuery("area", null, 100, null)).isEmpty());
        } finally {
            replay.close();
        }
        try (Fixture f = new Fixture()) {
            assertTrue(f.navigation.search(new SymbolQuery("area", null, 100, "no-such-project")).isEmpty());
        }
    }

    @Test
    void theReferenceKindsAreExactlyReferencesAndImplementations() {
        ClangdNavigation empty = new ClangdNavigation(new CppWorkspace(() -> ""));
        assertEquals(Set.of(ReferenceKind.REFERENCES, ReferenceKind.IMPLEMENTATIONS), empty.referenceKinds());
    }

    @Test
    void referencesOfTheNamedMethodGiveTheFiveRecordedRowsInTheRecordedOrder() throws Exception {
        try (Fixture f = new Fixture()) {
            writeSources(f.project);
            SymbolRefs refs = f.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.Named("geometry::Shape::area"), null);
            assertFiveRecordedRows(f, refs);
            assertEquals("geometry::Shape::area", refs.subject().symbol());
            assertEquals("Method", refs.subject().symbolKind());
            assertEquals("geometry::Shape", refs.subject().containingType());
        }
    }

    @Test
    void referencesOfThePositionGiveTheSameFiveRows() throws Exception {
        try (Fixture f = new Fixture()) {
            writeSources(f.project);
            SymbolRefs refs = f.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.At(f.project.resolve("include/geometry/shape.hpp").toString(), 10, 19), null);
            assertFiveRecordedRows(f, refs);
            assertEquals(f.project.resolve("include/geometry/shape.hpp") + ":10:19", refs.subject().symbol());
            assertEquals(null, refs.subject().symbolKind());
            assertEquals(null, refs.subject().containingType());
        }
    }

    @Test
    void implementationsOfTheNamedMethodGiveTheTwoOverridesOfTheRecording() throws Exception {
        try (Fixture f = new Fixture()) {
            writeSources(f.project);
            SymbolRefs refs = f.navigation.references(ReferenceKind.IMPLEMENTATIONS,
                new SymbolAddress.Named("geometry::Shape::area"), null);
            String shape = f.project.resolve("include/geometry/shape.hpp").toString();
            assertEquals(2, refs.rows().size());
            assertEquals(2, refs.total());
            assertFalse(refs.truncated());
            assertEquals(shape, refs.rows().get(0).filePath());
            assertEquals(Integer.valueOf(16), refs.rows().get(0).line());
            assertEquals(Integer.valueOf(11), refs.rows().get(0).column());
            assertEquals(Integer.valueOf(25), refs.rows().get(1).line());
            assertEquals(Integer.valueOf(11), refs.rows().get(1).column());
            assertEquals("Method", refs.rows().get(0).kind());
            assertEquals("area", refs.rows().get(0).name());
            assertEquals("area", refs.rows().get(0).method());
            assertEquals("area", refs.subject().method());
        }
    }

    @Test
    void theMaxResultsCutsTheRowsAndSaysSo() throws Exception {
        try (Fixture f = new Fixture()) {
            writeSources(f.project);
            SymbolRefs refs = f.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.Named("geometry::Shape::area"), new ReferenceScope(null, null, 2));
            assertEquals(2, refs.rows().size());
            assertEquals(5, refs.total());
            assertTrue(refs.truncated());
        }
    }

    @Test
    void methodReferencesIsRefusedAsNotApplicableToC() throws Exception {
        try (Fixture f = new Fixture()) {
            NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
                f.navigation.references(ReferenceKind.METHOD_REFERENCES, new SymbolAddress.Named("geometry::Shape::area"), null));
            assertEquals("NOT_APPLICABLE", refused.code());
        }
    }

    @Test
    void anUnknownNameAndAPositionWithoutAFileAreRefused() throws Exception {
        try (Fixture f = new Fixture()) {
            NavigationRefused unknown = assertThrows(NavigationRefused.class, () ->
                f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.Named("geometry::Nope::area"), null));
            assertEquals("SYMBOL_NOT_FOUND", unknown.code());
            NavigationRefused noFile = assertThrows(NavigationRefused.class, () ->
                f.navigation.references(ReferenceKind.REFERENCES, new SymbolAddress.At(null, -1, -1), null));
            assertEquals("INVALID_PARAMETER", noFile.code());
        }
    }

    @Test
    void aWorkspaceWithoutAProjectRefusesWithProjectNotLoaded() {
        ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        try {
            ClangdNavigation empty = new ClangdNavigation(new CppWorkspace(() -> replay.pathValue()));
            NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
                empty.references(ReferenceKind.REFERENCES, new SymbolAddress.Named("geometry::Shape::area"), null));
            assertEquals("PROJECT_NOT_LOADED", refused.code());
        } finally {
            replay.close();
        }
    }

    /** The two sources the references read, written with the texts the recording opened them with. */
    private static void writeSources(Path project) throws IOException {
        Files.createDirectories(project.resolve("include/geometry"));
        Files.createDirectories(project.resolve("src"));
        Files.writeString(project.resolve("include/geometry/shape.hpp"), SHAPE_HPP);
        Files.writeString(project.resolve("src/report.cpp"), REPORT_CPP);
    }

    /** The five recorded rows of the references of geometry::Shape::area, in the recorded order, with their subject. */
    private static void assertFiveRecordedRows(Fixture f, SymbolRefs refs) {
        String shape = f.project.resolve("include/geometry/shape.hpp").toString();
        String report = f.project.resolve("src/report.cpp").toString();
        assertEquals(5, refs.total());
        assertFalse(refs.truncated());
        assertEquals(5, refs.rows().size());
        assertEquals(shape, refs.rows().get(0).filePath());
        assertEquals(Integer.valueOf(10), refs.rows().get(0).line());
        assertEquals(Integer.valueOf(19), refs.rows().get(0).column());
        assertEquals(Integer.valueOf(23), refs.rows().get(0).endColumn());
        assertEquals(Integer.valueOf(16), refs.rows().get(1).line());
        assertEquals(Integer.valueOf(25), refs.rows().get(2).line());
        assertEquals(report, refs.rows().get(3).filePath());
        assertEquals(Integer.valueOf(5), refs.rows().get(3).line());
        assertEquals(Integer.valueOf(27), refs.rows().get(3).column());
        assertEquals(Integer.valueOf(31), refs.rows().get(3).endColumn());
        assertEquals("const double a = first.area();", refs.rows().get(3).context());
        assertEquals(report, refs.rows().get(4).filePath());
        assertEquals(Integer.valueOf(6), refs.rows().get(4).line());
        assertEquals(Integer.valueOf(28), refs.rows().get(4).column());
        assertEquals(Integer.valueOf(32), refs.rows().get(4).endColumn());
        assertEquals("const double b = second.area();", refs.rows().get(4).context());
        for (int i = 0; i < 5; i++) {
            assertEquals("reference", refs.rows().get(i).referenceKind());
            assertEquals(Boolean.TRUE, refs.rows().get(i).resolved());
        }
    }

    private static final String SHAPE_HPP = String.join("\n",
        "#ifndef GEOMETRY_SHAPE_HPP",
        "#define GEOMETRY_SHAPE_HPP",
        "",
        "#include \"geometry/util.hpp\"",
        "",
        "namespace geometry {",
        "",
        "class Shape {",
        "public:",
        "    virtual ~Shape() = default;",
        "    virtual double area() const = 0;",
        "};",
        "",
        "class Square : public Shape {",
        "public:",
        "    explicit Square(double side);",
        "    double area() const override;",
        "",
        "private:",
        "    double side_;",
        "};",
        "",
        "class Circle : public Shape {",
        "public:",
        "    explicit Circle(double radius);",
        "    double area() const override;",
        "",
        "private:",
        "    double radius_;",
        "};",
        "",
        "double square_area(double side);",
        "double circle_area(double radius);",
        "double standalone_value();",
        "double report_total(const Shape& first, const Shape& second);",
        "",
        "}  // namespace geometry",
        "",
        "#endif  // GEOMETRY_SHAPE_HPP",
        "");

    private static final String REPORT_CPP = String.join("\n",
        "#include \"geometry/shape.hpp\"",
        "",
        "namespace geometry {",
        "",
        "double report_total(const Shape& first, const Shape& second) {",
        "    const double a = first.area();",
        "    const double b = second.area();",
        "    return a + b;",
        "}",
        "",
        "}  // namespace geometry",
        "");

    @Test
    void searchWhileTheProjectIsIndexingIsRefusedWithTheCount() throws Exception {
        NavigationRefused refused = refusalWhileLoading(n -> n.search(new SymbolQuery("area", null, 100, null)));
        assertEquals("PROJECT_LOADING", refused.code());
        assertTrue(refused.getMessage().contains("5 of 6"), refused.getMessage());
    }

    @Test
    void referencesWhileTheProjectIsIndexingAreRefusedWithTheCount() throws Exception {
        NavigationRefused refused = refusalWhileLoading(n ->
            n.references(ReferenceKind.REFERENCES, new SymbolAddress.Named("geometry::Shape::area"), null));
        assertEquals("PROJECT_LOADING", refused.code());
        assertTrue(refused.getMessage().contains("5 of 6"), refused.getMessage());
    }

    @Test
    void definitionWhileTheProjectIsIndexingIsRefusedWithTheCount() throws Exception {
        NavigationRefused refused = refusalWhileLoading(n -> n.definition("geometry::Shape::area", null));
        assertEquals("PROJECT_LOADING", refused.code());
        assertTrue(refused.getMessage().contains("5 of 6"), refused.getMessage());
    }

    /** The recording without its end line, so the replay never reports the index finished. */
    private static String recordingWithoutEnd() {
        return recordingText().lines().filter(line -> !line.contains("\"kind\": \"end\""))
            .collect(Collectors.joining("\n")) + "\n";
    }

    /** A new project folder holding the compile database the replay expects. */
    private static Path newProject() throws IOException {
        Path project = Files.createTempDirectory(Path.of("/tmp"), "jawata-navproject-");
        Files.writeString(project.resolve("compile_commands.json"), COMPILE_COMMANDS);
        return project;
    }

    /** Runs the call over a workspace that is still indexing five of six files, and returns the refusal it gives. */
    private static NavigationRefused refusalWhileLoading(java.util.function.Function<ClangdNavigation, Object> call) throws IOException {
        ClangdReplayFolder replay = ClangdReplayFolder.of(recordingWithoutEnd());
        CppWorkspace workspace = new CppWorkspace(() -> replay.pathValue());
        Path project = newProject();
        try {
            workspace.addProjectAt(project);
            for (ClangdSession session : workspace.sessions(null)) {
                session.awaitProgress(p -> p.indexing() && p.done() == 5, Duration.ofSeconds(10));
            }
            ClangdNavigation navigation = new ClangdNavigation(workspace);
            return assertThrows(NavigationRefused.class, () -> call.apply(navigation));
        } finally {
            workspace.close();
            replay.close();
            deleteTree(project);
        }
    }
}
