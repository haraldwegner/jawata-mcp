package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.Test;

/** The navigations port of the ports: each bound language's navigation, in board order, and none for a language that gives none. */
class ProviderPortsNavigationTest {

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

    /** A language that answers the given navigation, or none when it is null. */
    private static final class Provider implements LanguageProvider {
        private final String language;
        private final SymbolNavigation navigation;

        Provider(String language, SymbolNavigation navigation) {
            this.language = language;
            this.navigation = navigation;
        }

        @Override
        public String language() {
            return language;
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
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Set<String> sourceExtensions() {
            return Set.of();
        }

        @Override
        public Optional<SymbolNavigation> navigation(ProviderContext context) {
            return Optional.ofNullable(navigation);
        }
    }

    /** A distinct navigation object, identical only to itself. */
    private static SymbolNavigation navigationStandIn() {
        return (SymbolNavigation) Proxy.newProxyInstance(SymbolNavigation.class.getClassLoader(),
            new Class<?>[] {SymbolNavigation.class}, (proxy, method, args) -> switch (method.getName()) {
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "SymbolNavigation stand-in";
                default -> null;
            });
    }

    @Test
    void theNavigationsOfLanguagesThatGiveNoneAreEmpty() {
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new Provider("java", null));
        board.bindProvider(new Provider("x", null));

        List<SymbolNavigation> navigations = ProviderPorts.over(board, CONTEXT).navigationsAt().apply(null, null);

        assertTrue(navigations.isEmpty(), "a board whose languages answer no navigation has no navigations");
    }

    @Test
    void theNavigationsOfTwoLanguagesAreBothInBoardOrder() {
        SymbolNavigation first = navigationStandIn();
        SymbolNavigation second = navigationStandIn();
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new Provider("java", first));
        board.bindProvider(new Provider("x", second));

        List<SymbolNavigation> navigations = ProviderPorts.over(board, CONTEXT).navigationsAt().apply(null, null);

        assertEquals(List.of(first, second), navigations, "both navigations, in the order the languages were bound");
    }
}
