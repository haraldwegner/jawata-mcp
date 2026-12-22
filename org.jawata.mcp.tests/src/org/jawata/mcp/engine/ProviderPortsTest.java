package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.catalogue.RepoFiles;
import org.jawata.mcp.change.ChangeContext;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.Test;

/**
 * The ports the neutral tools and the change lifecycle read from the bound languages (M1, routing by ownership): a call that names
 * a place is answered by the language that owns it, and a neutral port answers only when exactly one language has it.
 */
class ProviderPortsTest {

    private static final ProviderContext CONTEXT = new ProviderContext() {
        @Override
        public Reconciler reconciler() {
            return null;
        }

        @Override
        public WorkspaceWrites writes() {
            return WorkspaceWrites.DIRECT;
        }
    };

    /** A language whose verdict, paths and anchors are stand-ins of its own, told apart by identity. */
    private static final class Tagged implements LanguageProvider {
        private final String language;
        private final LoadedWorkspace workspace;
        private final BuildVerdict verdict = identityOnly(BuildVerdict.class);
        private final ChangePaths paths = identityOnly(ChangePaths.class);
        private final SymbolAnchors anchors;

        Tagged(String language, LoadedWorkspace workspace, SymbolAnchors anchors) {
            this.language = language;
            this.workspace = workspace;
            this.anchors = anchors;
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            return verdict;
        }

        @Override
        public ChangePaths paths(ProviderContext context) {
            return paths;
        }

        @Override
        public SymbolAnchors anchors(ProviderContext context) {
            return anchors;
        }

        @Override
        public Optional<TestRuntime> tests(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            return Optional.of(workspace);
        }

        @Override
        public Set<String> sourceExtensions() {
            return Set.of();
        }
    }

    /** A distinct object of the given interface, identical only to itself. */
    private static <T> T identityOnly(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> switch (method.getName()) {
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> type.getSimpleName() + " stand-in";
            default -> null;
        }));
    }

    private static EngineWhiteboard bind(boolean firstIsFirst, LanguageProvider first, LanguageProvider second) {
        EngineWhiteboard board = new EngineWhiteboard();
        if (firstIsFirst) {
            board.bindProvider(first);
            board.bindProvider(second);
        } else {
            board.bindProvider(second);
            board.bindProvider(first);
        }
        return board;
    }

    @Test
    void theChangesForAFileUnderTheSecondProviderComeFromTheSecond() throws IOException {
        Path firstRoot = BoundLanguagesTest.tempFolder();
        Path secondRoot = BoundLanguagesTest.tempFolder();
        Path firstFile = BoundLanguagesTest.file(firstRoot, "A.java");
        Path secondFile = BoundLanguagesTest.file(secondRoot, "B.x");
        Tagged java = new Tagged("java", BoundLanguagesTest.workspace(BoundLanguagesTest.project("app", firstRoot)), null);
        Tagged x = new Tagged("x", BoundLanguagesTest.workspace(BoundLanguagesTest.project("lib", secondRoot)), null);
        for (boolean javaFirst : new boolean[] {true, false}) {
            ProviderPorts ports = ProviderPorts.over(bind(javaFirst, java, x), CONTEXT);

            ChangeContext fromSecond = ports.changes().apply(List.of(secondFile.toString()));
            assertSame(x.verdict(CONTEXT), fromSecond.verdict(), "a file under the second root is answered by the second language");
            assertSame(x.paths(CONTEXT), fromSecond.paths());

            ChangeContext fromFirst = ports.changes().apply(List.of(firstFile.toString()));
            assertSame(java.verdict(CONTEXT), fromFirst.verdict(), "a file under the first root is answered by the first language");
            assertSame(java.paths(CONTEXT), fromFirst.paths());
        }
    }

    @Test
    void aFileStringThatIsNotAPathIsIgnoredNotThrown() throws IOException {
        Path secondRoot = BoundLanguagesTest.tempFolder();
        Path secondFile = BoundLanguagesTest.file(secondRoot, "B.x");
        Tagged java = new Tagged("java", BoundLanguagesTest.workspace(BoundLanguagesTest.project("app", BoundLanguagesTest.tempFolder())), null);
        Tagged x = new Tagged("x", BoundLanguagesTest.workspace(BoundLanguagesTest.project("lib", secondRoot)), null);
        ProviderPorts ports = ProviderPorts.over(bind(true, java, x), CONTEXT);

        ChangeContext fromSecond = ports.changes().apply(List.of("bad\u0000name", secondFile.toString()));
        assertSame(x.verdict(CONTEXT), fromSecond.verdict(), "a string that is not a path is ignored and the file under the second root still routes");
        assertSame(x.paths(CONTEXT), fromSecond.paths());

        assertNull(ports.changes().apply(List.of("bad\u0000name")), "no string that parses, with two providers, answers null as for no place");
    }

    @Test
    void aSingleAnsweringProviderIsReachedWithoutAPlaceInEitherOrder() {
        SymbolAnchors anchors = identityOnly(SymbolAnchors.class);
        Tagged answering = new Tagged("java", BoundLanguagesTest.workspace(), anchors);
        Tagged silent = new Tagged("x", BoundLanguagesTest.workspace(), null);
        for (boolean answeringFirst : new boolean[] {true, false}) {
            ProviderPorts ports = ProviderPorts.over(bind(answeringFirst, answering, silent), CONTEXT);
            assertSame(anchors, ports.anchors().get());
        }
    }

    @Test
    void severalAnsweringProvidersAndNoPlaceAnswerNoneNeverTheFirst() {
        Tagged java = new Tagged("java", BoundLanguagesTest.workspace(), identityOnly(SymbolAnchors.class));
        Tagged x = new Tagged("x", BoundLanguagesTest.workspace(), identityOnly(SymbolAnchors.class));
        for (boolean javaFirst : new boolean[] {true, false}) {
            ProviderPorts ports = ProviderPorts.over(bind(javaFirst, java, x), CONTEXT);
            assertNull(ports.anchors().get(), "two languages answer the port and no place says which one");
        }
    }

    @Test
    void noProductionSupplierTakesTheFirstProvider() throws IOException {
        Path source = RepoFiles.sourceOf("org.jawata.mcp/src/org/jawata/mcp/engine/ProviderPorts.java");
        assertNotNull(source, "ProviderPorts.java must be found above the runner's folder");
        String text = Files.readString(source);
        assertFalse(text.contains("findFirst("), "a supplier takes the first provider with findFirst");
        assertFalse(text.contains("findAny("), "a supplier takes an arbitrary provider with findAny");
    }
}
