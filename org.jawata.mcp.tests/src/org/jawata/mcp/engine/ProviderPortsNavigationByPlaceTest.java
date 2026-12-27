package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SourceDiagnostics;
import org.jawata.spi.lang.SourceUnits;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sprint 35a arch-9 slice S3a: the navigation port of {@link ProviderPorts} chooses by the owner of the call's place, then by
 * the project key, then asks every bound provider in bind order.
 */
class ProviderPortsNavigationByPlaceTest {

    @TempDir
    Path dir;

    /** A stand-in language with a workspace and a navigation of its own; {@code navigation} may be null for none. */
    static final class Nav implements LanguageProvider {
        final String language;
        final LoadedWorkspace workspace;
        final SymbolNavigation navigation;

        Nav(String language, LoadedWorkspace workspace, SymbolNavigation navigation) {
            this.language = language;
            this.workspace = workspace;
            this.navigation = navigation;
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            return Optional.ofNullable(workspace);
        }

        @Override
        public Optional<SymbolNavigation> navigation(ProviderContext context) {
            return Optional.ofNullable(navigation);
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            return null;
        }

        @Override
        public ChangePaths paths(ProviderContext context) {
            return null;
        }

        @Override
        public SymbolAnchors anchors(ProviderContext context) {
            return null;
        }

        @Override
        public Optional<TestRuntime> tests(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Optional<SourceDiagnostics> diagnostics(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Optional<SourceUnits> sourceUnits(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Set<String> sourceExtensions() {
            return Set.of();
        }
    }

    private static SymbolNavigation navigationStandIn(String name) {
        return (SymbolNavigation) Proxy.newProxyInstance(SymbolNavigation.class.getClassLoader(),
            new Class<?>[] {SymbolNavigation.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> name;
                default -> null;
            });
    }

    private static EngineWhiteboard boardOf(LanguageProvider... providers) {
        EngineWhiteboard board = new EngineWhiteboard();
        for (LanguageProvider provider : providers) {
            board.bindProvider(provider);
        }
        return board;
    }

    private static List<SymbolNavigation> ask(EngineWhiteboard board, String file, String projectKey) {
        return ProviderPorts.over(board, ProviderPortsByPlaceTest.CONTEXT, List.of()).navigationsAt().apply(file, projectKey);
    }

    @Test
    void aFileUnderOneProjectsRootReachesOnlyThatProjectsNavigation() {
        Path rootA = dir.resolve("a");
        Path rootB = dir.resolve("b");
        SymbolNavigation navA = navigationStandIn("a");
        SymbolNavigation navB = navigationStandIn("b");
        Nav a = new Nav("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", rootA)), navA);
        Nav b = new Nav("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("b", rootB)), navB);

        assertEquals(List.of(navB), ask(boardOf(a, b), rootB.resolve("src/B.java").toString(), null),
            "a file under b's root reaches only b's navigation, with a bound first");
        assertEquals(List.of(navB), ask(boardOf(b, a), rootB.resolve("src/B.java").toString(), null),
            "a file under b's root reaches only b's navigation, with b bound first");
        assertEquals(List.of(navA), ask(boardOf(a, b), rootA.resolve("src/A.java").toString(), null),
            "a file under a's root reaches only a's navigation, with a bound first");
        assertEquals(List.of(navA), ask(boardOf(b, a), rootA.resolve("src/A.java").toString(), null),
            "a file under a's root reaches only a's navigation, with b bound first");
    }

    @Test
    void noFileAndNoKeyAnswerBothNavigationsInBindOrder() {
        Path rootA = dir.resolve("a");
        Path rootB = dir.resolve("b");
        SymbolNavigation navA = navigationStandIn("a");
        SymbolNavigation navB = navigationStandIn("b");
        Nav a = new Nav("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", rootA)), navA);
        Nav b = new Nav("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("b", rootB)), navB);

        assertEquals(List.of(navA, navB), ask(boardOf(a, b), null, null), "both navigations, in bind order");
        assertEquals(List.of(navB, navA), ask(boardOf(b, a), null, null), "both navigations, in bind order (b first)");
    }

    @Test
    void noFileAndNoKeyStillAnswerBothWhileOnlyTheFirstProviderHoldsAProject() {
        Path rootA = dir.resolve("a");
        SymbolNavigation navA = navigationStandIn("a");
        SymbolNavigation navB = navigationStandIn("b");
        Nav a = new Nav("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", rootA)), navA);
        Nav b = new Nav("b", LoadedWorkspace.NONE, navB);

        assertEquals(List.of(navA, navB), ask(boardOf(a, b), null, null),
            "with only the first provider holding a project, both navigations are still answered in bind order");
    }

    @Test
    void aProjectKeyWithNoFileReachesOnlyTheProviderHoldingThatProject() {
        Path rootA = dir.resolve("a");
        Path rootB = dir.resolve("b");
        SymbolNavigation navA = navigationStandIn("a");
        SymbolNavigation navB = navigationStandIn("b");
        Nav a = new Nav("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", rootA)), navA);
        Nav b = new Nav("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("b", rootB)), navB);

        assertEquals(List.of(navB), ask(boardOf(a, b), null, "b"),
            "the key of b's project with no file answers only b's navigation");
        assertEquals(List.of(navA, navB), ask(boardOf(a, b), null, "nobody"),
            "a key no project holds answers both navigations");
    }

    @Test
    void aFileUnderNoRootAnswersBothNavigations() {
        Path rootA = dir.resolve("a");
        Path rootB = dir.resolve("b");
        SymbolNavigation navA = navigationStandIn("a");
        SymbolNavigation navB = navigationStandIn("b");
        Nav a = new Nav("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", rootA)), navA);
        Nav b = new Nav("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("b", rootB)), navB);

        assertEquals(List.of(navA, navB), ask(boardOf(a, b), dir.resolve("elsewhere/C.java").toString(), null),
            "a file under no root answers both navigations");
    }

    @Test
    void theOwnerOfTheFileWithNoNavigationAnswersAnEmptyList() {
        Path rootA = dir.resolve("a");
        Path rootB = dir.resolve("b");
        SymbolNavigation navB = navigationStandIn("b");
        Nav a = new Nav("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", rootA)), null);
        Nav b = new Nav("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("b", rootB)), navB);

        List<SymbolNavigation> answer = ask(boardOf(a, b), rootA.resolve("src/A.java").toString(), null);

        assertTrue(answer.isEmpty(), "the owner of the file has no navigation, so the answer is empty: " + answer);
    }
}
