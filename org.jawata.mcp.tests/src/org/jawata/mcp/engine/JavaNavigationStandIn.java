package org.jawata.mcp.engine;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.NavigationAnswer;
import org.jawata.spi.lang.SymbolNavigation.ReferenceKind;
import org.jawata.spi.lang.SymbolNavigation.SymbolHit;
import org.jawata.spi.lang.SymbolNavigation.SymbolQuery;
import org.jawata.spi.lang.TestRuntime;
import org.jawata.standin.FakeLanguageProvider;

/**
 * A stand-in Java provider for the engine's set-up: it answers verdict, paths, anchors and tests through a
 * {@link FakeLanguageProvider}, has no workspace (so an engine that binds it holds Java with no project loaded), and publishes
 * the Java navigation that the neutral search tool renders its languages from. The set-up of the tests that need a Java tool
 * binds one of these on the engine's board, as the real Java provider would; the earlier stand-in was registered as a tool only
 * when search_symbols was absent, and since the real search tool is always registered it was never added.
 */
final class JavaNavigationStandIn implements LanguageProvider {

    private final FakeLanguageProvider inner;

    JavaNavigationStandIn(FakeLanguageProvider inner) {
        this.inner = inner;
    }

    @Override
    public String language() {
        return "java";
    }

    @Override
    public BuildVerdict verdict(ProviderContext context) {
        return inner.verdict(context);
    }

    @Override
    public ChangePaths paths(ProviderContext context) {
        return inner.paths(context);
    }

    @Override
    public SymbolAnchors anchors(ProviderContext context) {
        return inner.anchors(context);
    }

    @Override
    public Optional<TestRuntime> tests(ProviderContext context) {
        return inner.tests(context);
    }

    @Override
    public Optional<SymbolNavigation> navigation(ProviderContext context) {
        return Optional.of(navigationOfJava());
    }

    /** The Java navigation: no rows, no definition, no reference kinds; the same shape as the stub the neutral tool's own test uses. */
    static SymbolNavigation navigationOfJava() {
        return new SymbolNavigation() {
            @Override
            public String language() {
                return "java";
            }

            @Override
            public List<SymbolHit> search(SymbolQuery query) {
                return List.of();
            }

            @Override
            public Optional<SymbolHit> definition(String address, String projectKey) {
                return Optional.empty();
            }

            @Override
            public Set<ReferenceKind> referenceKinds() {
                return Set.of();
            }

            @Override
            public NavigationAnswer references(ReferenceKind kind, Map<String, Object> arguments) {
                throw new UnsupportedOperationException("not used by the set-up of these tests");
            }
        };
    }
}
