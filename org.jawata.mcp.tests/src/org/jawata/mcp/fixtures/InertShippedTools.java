package org.jawata.mcp.fixtures;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.ShippedTools;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.engine.ProjectLoadingState;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.runtime.RuntimeSessionRegistry;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.resident.ResidentHostWorkspace;
import org.jawata.resident.workspace.HeadlessModelSource;

/**
 * The shipped tools, built the way the application builds them but with nothing behind the wiring
 * (Sprint 28g C9a-1). A test that wants to know which tools ship asks this instead of keeping a
 * list of its own, which is how the lists drifted.
 *
 * <p>Nothing is registered: {@code ToolRegistry.register} publishes into a process-wide operation
 * registry, so a test that only wants names must not register.</p>
 */
public final class InertShippedTools {

    private InertShippedTools() {
    }

    /** The wiring an application that has booted would give, with nothing behind it. */
    public static ShippedTools.Wiring wiring(ToolRegistry registry) {
        HeadlessModelSource model = new HeadlessModelSource();
        return new ShippedTools.Wiring(
            new ResidentHostWorkspace(model),
            () -> false,
            () -> 0,
            () -> ProjectLoadingState.NOT_LOADED,
            () -> null,
            () -> Path.of(System.getProperty("java.io.tmpdir")),
            registry::inFlight,
            new RefactoringChangeCache(),
            null,
            () -> null,
            () -> null,
            new RuntimeSessionRegistry(),
            () -> null,
            () -> registry,
            () -> null,
            List::of, () -> null,
            new org.jawata.mcp.runtime.RuntimeArtifactStore(Path.of(System.getProperty("java.io.tmpdir"), "jawata-runtime")),
            new org.jawata.mcp.coverage.CoverageService(
                new org.jawata.mcp.coverage.CoverageStore(Path.of(System.getProperty("java.io.tmpdir"), "jawata-coverage"))), org.jawata.spi.host.DebugTurn.FREE);
    }

    /** The same inert wiring with {@code record} as the project record of the workspace; the plans are the record's ledger. */
    public static ShippedTools.Wiring wiring(ToolRegistry registry, org.jawata.mcp.learn.ProjectRecord record) {
        ShippedTools.Wiring inert = wiring(registry);
        return new ShippedTools.Wiring(inert.workspace(), inert.projectLoaded(), inert.toolCount(), inert.loadingState(), inert.loadingError(),
            inert.fieldDir(), inert.inFlight(), inert.changeCache(), inert.experienceStore(), inert.storeSupplier(), inert.embeddingIndex(),
            inert.runtimeSessions(), inert.learnerEvents(), inert.registry(), inert.selfEndpoint(), inert.defaultMemoryRoots(), inert.reconciler(),
            inert.runtimeArtifacts(), inert.coverage(), inert.debugTurn(), inert.settings(), record.ledger(), inert.hostRuns(), record);
    }

    /** A Java provider built directly over an empty model and a workspace the engine owns, as an application with nothing loaded has. */
    public static JavaProvider javaProvider() {
        HeadlessModelSource model = new HeadlessModelSource();
        return new JavaProvider(model, new ResidentHostWorkspace(model));
    }

    /** Every tool the product ships, unregistered. */
    public static List<Tool> tools() {
        ShippedTools.Wiring wiring = wiring(new ToolRegistry());
        JavaProvider javaProvider = javaProvider();
        ShippedTools.Built neutral = ShippedTools.neutral(wiring, new ProviderPorts(javaProvider.memoryAnchors(), javaProvider::testRuntime, java.util.List::of, () -> org.jawata.spi.lang.LoadedWorkspace.NONE, () -> null, () -> null, () -> null, files -> null, () -> javaProvider.navigation(null).stream().toList(), () -> java.util.List.of(javaProvider.language())));
        // The composition LanguagePublisher does when the Java provider binds: the neutral tools, then the language's own.
        List<Tool> all = new java.util.ArrayList<>(neutral.tools());
        all.addAll(javaProvider.tools(neutral.needs()));
        return ShippedTools.published(neutral, all).tools();
    }

    /** The names of every tool the product ships. */
    public static Set<String> names() {
        Set<String> names = new TreeSet<>();
        for (Tool tool : tools()) {
            names.add(tool.getName());
        }
        return names;
    }
}
