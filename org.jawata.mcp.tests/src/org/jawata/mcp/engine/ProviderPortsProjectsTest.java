package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.engine.ProviderPortsByPlaceTest.Stand;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.jawata.spi.host.HostWorkspace;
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

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 35a M8 slice D2a: the {@code projects} port of {@link ProviderPorts} reads every bound language's workspace as one,
 * so the project list, add and remove and health_check see the projects of Java and C++ together, while the old
 * {@code workspace} port keeps its one-language answer.
 */
class ProviderPortsProjectsTest {

    private static final ObjectMapper OM = new ObjectMapper();

    @TempDir
    Path scratch;

    /** A language that names one build file and holds a given workspace; its other ports answer nothing. */
    static final class Named implements LanguageProvider {
        final String language;
        final LoadedWorkspace workspace;
        final String buildFile;

        Named(String language, LoadedWorkspace workspace, String buildFile) {
            this.language = language;
            this.workspace = workspace;
            this.buildFile = buildFile;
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
            return Optional.ofNullable(workspace);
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
            return Set.of(buildFile);
        }
    }

    /** A workspace that holds the given projects and records every root it is asked to add. */
    static LoadedWorkspace recording(List<Path> added, LoadedWorkspace.ProjectInfo... projects) {
        return (LoadedWorkspace) Proxy.newProxyInstance(LoadedWorkspace.class.getClassLoader(),
            new Class<?>[] {LoadedWorkspace.class}, (proxy, method, args) -> switch (method.getName()) {
                case "projects" -> List.of(projects);
                case "project" -> Arrays.stream(projects).filter(p -> p.key().equals(args[0])).findFirst();
                case "addProjectAt" -> {
                    added.add((Path) args[0]);
                    yield null;
                }
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "recording workspace";
                default -> null;
            });
    }

    private Path root(String name) throws IOException {
        return Files.createDirectories(scratch.resolve(name));
    }

    private static List<String> keys(EngineWhiteboard board) {
        return ProviderPorts.over(board, ProviderPortsByPlaceTest.CONTEXT).projects().get().projects().stream()
            .map(LoadedWorkspace.ProjectInfo::key)
            .toList();
    }

    @Test
    void theProjectsPortListsTheProjectsOfTwoLoadedProviders() throws IOException {
        Stand a = new Stand("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", root("a"))), true);
        Stand b = new Stand("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("b", root("b"))), true);

        assertEquals(List.of("a", "b"), keys(ProviderPortsByPlaceTest.board(a, b)));
        assertEquals(List.of("b", "a"), keys(ProviderPortsByPlaceTest.board(b, a)));
    }

    @Test
    void theProjectsPortOfOneProviderIsThatProvidersWorkspaceItself() throws IOException {
        LoadedWorkspace ws = BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", root("a")));
        Stand a = new Stand("a", ws, true);

        assertSame(ws, ProviderPorts.over(ProviderPortsByPlaceTest.board(a), ProviderPortsByPlaceTest.CONTEXT).projects().get());
    }

    @Test
    void theProjectsPortWithNoWorkspaceAnswerHoldsNoProjectAndRefusesAnAdd() throws Exception {
        Stand a = new Stand("a", null, true);
        Stand b = new Stand("b", null, true);
        LoadedWorkspace projects = ProviderPorts.over(ProviderPortsByPlaceTest.board(a, b), ProviderPortsByPlaceTest.CONTEXT).projects().get();
        Path folder = root("added");

        assertTrue(projects.projects().isEmpty());
        boolean refused = false;
        try {
            projects.addProjectAt(folder);
        } catch (IllegalStateException expected) {
            refused = true;
        }
        assertTrue(refused);
    }

    @Test
    void theProjectsPortRoutesAnAddByTheFoldersBuildFile() throws Exception {
        List<Path> addedA = new ArrayList<>();
        List<Path> addedB = new ArrayList<>();
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new Named("a", recording(addedA), "a.build"));
        board.bindProvider(new Named("b", recording(addedB), "b.build"));
        Path folder = root("folder");
        Files.writeString(folder.resolve("b.build"), "");

        ProviderPorts.over(board, ProviderPortsByPlaceTest.CONTEXT).projects().get().addProjectAt(folder);

        assertEquals(List.of(), addedA);
        assertEquals(List.of(folder), addedB);
    }

    @Test
    void aProjectToolOverTheProjectsPortListsBothLanguagesProjects() throws IOException {
        Stand a = new Stand("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("alpha", root("alpha"))), true);
        Stand b = new Stand("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("beta", root("beta"))), true);
        ProviderPorts ports = ProviderPorts.over(ProviderPortsByPlaceTest.board(a, b), ProviderPortsByPlaceTest.CONTEXT);
        HostWorkspace owns = (HostWorkspace) Proxy.newProxyInstance(HostWorkspace.class.getClassLoader(),
            new Class<?>[] {HostWorkspace.class}, (proxy, method, args) -> switch (method.getName()) {
                case "ownsWorkspace" -> true;
                case "folders" -> List.of();
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> null;
            });

        ToolResponse r = new ProjectTool(ports.projects(), owns).execute(OM.createObjectNode().put("action", "list"));

        assertTrue(r.isSuccess(), String.valueOf(r.getError()));
        String data = String.valueOf(r.getData());
        assertTrue(data.contains("alpha") && data.contains("beta"), data);
    }

    @Test
    void diagnosticsStillAnswersTheProviderThatDeclaresThem() throws IOException {
        Stand a = new Stand("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("a", root("a"))), true);
        Stand b = new Stand("b", BoundLanguagesTest.workspace(BoundLanguagesTest.project("b", root("b"))), false);

        ProviderPorts ports = ProviderPorts.over(ProviderPortsByPlaceTest.board(a, b), ProviderPortsByPlaceTest.CONTEXT);

        assertSame(a.diagnostics, ports.diagnostics().get());
    }
}
