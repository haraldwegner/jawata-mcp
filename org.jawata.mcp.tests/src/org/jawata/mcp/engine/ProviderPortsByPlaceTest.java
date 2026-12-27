package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.jawata.mcp.change.ChangeContext;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SourceDiagnostics;
import org.jawata.spi.lang.SourceUnits;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sprint 35a arch-8 slice A1: the ports of {@link ProviderPorts} choose their provider by the owner of the place a call
 * names, in either bind order; with no place, a language that holds a project answers beside one that holds none.
 *
 * <p>Modelled on BoundLanguagesTest (the stand-in workspaces and providers, the whiteboard bound in order).</p>
 */
class ProviderPortsByPlaceTest {

    /** Reads one supplier port of the ports under test. */
    interface Port {
        Object read(ProviderPorts ports);
    }

    static final Port ANCHORS = p -> p.anchors().get();
    static final Port TESTS = p -> p.tests().get();
    static final Port WORKSPACE = p -> p.workspace().get();
    static final Port VERDICT = p -> p.verdict().get();
    static final Port DIAGNOSTICS = p -> p.diagnostics().get();
    static final Port SOURCE_UNITS = p -> p.sourceUnits().get();

    /** A stand-in language with its own object for every port; answers no port when {@code answers} is false. */
    static final class Stand implements LanguageProvider {
        final String language;
        final LoadedWorkspace workspace;
        final boolean answers;
        final Object anchors = marker(SymbolAnchors.class);
        final Object tests = marker(TestRuntime.class);
        final Object verdict = marker(BuildVerdict.class);
        final Object diagnostics = marker(SourceDiagnostics.class);
        final Object sourceUnits = marker(SourceUnits.class);
        final Object paths = marker(ChangePaths.class);

        Stand(String language, LoadedWorkspace workspace, boolean answers) {
            this.language = language;
            this.workspace = workspace;
            this.answers = answers;
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            return answers ? (BuildVerdict) verdict : null;
        }

        @Override
        public ChangePaths paths(ProviderContext context) {
            return answers ? (ChangePaths) paths : null;
        }

        @Override
        public SymbolAnchors anchors(ProviderContext context) {
            return answers ? (SymbolAnchors) anchors : null;
        }

        @Override
        public Optional<TestRuntime> tests(ProviderContext context) {
            return Optional.ofNullable(answers ? (TestRuntime) tests : null);
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            return Optional.ofNullable(workspace);
        }

        @Override
        public Optional<SourceDiagnostics> diagnostics(ProviderContext context) {
            return Optional.ofNullable(answers ? (SourceDiagnostics) diagnostics : null);
        }

        @Override
        public Optional<SourceUnits> sourceUnits(ProviderContext context) {
            return Optional.ofNullable(answers ? (SourceUnits) sourceUnits : null);
        }

        @Override
        public Set<String> sourceExtensions() {
            return Set.of();
        }
    }

    /** One stand-in language's own object for a type, identity-compared; it answers nothing else. */
    static Object marker(Class<?> type) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> switch (method.getName()) {
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> type.getSimpleName() + " marker";
            default -> null;
        });
    }

    /** The provider context the ports are read under: a stand-in that answers nothing. */
    static final ProviderContext CONTEXT = (ProviderContext) Proxy.newProxyInstance(
        ProviderContext.class.getClassLoader(), new Class<?>[] {ProviderContext.class}, (proxy, method, args) -> switch (method.getName()) {
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> "context stand-in";
            default -> null;
        });

    @TempDir
    Path scratch;

    /** Two folders, each holding a file: a's file under a, b's file under b. */
    private final class Fixture {
        final Path aFile;
        final Path bFile;
        final Stand a;
        final Stand b;

        Fixture(boolean bLoaded) throws IOException {
            Path rootA = scratch.resolve("a");
            Path rootB = scratch.resolve("b");
            aFile = file(rootA, "src/A.java");
            bFile = file(rootB, "src/X.java");
            a = new Stand("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", rootA)), true);
            b = bLoaded
                ? new Stand("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("b", rootB)), true)
                : new Stand("b", null, true);
        }
    }

    private Path file(Path root, String relative) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "class Scratch {}");
        return file;
    }

    static EngineWhiteboard board(Stand... stands) {
        EngineWhiteboard board = new EngineWhiteboard();
        for (Stand stand : stands) {
            board.bindProvider(stand);
        }
        return board;
    }

    /** The port read under the given places, with the first bind order and then the second. */
    private static void bothOrders(Stand first, Stand second, List<Path> places, Port port, Object expected, String what) {
        for (boolean firstBoundFirst : new boolean[] {true, false}) {
            EngineWhiteboard board = firstBoundFirst ? board(first, second) : board(second, first);
            ProviderPorts ports = ProviderPorts.over(board, CONTEXT, places);
            assertSame(expected, port.read(ports), what + " (first bound first: " + firstBoundFirst + ")");
        }
    }

    private void ownerOfAPlaceAnswers(Port port, Function<Stand, Object> own, boolean secondOwns) throws IOException {
        Fixture f = new Fixture(true);
        Path place = secondOwns ? f.bFile : f.aFile;
        Stand owner = secondOwns ? f.b : f.a;
        bothOrders(f.a, f.b, List.of(place), port, own.apply(owner),
            "the owner of " + place + " answers the port");
    }

    private void noPlaceOnlyTheLoadedProviderAnswers(Port port, Function<Stand, Object> own) throws IOException {
        Fixture f = new Fixture(false);
        bothOrders(f.a, f.b, List.of(), port, own.apply(f.a),
            "with no place only the language holding a project answers");
    }

    private void javaAloneIsUnchanged(Port port, Function<Stand, Object> own) throws IOException {
        Fixture f = new Fixture(false);
        for (List<Path> places : List.of(List.<Path>of(), List.of(f.aFile))) {
            ProviderPorts ports = ProviderPorts.over(board(f.a), CONTEXT, places);
            assertSame(own.apply(f.a), port.read(ports), "java alone answers the port for places " + places);
        }
    }

    // ----- anchors -----

    @Test
    void anchorsOwnerIsTheSecondProvider() throws IOException {
        ownerOfAPlaceAnswers(ANCHORS, s -> s.anchors, true);
    }

    @Test
    void anchorsOwnerIsTheFirstProvider() throws IOException {
        ownerOfAPlaceAnswers(ANCHORS, s -> s.anchors, false);
    }

    @Test
    void anchorsNoPlaceOnlyTheLoadedProviderAnswers() throws IOException {
        noPlaceOnlyTheLoadedProviderAnswers(ANCHORS, s -> s.anchors);
    }

    @Test
    void anchorsJavaAloneIsUnchanged() throws IOException {
        javaAloneIsUnchanged(ANCHORS, s -> s.anchors);
    }

    // ----- tests -----

    @Test
    void testsOwnerIsTheSecondProvider() throws IOException {
        ownerOfAPlaceAnswers(TESTS, s -> s.tests, true);
    }

    @Test
    void testsOwnerIsTheFirstProvider() throws IOException {
        ownerOfAPlaceAnswers(TESTS, s -> s.tests, false);
    }

    @Test
    void testsNoPlaceOnlyTheLoadedProviderAnswers() throws IOException {
        noPlaceOnlyTheLoadedProviderAnswers(TESTS, s -> s.tests);
    }

    @Test
    void testsJavaAloneIsUnchanged() throws IOException {
        javaAloneIsUnchanged(TESTS, s -> s.tests);
    }

    // ----- workspace -----

    @Test
    void workspaceOwnerIsTheSecondProvider() throws IOException {
        ownerOfAPlaceAnswers(WORKSPACE, s -> s.workspace, true);
    }

    @Test
    void workspaceOwnerIsTheFirstProvider() throws IOException {
        ownerOfAPlaceAnswers(WORKSPACE, s -> s.workspace, false);
    }

    @Test
    void workspaceNoPlaceOnlyTheLoadedProviderAnswers() throws IOException {
        noPlaceOnlyTheLoadedProviderAnswers(WORKSPACE, s -> s.workspace);
    }

    @Test
    void workspaceJavaAloneIsUnchanged() throws IOException {
        javaAloneIsUnchanged(WORKSPACE, s -> s.workspace);
    }

    // ----- verdict -----

    @Test
    void verdictOwnerIsTheSecondProvider() throws IOException {
        ownerOfAPlaceAnswers(VERDICT, s -> s.verdict, true);
    }

    @Test
    void verdictOwnerIsTheFirstProvider() throws IOException {
        ownerOfAPlaceAnswers(VERDICT, s -> s.verdict, false);
    }

    @Test
    void verdictNoPlaceOnlyTheLoadedProviderAnswers() throws IOException {
        noPlaceOnlyTheLoadedProviderAnswers(VERDICT, s -> s.verdict);
    }

    @Test
    void verdictJavaAloneIsUnchanged() throws IOException {
        javaAloneIsUnchanged(VERDICT, s -> s.verdict);
    }

    // ----- diagnostics -----

    @Test
    void diagnosticsOwnerIsTheSecondProvider() throws IOException {
        ownerOfAPlaceAnswers(DIAGNOSTICS, s -> s.diagnostics, true);
    }

    @Test
    void diagnosticsOwnerIsTheFirstProvider() throws IOException {
        ownerOfAPlaceAnswers(DIAGNOSTICS, s -> s.diagnostics, false);
    }

    @Test
    void diagnosticsNoPlaceOnlyTheLoadedProviderAnswers() throws IOException {
        noPlaceOnlyTheLoadedProviderAnswers(DIAGNOSTICS, s -> s.diagnostics);
    }

    @Test
    void diagnosticsJavaAloneIsUnchanged() throws IOException {
        javaAloneIsUnchanged(DIAGNOSTICS, s -> s.diagnostics);
    }

    // ----- sourceUnits -----

    @Test
    void sourceUnitsOwnerIsTheSecondProvider() throws IOException {
        ownerOfAPlaceAnswers(SOURCE_UNITS, s -> s.sourceUnits, true);
    }

    @Test
    void sourceUnitsOwnerIsTheFirstProvider() throws IOException {
        ownerOfAPlaceAnswers(SOURCE_UNITS, s -> s.sourceUnits, false);
    }

    @Test
    void sourceUnitsNoPlaceOnlyTheLoadedProviderAnswers() throws IOException {
        noPlaceOnlyTheLoadedProviderAnswers(SOURCE_UNITS, s -> s.sourceUnits);
    }

    @Test
    void sourceUnitsJavaAloneIsUnchanged() throws IOException {
        javaAloneIsUnchanged(SOURCE_UNITS, s -> s.sourceUnits);
    }

    // ----- changes -----

    /** The change context a file string reaches, checked by the verdict and the paths of the owning language. */
    private static void changeReaches(ProviderPorts ports, List<String> files, Stand expected, String what) {
        ChangeContext context = ports.changes().apply(files);
        org.junit.jupiter.api.Assertions.assertNotNull(context, "the changes port answered no change context: " + what);
        assertSame(expected.verdict, context.verdict(), what + ": the verdict");
        assertSame(expected.paths, context.paths(), what + ": the paths");
    }

    @Test
    void changesOwnerIsTheSecondProvider() throws IOException {
        Fixture f = new Fixture(true);
        List<String> files = List.of(f.bFile.toString());
        for (boolean firstBoundFirst : new boolean[] {true, false}) {
            EngineWhiteboard board = firstBoundFirst ? board(f.a, f.b) : board(f.b, f.a);
            changeReaches(ProviderPorts.over(board, CONTEXT, List.of(f.bFile)), files, f.b,
                "a file under the second root (first bound first: " + firstBoundFirst + ")");
        }
    }

    @Test
    void changesOwnerIsTheFirstProvider() throws IOException {
        Fixture f = new Fixture(true);
        List<String> files = List.of(f.aFile.toString());
        for (boolean firstBoundFirst : new boolean[] {true, false}) {
            EngineWhiteboard board = firstBoundFirst ? board(f.a, f.b) : board(f.b, f.a);
            changeReaches(ProviderPorts.over(board, CONTEXT, List.of(f.aFile)), files, f.a,
                "a file under the first root (first bound first: " + firstBoundFirst + ")");
        }
    }

    @Test
    void changesNoPlaceOnlyTheLoadedProviderAnswers() throws IOException {
        Fixture f = new Fixture(false);
        List<String> files = List.of(scratch.resolve("nowhere/Q.java").toString());
        for (boolean firstBoundFirst : new boolean[] {true, false}) {
            EngineWhiteboard board = firstBoundFirst ? board(f.a, f.b) : board(f.b, f.a);
            changeReaches(ProviderPorts.over(board, CONTEXT, List.of()), files, f.a,
                "a file under no root, with only the first language holding a project (first bound first: "
                    + firstBoundFirst + ")");
        }
    }

    @Test
    void changesJavaAloneIsUnchanged() throws IOException {
        Fixture f = new Fixture(false);
        ProviderPorts ports = ProviderPorts.over(board(f.a), CONTEXT, List.of());
        changeReaches(ports, List.of(f.aFile.toString()), f.a, "java alone, a file under its root");
        changeReaches(ports, List.of(scratch.resolve("nowhere/Q.java").toString()), f.a,
            "java alone, a file under no root");
    }

    @Test
    void changesResolvesARelativeFileStringAgainstTheLoadedProjectRoots() throws IOException {
        Fixture f = new Fixture(true);
        for (boolean firstBoundFirst : new boolean[] {true, false}) {
            EngineWhiteboard board = firstBoundFirst ? board(f.a, f.b) : board(f.b, f.a);
            changeReaches(ProviderPorts.over(board, CONTEXT, List.of()), List.of("src/X.java"), f.b,
                "the relative src/X.java, which exists under the second root only (first bound first: "
                    + firstBoundFirst + ")");
        }
    }

    // ----- two loaded providers, no place -----

    @Test
    void twoLoadedProvidersAndNoPlaceStillAnswerNothing() throws IOException {
        Fixture f = new Fixture(true);
        for (boolean firstBoundFirst : new boolean[] {true, false}) {
            EngineWhiteboard board = firstBoundFirst ? board(f.a, f.b) : board(f.b, f.a);
            ProviderPorts ports = ProviderPorts.over(board, CONTEXT, List.of());
            assertNull(ports.anchors().get(), "two loaded languages and no place: anchors answer null");
            assertSame(LoadedWorkspace.NONE, ports.workspace().get(),
                "two loaded languages and no place: the workspace answers NONE");
        }
    }
}
