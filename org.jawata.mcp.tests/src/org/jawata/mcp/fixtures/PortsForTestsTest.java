package org.jawata.mcp.fixtures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Proxy;
import java.util.List;

import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.execution.RoleTools;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.SourceDiagnostics;
import org.jawata.spi.lang.SourceUnits;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.Test;

class PortsForTestsTest {

    private static <T> T marker(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "toString": return type.getSimpleName() + "-marker";
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                default: return null;
            }
        }));
    }

    @Test
    void theFirstTenAccessorsAnswerTheSupplierGivenForEachOne() {
        SymbolAnchors anchors = marker(SymbolAnchors.class);
        TestRuntime tests = marker(TestRuntime.class);
        LoadedWorkspace workspace = marker(LoadedWorkspace.class);
        BuildVerdict verdict = marker(BuildVerdict.class);
        SourceDiagnostics diagnostics = marker(SourceDiagnostics.class);
        SourceUnits sourceUnits = marker(SourceUnits.class);
        ChangeContext change = new ChangeContext(null, null, null, null);
        SymbolNavigation navigation = marker(SymbolNavigation.class);
        List<String> languages = List.of("marker-languages");
        List<String> testLanguages = List.of("marker-test-languages");
        List<SymbolNavigation> navigations = List.of(navigation);

        ProviderPorts ports = PortsForTests.of(
            () -> anchors,
            () -> tests,
            () -> languages,
            () -> workspace,
            () -> verdict,
            () -> diagnostics,
            () -> sourceUnits,
            (List<String> files) -> change,
            () -> navigations,
            () -> testLanguages);

        assertSame(anchors, ports.anchors().get());
        assertSame(tests, ports.tests().get());
        assertSame(languages, ports.languages().get());
        assertSame(workspace, ports.workspace().get());
        assertSame(verdict, ports.verdict().get());
        assertSame(diagnostics, ports.diagnostics().get());
        assertSame(sourceUnits, ports.sourceUnits().get());
        assertSame(change, ports.changes().apply(List.of("A.java")));
        assertSame(navigations, ports.navigationsAt().apply(null, null));
        assertSame(testLanguages, ports.testLanguages().get());
    }

    @Test
    void theEditingRulesAnswerTheRenderOfAnEmptyRoleList() {
        ProviderPorts ports = PortsForTests.of(
            () -> null, () -> null, List::of, () -> null, () -> null, () -> null, () -> null,
            files -> null, List::of, List::of);

        assertEquals(new RoleTools(List.of()).render(), ports.editingRules().get());
    }

    @Test
    void theDiagnosticAndBuildLanguagesAreTheJavaLanguageAlone() {
        ProviderPorts ports = PortsForTests.of(
            () -> null, () -> null, List::of, () -> null, () -> null, () -> null, () -> null,
            files -> null, List::of, List::of);

        assertEquals(List.of("java"), ports.diagnosticLanguages().get());
        assertEquals(List.of("java"), ports.buildLanguages().get());
    }
}
