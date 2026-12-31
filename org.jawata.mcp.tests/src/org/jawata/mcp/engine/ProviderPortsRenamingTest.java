package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.Renaming;
import org.junit.jupiter.api.Test;

/** The rename ports of the ports: the route of a file to its owner's renaming, and the languages that offer a renaming, in bind order. */
class ProviderPortsRenamingTest {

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

    /** A workspace stand-in holding one loaded project at the root. */
    private static LoadedWorkspace workspaceAt(Path root) {
        LoadedWorkspace.ProjectInfo project = new LoadedWorkspace.ProjectInfo(root.toString(), root, "maven", 0, 0, 0, 0,
            Instant.now(), root.toString());
        return (LoadedWorkspace) java.lang.reflect.Proxy.newProxyInstance(
            LoadedWorkspace.class.getClassLoader(), new Class<?>[] {LoadedWorkspace.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "projects" -> List.of(project);
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                default -> null;
            });
    }

    /** A root that is absolute on this platform: a path such as /srv/alpha is rooted but not absolute on Windows, so the fixtures build theirs here. */
    private static Path absoluteRoot(String name) {
        return Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().resolve("jawata-ports-" + name);
    }

    /** A language stand-in with its own name, a project at the root, and the given renaming (none when it is null). */
    private static LanguageProvider provider(String language, Path root, Renaming renaming) {
        org.jawata.standin.FakeLanguageProvider standIn = new org.jawata.standin.FakeLanguageProvider();
        return (LanguageProvider) java.lang.reflect.Proxy.newProxyInstance(
            LanguageProvider.class.getClassLoader(), new Class<?>[] {LanguageProvider.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "language":
                        return language;
                    case "workspace":
                        return Optional.of(workspaceAt(root));
                    case "renaming":
                        return Optional.ofNullable(renaming);
                    case "equals":
                        return proxy == args[0];
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    default:
                        try {
                            return method.invoke(standIn, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getCause();
                        }
                }
            });
    }

    @Test
    void theRouteOfAFileOwnedByTheFirstLanguageIsThatLanguageAndItsRenaming() {
        Renaming first = (at, newName) -> null;
        Renaming second = (at, newName) -> null;
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(provider("alpha", absoluteRoot("alpha"), first));
        board.bindProvider(provider("beta", absoluteRoot("beta"), second));

        Optional<ProviderPorts.RenameRoute> route = ProviderPorts.over(board, CONTEXT).renameRoute().apply(absoluteRoot("alpha").resolve("src").resolve("a.cpp").toString());

        assertTrue(route.isPresent(), "a file of the first language is routed");
        assertEquals("alpha", route.get().language(), "the route names the language that owns the file");
        assertSame(first, route.get().renaming(), "the route carries that language's renaming");
    }

    @Test
    void theRouteOfAFileOwnedByTheSecondLanguageIsThatLanguageAndItsRenaming() {
        Renaming first = (at, newName) -> null;
        Renaming second = (at, newName) -> null;
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(provider("alpha", absoluteRoot("alpha"), first));
        board.bindProvider(provider("beta", absoluteRoot("beta"), second));

        Optional<ProviderPorts.RenameRoute> route = ProviderPorts.over(board, CONTEXT).renameRoute().apply(absoluteRoot("beta").resolve("lib").resolve("b.cpp").toString());

        assertTrue(route.isPresent(), "a file of the second language is routed");
        assertEquals("beta", route.get().language(), "the route names the second language");
        assertSame(second, route.get().renaming(), "the route carries the second language's renaming");
    }

    @Test
    void theRouteOfAFileNobodyOwnsIsEmpty() {
        Renaming first = (at, newName) -> null;
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(provider("alpha", absoluteRoot("alpha"), first));

        Optional<ProviderPorts.RenameRoute> route = ProviderPorts.over(board, CONTEXT).renameRoute().apply("/nowhere/x.cpp");

        assertTrue(route.isEmpty(), "a file no bound language owns has no route");
    }

    @Test
    void theLanguagesThatOfferARenamingAreTheBoundOnesInBindOrder() {
        Renaming first = (at, newName) -> null;
        Renaming third = (at, newName) -> null;
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(provider("alpha", absoluteRoot("alpha"), first));
        board.bindProvider(provider("gamma", absoluteRoot("gamma"), null));
        board.bindProvider(provider("beta", absoluteRoot("beta"), third));

        List<String> languages = ProviderPorts.over(board, CONTEXT).renamingLanguages().get();

        assertEquals(List.of("alpha", "beta"), languages, "the languages offering a renaming, in the order they were bound");
    }

    @Test
    void theRouteOfAFileUnderARootThatIsAbsoluteOnThisPlatformIsRouted() {
        Renaming first = (at, newName) -> null;
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(provider("alpha", absoluteRoot("alpha"), first));

        Optional<ProviderPorts.RenameRoute> route = ProviderPorts.over(board, CONTEXT).renameRoute()
            .apply(absoluteRoot("alpha").resolve("src").resolve("a.cpp").toString());

        assertTrue(route.isPresent(), "a file under a root that is absolute on this platform is routed");
    }
}
