package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.Test;

class ToolApplicabilityTest {

    private static final JsonNode ARGUMENTS = new ObjectMapper().createObjectNode();

    /** A judge over the languages bound on an empty board: no provider answers and no project is bound. */
    private static ToolApplicability applicability() {
        return new ToolApplicability(() -> BoundLanguages.over(new EngineWhiteboard(), null));
    }

    private static Tool tool(String name, boolean routed, Set<String> languages) {
        return new Tool() {
            @Override
            public String getName() {
                return name;
            }

            @Override
            public String getDescription() {
                return "test double";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of();
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of());
            }

            @Override
            public Set<String> languages() {
                return languages;
            }

            @Override
            public boolean routedThroughProviders() {
                return routed;
            }
        };
    }

    @Test
    void aRoutedToolWithNoAnsweringProviderAnswersNotApplicable() {
        Tool routed = tool("routed_thing", true, Set.of());
        Optional<ToolApplicability.Held> held = applicability().judge(routed, ARGUMENTS);

        assertTrue(held.isPresent(), "a routed tool with no answering provider is judged, not run");
        ToolResponse refusal = held.get().refusal(routed).orElseThrow();
        assertEquals("NOT_APPLICABLE", refusal.getError().getCode());
        assertEquals("NO_ANSWERING_LANGUAGE", ((Map<?, ?>) refusal.getData()).get("reason"));
    }

    @Test
    void aToolThatIsNotRoutedAndNamesNoLanguageIsNeverAsked() {
        Tool plain = tool("plain_thing", false, Set.of());
        assertTrue(applicability().judge(plain, ARGUMENTS).isEmpty());
    }

    @Test
    void aRoutedToolWithAnAnsweringLanguageTakesTheExistingPath() {
        Tool plain = tool("java_thing", false, Set.of("java"));
        Tool routed = tool("java_thing", true, Set.of("java"));

        Optional<ToolApplicability.Held> plainHeld = applicability().judge(plain, ARGUMENTS);
        Optional<ToolApplicability.Held> routedHeld = applicability().judge(routed, ARGUMENTS);

        assertEquals(plainHeld.isPresent(), routedHeld.isPresent());
        assertEquals(
            plainHeld.flatMap(h -> h.refusal(plain)).map(r -> r.getError().getCode()),
            routedHeld.flatMap(h -> h.refusal(routed)).map(r -> r.getError().getCode()));
    }

    /**
     * A stand-in language owning one project, the folder {@code root}, under the name "p". It answers a per-file check only when
     * {@code withDiagnostics} says so; its compile check always answers.
     */
    private static final class StandIn implements org.jawata.spi.lang.LanguageProvider {
        private final java.nio.file.Path root;
        private final boolean withDiagnostics;

        StandIn(java.nio.file.Path root, boolean withDiagnostics) {
            this.root = root;
            this.withDiagnostics = withDiagnostics;
        }

        @Override
        public String language() {
            return "standin";
        }

        @Override
        public org.jawata.spi.lang.BuildVerdict verdict(org.jawata.spi.lang.ProviderContext context) {
            return (org.jawata.spi.lang.BuildVerdict) java.lang.reflect.Proxy.newProxyInstance(
                org.jawata.spi.lang.BuildVerdict.class.getClassLoader(), new Class<?>[] {org.jawata.spi.lang.BuildVerdict.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("owned")) {
                        return org.jawata.spi.host.BuildScope.of("p");
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        }

        @Override
        public org.jawata.spi.lang.ChangePaths paths(org.jawata.spi.lang.ProviderContext context) {
            return null;
        }

        @Override
        public org.jawata.spi.lang.SymbolAnchors anchors(org.jawata.spi.lang.ProviderContext context) {
            return null;
        }

        @Override
        public Optional<org.jawata.spi.lang.TestRuntime> tests(org.jawata.spi.lang.ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Optional<org.jawata.spi.lang.LoadedWorkspace> workspace(org.jawata.spi.lang.ProviderContext context) {
            org.jawata.spi.lang.LoadedWorkspace.ProjectInfo project = new org.jawata.spi.lang.LoadedWorkspace.ProjectInfo(
                "p", root, "stand", 1, 1, 1, 0, java.time.Instant.EPOCH, "p");
            return Optional.of((org.jawata.spi.lang.LoadedWorkspace) java.lang.reflect.Proxy.newProxyInstance(
                org.jawata.spi.lang.LoadedWorkspace.class.getClassLoader(), new Class<?>[] {org.jawata.spi.lang.LoadedWorkspace.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "projects":
                            return java.util.List.of(project);
                        case "problems":
                            return java.util.List.of();
                        case "defaultProjectKey":
                            return Optional.of("p");
                        case "project":
                            return Optional.of(project);
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                }));
        }

        @Override
        public Optional<org.jawata.spi.lang.SourceDiagnostics> diagnostics(org.jawata.spi.lang.ProviderContext context) {
            return withDiagnostics ? Optional.of((org.jawata.spi.lang.SourceDiagnostics) java.lang.reflect.Proxy.newProxyInstance(
                org.jawata.spi.lang.SourceDiagnostics.class.getClassLoader(), new Class<?>[] {org.jawata.spi.lang.SourceDiagnostics.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                })) : Optional.empty();
        }
    }

    /** The context the providers are asked under: no reconciler, direct writes. */
    private static final org.jawata.spi.lang.ProviderContext CONTEXT = new org.jawata.spi.lang.ProviderContext() {
        @Override
        public org.jawata.spi.host.Reconciler reconciler() {
            return null;
        }

        @Override
        public org.jawata.spi.host.WorkspaceWrites writes() {
            return org.jawata.spi.host.WorkspaceWrites.DIRECT;
        }
    };

    /** The tool of that name as production builds it, over the board's providers. */
    private static Tool shipped(EngineWhiteboard board, String name) {
        return org.jawata.mcp.ShippedTools.neutral(org.jawata.mcp.fixtures.InertShippedTools.wiring(new org.jawata.mcp.tools.ToolRegistry()),
            org.jawata.mcp.engine.ProviderPorts.over(board, CONTEXT)).tools().stream()
            .filter(tool -> name.equals(tool.getName())).findFirst().orElseThrow();
    }

    /** The judge over the languages bound on the board now. */
    private static ToolApplicability judgeOver(EngineWhiteboard board) {
        return new ToolApplicability(() -> BoundLanguages.over(board, CONTEXT));
    }

    @Test
    void getDiagnosticsAndCompileWorkspaceApplyForAStandIn(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        java.nio.file.Path file = java.nio.file.Files.writeString(root.resolve("A.stand"), "x");
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new StandIn(root, true));
        JsonNode arguments = new ObjectMapper().createObjectNode().put("filePath", file.toString());

        Tool diagnostics = shipped(board, "get_diagnostics");
        Tool compile = shipped(board, "compile_workspace");
        assertTrue(judgeOver(board).judge(diagnostics, arguments).flatMap(held -> held.refusal(diagnostics)).isEmpty(),
            "get_diagnostics applies to a file of the stand-in's project");
        assertTrue(judgeOver(board).judge(compile, arguments).flatMap(held -> held.refusal(compile)).isEmpty(),
            "compile_workspace applies to a file of the stand-in's project");
    }

    @Test
    void getDiagnosticsAndCompileWorkspaceAreNotApplicableOnAnEmptyBoard() {
        EngineWhiteboard board = new EngineWhiteboard();

        for (String name : java.util.List.of("get_diagnostics", "compile_workspace")) {
            Tool tool = shipped(board, name);
            ToolResponse refusal = judgeOver(board).judge(tool, ARGUMENTS).orElseThrow().refusal(tool).orElseThrow();
            assertEquals("NOT_APPLICABLE", refusal.getError().getCode(), name);
            assertEquals("NO_ANSWERING_LANGUAGE", ((Map<?, ?>) refusal.getData()).get("reason"), name);
        }
    }

    @Test
    void aStandInThatAnswersNoDiagnosticsIsNotAGetDiagnosticsLanguageButIsACompileWorkspaceLanguage(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path root) {
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new StandIn(root, false));

        assertTrue(!shipped(board, "get_diagnostics").languages().contains("standin"),
            "a stand-in with no per-file check is not a get_diagnostics language");
        assertTrue(shipped(board, "compile_workspace").languages().contains("standin"),
            "a stand-in with a compile check is a compile_workspace language");
    }

    @Test
    void withTheJavaProviderBoundBothToolsRenderJava() {
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new org.jawata.mcp.java.JavaProvider(() -> null));

        assertEquals(Set.of("java"), shipped(board, "get_diagnostics").languages());
        assertEquals(Set.of("java"), shipped(board, "compile_workspace").languages());
    }
}
