package org.jawata.mcp.fixtures;

import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jawata.mcp.change.ChangeContext;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.SourceDiagnostics;
import org.jawata.spi.lang.SourceUnits;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.TestRuntime;

/** Builds the ports of a test from the suppliers the test gives, with the two defaults the ten-argument form gave. */
public final class PortsForTests {

    private PortsForTests() {
    }

    public static org.jawata.mcp.engine.ProviderPorts of(Supplier<SymbolAnchors> anchors, Supplier<TestRuntime> tests,
                                                         Supplier<List<String>> languages, Supplier<LoadedWorkspace> workspace,
                                                         Supplier<BuildVerdict> verdict, Supplier<SourceDiagnostics> diagnostics,
                                                         Supplier<SourceUnits> sourceUnits,
                                                         Function<List<String>, ChangeContext> changes,
                                                         Supplier<List<SymbolNavigation>> navigations,
                                                         Supplier<List<String>> testLanguages) {
        return new org.jawata.mcp.engine.ProviderPorts(anchors, tests, languages, workspace, workspace, verdict, diagnostics, sourceUnits,
            changes, (file, projectKey) -> navigations.get(), testLanguages,
            () -> new org.jawata.mcp.execution.RoleTools(java.util.List.of()).render(),
            () -> java.util.List.of("java"), () -> java.util.List.of("java"),
            file -> java.util.Optional.empty(), () -> java.util.List.of());
    }
}
