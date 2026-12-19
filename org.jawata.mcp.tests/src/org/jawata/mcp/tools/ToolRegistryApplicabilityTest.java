package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.access.AccessCheck;
import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.EngineStateStandIn;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.engine.ProjectLoadingState;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i, R1.1 step 5.4-4: the one check of whether a tool applies, at its place in the registry's dispatch. Each case counts how
 * often the tool's body ran, because the claim is that a refused call never reaches it. A hand-built registry with stand-in tools; no
 * engine.
 */
class ToolRegistryApplicabilityTest {

    private static final ObjectMapper OM = new ObjectMapper();
    private static final JsonNode NO_ARGUMENTS = OM.createObjectNode();

    private final AtomicInteger executed = new AtomicInteger();

    @BeforeEach
    void noEngine() {
        EngineStateStandIn.reset();
    }

    @AfterEach
    void noEngineAgain() {
        EngineStateStandIn.reset();
    }

    private ToolRegistry registryWith(String name, Set<String> languages, boolean requiresProject) {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return name;
            }
            @Override public String getDescription() {
                return "a counting stand-in for a tool of the languages " + languages;
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public Set<String> languages() {
                return languages;
            }
            @Override public boolean requiresProject() {
                return requiresProject;
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                executed.incrementAndGet();
                return ToolResponse.success(Map.of("ran", true));
            }
        });
        return registry;
    }

    /** A workspace that holds the given projects; the verdict asks nothing else of it. */
    private static LoadedWorkspace workspaceOf(ProjectInfo... projects) {
        List<ProjectInfo> held = List.of(projects);
        return (LoadedWorkspace) Proxy.newProxyInstance(LoadedWorkspace.class.getClassLoader(), new Class<?>[] {LoadedWorkspace.class},
            (proxy, method, args) -> {
                if (method.getName().equals("projects")) {
                    return held;
                }
                throw new UnsupportedOperationException("a stand-in workspace answers only projects(), not " + method.getName());
            });
    }

    /** The bound languages built the way production builds them: one stand-in provider per bound, its build files as its extensions. */
    private static BoundLanguages boundLanguages(List<BoundLanguages.Bound> bounds) {
        EngineWhiteboard board = new EngineWhiteboard();
        for (BoundLanguages.Bound bound : bounds) {
            board.bindProvider(new StandProvider(bound.language(), bound.workspace(), bound.buildFiles()));
        }
        return BoundLanguages.over(board, null);
    }

    /** A language provider that answers only its language, its workspace and its source extensions. */
    private static final class StandProvider implements LanguageProvider {
        private final String language;
        private final LoadedWorkspace workspace;
        private final Set<String> extensions;

        StandProvider(String language, LoadedWorkspace workspace, Set<String> extensions) {
            this.language = language;
            this.workspace = workspace;
            this.extensions = extensions;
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
        public Set<String> sourceExtensions() {
            return extensions;
        }
    }

    private static BoundLanguages boundWithAProject(String language) {
        ProjectInfo project = new ProjectInfo("p", Path.of("/tmp/p"), "stand", 1, 1, 1, 0, Instant.EPOCH, "p");
        return boundLanguages(List.of(new BoundLanguages.Bound(language, workspaceOf(project), Set.of("x.build"))));
    }

    private static BoundLanguages boundWithNone() {
        return boundLanguages(List.of());
    }

    private static String codeOf(ToolResponse response) {
        return response.getError() == null ? null : response.getError().getCode();
    }

    @Test
    @DisplayName("a tool of language x, called where no project of x is bound, answers NOT_APPLICABLE with the verdict's data, and its body never runs")
    void aToolOfAnUnboundLanguageIsRefusedAndNeverRuns() throws Exception {
        ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);
        registry.setLanguages(ToolRegistryApplicabilityTest::boundWithNone);

        ToolResponse response = registry.callTool("x_tool", NO_ARGUMENTS);

        Map<?, ?> data = (Map<?, ?>) response.getData();
        assertAll(
            () -> assertFalse(response.isSuccess()),
            () -> assertEquals("NOT_APPLICABLE", codeOf(response)),
            () -> assertNotNull(data, "THE CLAIM: the refusal carries the verdict's data"),
            () -> assertEquals(List.of("x"), data.get("toolLanguages")),
            () -> assertEquals(List.of(), data.get("languagesHere")),
            () -> assertEquals("NO_PROJECT_OF_LANGUAGE", String.valueOf(data.get("reason"))),
            () -> assertEquals(0, executed.get(), "a refused call must not reach the tool"));
    }

    @Test
    @DisplayName("the same tool, with a project of language x bound, runs")
    void aToolOfABoundLanguageWithAProjectRuns() throws Exception {
        ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);
        registry.setLanguages(() -> boundWithAProject("x"));

        ToolResponse response = registry.callTool("x_tool", NO_ARGUMENTS);

        assertAll(() -> assertTrue(response.isSuccess(), String.valueOf(response.getError())), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("a tool with no language is never asked about: the supplier is not called, and the tool runs")
    void aToolWithNoLanguageNeverCallsTheSupplier() throws Exception {
        ToolRegistry registry = registryWith("any_tool", Set.of(), true);
        AtomicInteger asked = new AtomicInteger();
        registry.setLanguages(() -> {
            asked.incrementAndGet();
            return boundWithNone();
        });

        ToolResponse response = registry.callTool("any_tool", NO_ARGUMENTS);

        assertAll(() -> assertTrue(response.isSuccess()), () -> assertEquals(0, asked.get()), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("a tool of language x that needs no project runs with no project, and the supplier is not called")
    void aToolThatNeedsNoProjectRunsWithNone() throws Exception {
        ToolRegistry registry = registryWith("x_free", Set.of("x"), false);
        AtomicInteger asked = new AtomicInteger();
        registry.setLanguages(() -> {
            asked.incrementAndGet();
            return boundWithNone();
        });

        ToolResponse response = registry.callTool("x_free", NO_ARGUMENTS);

        assertAll(() -> assertTrue(response.isSuccess()), () -> assertEquals(0, asked.get()), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("with no setLanguages call the tool runs: no check is installed, none is made")
    void withoutTheCheckTheToolRuns() throws Exception {
        ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);

        ToolResponse response = registry.callTool("x_tool", NO_ARGUMENTS);

        assertAll(() -> assertTrue(response.isSuccess()), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("a NOT_APPLICABLE answer leaves no in-flight ticket open")
    void aRefusalLeavesNoTicketOpen() throws Exception {
        ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);
        registry.setLanguages(ToolRegistryApplicabilityTest::boundWithNone);

        ToolResponse response = registry.callTool("x_tool", NO_ARGUMENTS);

        assertAll(
            () -> assertEquals("NOT_APPLICABLE", codeOf(response)),
            () -> assertTrue(registry.inFlight().outstanding(0).isEmpty(), "a refusal returned after the ticket was taken would leave a false hang"));
    }

    @Test
    @DisplayName("an access check that refuses the call answers ACCESS_DENIED, not NOT_APPLICABLE, with no project")
    void theAccessCheckAnswersBeforeTheApplicabilityCheck() throws Exception {
        Path root = Files.createTempDirectory("jawata-registry-applicability-").toRealPath();
        try {
            Path inside = Files.createDirectories(root.resolve("home").resolve("project"));
            Path policy = root.resolve("access-policy.json");
            Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
            ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);
            registry.setAccessCheck(new AccessCheck(policy, session -> List.of(inside), root.resolve("home"), root.resolve("scratch")));
            registry.setLanguages(ToolRegistryApplicabilityTest::boundWithNone);
            JsonNode outside = OM.readTree("{\"file_path\":" + OM.writeValueAsString(root.resolve("elsewhere").toString()) + "}");

            ToolResponse response = registry.callTool("x_tool", outside);

            assertAll(() -> assertEquals("ACCESS_DENIED", codeOf(response)), () -> assertEquals(0, executed.get()));
        } finally {
            try (var walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    @DisplayName("LOADING, with no project, answers PROJECT_LOADING and the tool never runs")
    void loadingWithNoProjectAnswersLoading() throws Exception {
        EngineStateStandIn.stand(ProjectLoadingState.LOADING, null);
        ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);
        registry.setLanguages(ToolRegistryApplicabilityTest::boundWithNone);

        ToolResponse response = registry.callTool("x_tool", NO_ARGUMENTS);

        assertAll(() -> assertEquals("PROJECT_LOADING", codeOf(response)), () -> assertEquals(0, executed.get()));
    }

    @Test
    @DisplayName("FAILED with an error text, with no project, answers PROJECT_LOAD_FAILED carrying that text")
    void failedWithNoProjectAnswersTheFailureWithItsText() throws Exception {
        EngineStateStandIn.stand(ProjectLoadingState.FAILED, "Maven resolution failed");
        ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);
        registry.setLanguages(ToolRegistryApplicabilityTest::boundWithNone);

        ToolResponse response = registry.callTool("x_tool", NO_ARGUMENTS);

        assertAll(
            () -> assertEquals("PROJECT_LOAD_FAILED", codeOf(response)),
            () -> assertTrue(response.getError().getMessage().contains("Maven resolution failed"), response.getError().getMessage()),
            () -> assertEquals(0, executed.get()));
    }

    @Test
    @DisplayName("a supplier that throws lets the tool run: the tool's own gate still answers")
    void aSupplierThatThrowsLetsTheToolRun() throws Exception {
        ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);
        registry.setLanguages(() -> {
            throw new IllegalStateException("the providers cannot be read");
        });

        ToolResponse response = registry.callTool("x_tool", NO_ARGUMENTS);

        assertAll(() -> assertTrue(response.isSuccess(), String.valueOf(response.getError())), () -> assertEquals(1, executed.get()));
    }

    /** A registry whose one language x is bound with one project at the given root. */
    private ToolRegistry registryBoundAt(Path root) {
        ToolRegistry registry = registryWith("x_tool", Set.of("x"), true);
        ProjectInfo project = new ProjectInfo("p", root, "stand", 1, 1, 1, 0, Instant.EPOCH, "p");
        registry.setLanguages(() -> boundLanguages(List.of(new BoundLanguages.Bound("x", workspaceOf(project), Set.of("x.build")))));
        return registry;
    }

    @Test
    @DisplayName("an existing file outside the project's root is refused with its place and never runs")
    void aFileOutsideTheProjectIsRefusedAndNeverRuns() throws Exception {
        Path root = java.nio.file.Files.createTempDirectory("app");
        Path outside = java.nio.file.Files.createFile(java.nio.file.Files.createTempDirectory("elsewhere").resolve("Scratch.java"));
        ToolResponse response = registryBoundAt(root).callTool("x_tool", OM.createObjectNode().put("filePath", outside.toString()));
        JsonNode data = OM.valueToTree(response).path("data");
        assertAll(() -> org.junit.jupiter.api.Assertions.assertFalse(response.isSuccess()),
            () -> assertEquals("OUTSIDE_EVERY_PROJECT_OF_LANGUAGE", data.path("reason").asText()),
            () -> assertEquals(outside.toString(), data.path("place").asText()),
            () -> assertEquals(0, executed.get()));
    }

    @Test
    @DisplayName("an existing file inside the project's root runs")
    void aFileInsideTheProjectRuns() throws Exception {
        Path root = java.nio.file.Files.createTempDirectory("app");
        Path inside = java.nio.file.Files.createFile(root.resolve("Scratch.java"));
        ToolResponse response = registryBoundAt(root).callTool("x_tool", OM.createObjectNode().put("filePath", inside.toString()));
        assertAll(() -> assertTrue(response.isSuccess(), String.valueOf(response.getError())), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("a symbol without a position beside an outside file runs: the request is about the symbol")
    void aSymbolWithoutPositionOverAnOutsideFileRuns() throws Exception {
        Path root = java.nio.file.Files.createTempDirectory("app");
        Path outside = java.nio.file.Files.createFile(java.nio.file.Files.createTempDirectory("elsewhere").resolve("Scratch.java"));
        com.fasterxml.jackson.databind.node.ObjectNode arguments = OM.createObjectNode().put("symbol", "a.B").put("filePath", outside.toString());
        ToolResponse response = registryBoundAt(root).callTool("x_tool", arguments);
        assertAll(() -> assertTrue(response.isSuccess(), String.valueOf(response.getError())), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("a symbol with a line and a column beside an outside file is refused: the position makes the file the subject")
    void aSymbolWithPositionOverAnOutsideFileIsRefused() throws Exception {
        Path root = java.nio.file.Files.createTempDirectory("app");
        Path outside = java.nio.file.Files.createFile(java.nio.file.Files.createTempDirectory("elsewhere").resolve("Scratch.java"));
        com.fasterxml.jackson.databind.node.ObjectNode arguments = OM.createObjectNode().put("symbol", "a.B")
            .put("filePath", outside.toString()).put("line", 1).put("column", 2);
        ToolResponse response = registryBoundAt(root).callTool("x_tool", arguments);
        assertAll(() -> org.junit.jupiter.api.Assertions.assertFalse(response.isSuccess()), () -> assertEquals(0, executed.get()));
    }

    @Test
    @DisplayName("an outside path that does not exist runs: the file is not judged, the tool's own gate answers FILE_NOT_FOUND")
    void aMissingOutsideFileRuns() throws Exception {
        Path root = java.nio.file.Files.createTempDirectory("app");
        Path missing = java.nio.file.Files.createTempDirectory("elsewhere").resolve("Missing.java");
        ToolResponse response = registryBoundAt(root).callTool("x_tool", OM.createObjectNode().put("filePath", missing.toString()));
        assertAll(() -> assertTrue(response.isSuccess(), String.valueOf(response.getError())), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("a relative filePath runs: it names no place")
    void aRelativeFilePathRuns() throws Exception {
        Path root = java.nio.file.Files.createTempDirectory("app");
        ToolResponse response = registryBoundAt(root).callTool("x_tool", OM.createObjectNode().put("filePath", "relative/Scratch.java"));
        assertAll(() -> assertTrue(response.isSuccess(), String.valueOf(response.getError())), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("the folder above the project's root runs: it holds the project")
    void theFolderAboveTheProjectRootRuns() throws Exception {
        Path root = java.nio.file.Files.createTempDirectory("app");
        ToolResponse response = registryBoundAt(root).callTool("x_tool", OM.createObjectNode().put("filePath", root.getParent().toString()));
        assertAll(() -> assertTrue(response.isSuccess(), String.valueOf(response.getError())), () -> assertEquals(1, executed.get()));
    }

    // ---- 5.4-6: meta.searched on a successful answer of a read-only language tool ----

    /** A registry with one stand-in tool of the given name and languages, whose body answers what the supplier gives. */
    private ToolRegistry registryAnswering(String name, Set<String> languages, java.util.function.Supplier<ToolResponse> answer) {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return name;
            }
            @Override public String getDescription() {
                return "a stand-in tool that answers what it is told";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public Set<String> languages() {
                return languages;
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                executed.incrementAndGet();
                return answer.get();
            }
        });
        return registry;
    }

    /** The language bound with one project for each key, in the order given. */
    private static BoundLanguages boundWithProjects(String language, String... keys) {
        ProjectInfo[] projects = new ProjectInfo[keys.length];
        for (int i = 0; i < keys.length; i++) {
            projects[i] = new ProjectInfo(keys[i], Path.of("/tmp/" + keys[i]), "stand", 1, 1, 1, 0, Instant.EPOCH, keys[i]);
        }
        return boundLanguages(List.of(new BoundLanguages.Bound(language, workspaceOf(projects), Set.of("x.build"))));
    }

    private static JsonNode searchedOf(ToolResponse response) {
        return OM.valueToTree(response).path("meta").path("searched");
    }

    private static ToolResponse noMatches() {
        return ToolResponse.success(Map.of("matches", List.of()));
    }

    @Test
    @DisplayName("a read-only tool of language x over one bound project p1 answers success with meta.searched.x.projects [p1]")
    void aReadOnlyToolStampsTheProjectItSearched() throws Exception {
        ToolRegistry registry = registryAnswering("get_things", Set.of("x"), ToolRegistryApplicabilityTest::noMatches);
        registry.setLanguages(() -> boundWithProjects("x", "p1"));

        ToolResponse response = registry.callTool("get_things", NO_ARGUMENTS);

        JsonNode projects = searchedOf(response).path("x").path("projects");
        assertAll(
            () -> assertTrue(response.isSuccess(), String.valueOf(response.getError())),
            () -> assertEquals(1, projects.size(), searchedOf(response).toString()),
            () -> assertEquals("p1", projects.path(0).asText()));
    }

    @Test
    @DisplayName("the same with projectKey p1 given among two bound projects p1 and p2 carries p1 only")
    void aProjectKeyNarrowsWhatWasSearched() throws Exception {
        ToolRegistry registry = registryAnswering("get_things", Set.of("x"), ToolRegistryApplicabilityTest::noMatches);
        registry.setLanguages(() -> boundWithProjects("x", "p1", "p2"));

        ToolResponse response = registry.callTool("get_things", OM.createObjectNode().put("projectKey", "p1"));

        JsonNode projects = searchedOf(response).path("x").path("projects");
        assertAll(
            () -> assertEquals(1, projects.size(), searchedOf(response).toString()),
            () -> assertEquals("p1", projects.path(0).asText()));
    }

    @Test
    @DisplayName("with two bound projects and no projectKey both are named")
    void withNoProjectKeyEveryBoundProjectIsNamed() throws Exception {
        ToolRegistry registry = registryAnswering("get_things", Set.of("x"), ToolRegistryApplicabilityTest::noMatches);
        registry.setLanguages(() -> boundWithProjects("x", "p1", "p2"));

        ToolResponse response = registry.callTool("get_things", NO_ARGUMENTS);

        JsonNode projects = searchedOf(response).path("x").path("projects");
        assertAll(() -> assertEquals(2, projects.size(), searchedOf(response).toString()), () -> assertEquals("p2", projects.path(1).asText()));
    }

    @Test
    @DisplayName("with 25 bound projects the entry is projectCount 25 and projects 'all loaded'")
    void aWorkspaceOfManyProjectsIsCounted() throws Exception {
        String[] keys = new String[25];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = "p" + i;
        }
        ToolRegistry registry = registryAnswering("get_things", Set.of("x"), ToolRegistryApplicabilityTest::noMatches);
        registry.setLanguages(() -> boundWithProjects("x", keys));

        ToolResponse response = registry.callTool("get_things", NO_ARGUMENTS);

        JsonNode entry = searchedOf(response).path("x");
        assertAll(
            () -> assertEquals(25, entry.path("projectCount").asInt(), searchedOf(response).toString()),
            () -> assertEquals("all loaded", entry.path("projects").asText()));
    }

    @Test
    @DisplayName("a tool whose name is not read-only (outside READ_ONLY_NAMES and READ_ONLY_PREFIXES) carries no meta.searched")
    void aToolThatIsNotReadOnlyIsNotStamped() throws Exception {
        ToolRegistry registry = registryAnswering("change_things", Set.of("x"), ToolRegistryApplicabilityTest::noMatches);
        registry.setLanguages(() -> boundWithProjects("x", "p1"));

        ToolResponse response = registry.callTool("change_things", NO_ARGUMENTS);

        assertAll(() -> assertTrue(response.isSuccess()), () -> assertTrue(searchedOf(response).isMissingNode(), searchedOf(response).toString()));
    }

    @Test
    @DisplayName("a read-only-named tool whose body answers an error carries no meta.searched")
    void aReadOnlyToolThatFailedIsNotStamped() throws Exception {
        ToolRegistry registry = registryAnswering("get_things", Set.of("x"), () -> ToolResponse.error("SYMBOL_NOT_FOUND", "no such symbol", "look again"));
        registry.setLanguages(() -> boundWithProjects("x", "p1"));

        ToolResponse response = registry.callTool("get_things", NO_ARGUMENTS);

        assertAll(
            () -> assertFalse(response.isSuccess()),
            () -> assertEquals(1, executed.get(), "the body must have run, so the missing stamp is the registry's choice"),
            () -> assertTrue(searchedOf(response).isMissingNode(), searchedOf(response).toString()));
    }

    @Test
    @DisplayName("a read-only-named tool with no languages carries no meta.searched, and the supplier of the bound languages is never asked")
    void aReadOnlyToolWithNoLanguageIsNotStamped() throws Exception {
        ToolRegistry registry = registryAnswering("get_things", Set.of(), ToolRegistryApplicabilityTest::noMatches);
        AtomicInteger asked = new AtomicInteger();
        registry.setLanguages(() -> {
            asked.incrementAndGet();
            return boundWithProjects("x", "p1");
        });

        ToolResponse response = registry.callTool("get_things", NO_ARGUMENTS);

        assertAll(
            () -> assertTrue(response.isSuccess()),
            () -> assertEquals(0, asked.get(), "a tool with no language is never asked about, neither for a refusal nor for the stamp"),
            () -> assertTrue(searchedOf(response).isMissingNode(), searchedOf(response).toString()));
    }

    @Test
    @DisplayName("a refusal (NOT_APPLICABLE) of a read-only-named tool carries no meta.searched")
    void aRefusalIsNotStamped() throws Exception {
        ToolRegistry registry = registryAnswering("get_things", Set.of("x"), ToolRegistryApplicabilityTest::noMatches);
        registry.setLanguages(ToolRegistryApplicabilityTest::boundWithNone);

        ToolResponse response = registry.callTool("get_things", NO_ARGUMENTS);

        assertAll(
            () -> assertEquals("NOT_APPLICABLE", codeOf(response)),
            () -> assertTrue(searchedOf(response).isMissingNode(), searchedOf(response).toString()));
    }
}
