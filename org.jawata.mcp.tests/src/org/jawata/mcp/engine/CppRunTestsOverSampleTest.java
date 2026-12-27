package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.jawata.cpp.CppProvider;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a M11-2: run_tests, called by name over a real C++ provider, answers the sample's three ctest cases as passed and
 * the planted circle_area failure by name; with a stand-in language holding a project beside it, run_tests and compile_workspace
 * still reach the C++ project when they are given its projectKey.
 * run_tests has no whole-project scope; a package scope with any name runs the whole ctest suite of the C++ project (CppTestRuntime ignores packages).
 */
class CppRunTestsOverSampleTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String PI_LITERAL = "3.141592653589793";

    private static final String PI_PLANTED = "3.0";

    @TempDir
    Path scratch;

    private FakeHost host;
    private JawataEngine engine;

    @BeforeEach
    void assembleOverAHostThatServesNoJava() {
        host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
    }

    @AfterEach
    void stopTheEngine() {
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    /** A copy of the sample and the project loaded in a provider of its own. */
    private record Open(CppProvider provider, LoadedWorkspace workspace, LoadedWorkspace.ProjectInfo project, Path root) {
    }

    private static Path copySample() throws IOException {
        Bundle bundle = FrameworkUtil.getBundle(CppProvider.class);
        if (bundle == null) {
            throw new IllegalStateException("the sample is read only inside the framework: CppProvider has no bundle");
        }
        Enumeration<URL> entries = bundle.findEntries("/sample", "*", true);
        if (entries == null) {
            throw new IllegalStateException("the bundle holds no /sample folder");
        }
        Path root = Files.createTempDirectory(Paths.get("/tmp"), "jawata-gate-");
        String marker = "/sample/";
        while (entries.hasMoreElements()) {
            URL url = entries.nextElement();
            String path = url.getPath();
            int at = path.indexOf(marker);
            if (at < 0) {
                continue;
            }
            String relative = path.substring(at + marker.length());
            if (relative.isEmpty() || relative.endsWith("/")) {
                continue;
            }
            Path target = root.resolve(relative);
            Files.createDirectories(target.getParent());
            try (InputStream in = url.openStream()) {
                Files.copy(in, target);
            }
        }
        return root;
    }

    /** The copy configured by cmake with Ninja, as CppTestRuntimeTest#configure does; the compile database is cmake's own. */
    private static Path configuredCopy() throws Exception {
        Path root = copySample();
        ProcessBuilder pb = new ProcessBuilder("cmake", "-S", root.toString(), "-B", root.resolve("build").toString(),
            "-G", "Ninja", "-DCMAKE_EXPORT_COMPILE_COMMANDS=ON")
            .directory(root.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.environment().put("PATH", System.getenv("PATH"));
        assertEquals(0, pb.start().waitFor(), "cmake configure of the test copy failed");
        return root;
    }

    private static Open openOn(Path root) throws Exception {
        CppProvider provider = new CppProvider();
        Reconciler reconciler = new FakeHost.Counting();
        ProviderContext ports = new ProviderContext() {
            @Override
            public Reconciler reconciler() {
                return reconciler;
            }

            @Override
            public WorkspaceWrites writes() {
                return WorkspaceWrites.DIRECT;
            }
        };
        LoadedWorkspace workspace = provider.workspace(ports).orElseThrow();
        LoadedWorkspace.ProjectInfo project = workspace.addProjectAt(root);
        return new Open(provider, workspace, project, root);
    }

    private void close(Open open) throws IOException {
        engine.whiteboard().unbindProvider(open.provider());
        open.workspace().removeProject(open.project().key());
        deleteTree(open.root());
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static Path fileOf(Path root, String relative) {
        return root.resolve(relative).toAbsolutePath().normalize();
    }

    /** A package scope over the sample: CppTestRuntime refuses it (ctest names tests, not packages), so no test runs by it. */
    private static ObjectNode wholeProjectScope() {
        ObjectNode args = JSON.createObjectNode();
        args.putObject("scope").put("kind", "package").put("packageName", "sample");
        return args;
    }

    /** The sample's three cases, one run_tests call per case (scope kind class), their rows put together as one answer's rows. */
    private Map<String, Object> threeCasesThroughTheDoor(String projectKey) throws Exception {
        List<Object> rows = new ArrayList<>();
        for (String caseName : List.of("square_area", "circle_area", "standalone_value")) {
            ObjectNode args = JSON.createObjectNode();
            args.putObject("scope").put("kind", "class").put("typeName", caseName);
            if (projectKey != null) {
                args.put("projectKey", projectKey);
            }
            var answer = engine.api().tools().callTool("run_tests", args);
            assertTrue(answer.isSuccess(), "run_tests must run the case " + caseName + "; got: " + answer.getError());
            rows.addAll((List<?>) ((Map<?, ?>) answer.getData()).get("rows"));
        }
        return Map.of("rows", rows);
    }

    private static Map<?, ?> rowAt(List<?> rows, int index) {
        return (Map<?, ?>) rows.get(index);
    }

    private static void assertTheThreeCasesPassed(Map<?, ?> data) {
        List<?> rows = (List<?>) data.get("rows");
        assertEquals(3, rows.size(), "three ctest cases: " + data);
        Set<String> names = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            names.add(String.valueOf(rowAt(rows, i).get("name")));
            assertEquals("PASSED", String.valueOf(rowAt(rows, i).get("outcome")), "row " + i + ": " + rows.get(i));
        }
        assertEquals(Set.of("square_area", "circle_area", "standalone_value"), names, "the three named cases: " + data);
    }

    /** A provider of a stand-in language: it takes its verdict, paths and anchors from the stand-in language, holds one project, and answers tests with a runtime. */
    private static final class StandInProvider implements org.jawata.spi.lang.LanguageProvider {
        private final org.jawata.standin.FakeLanguageProvider fake = new org.jawata.standin.FakeLanguageProvider();
        private final String language;
        private final org.jawata.spi.lang.TestRuntime runtime;

        StandInProvider(String language, org.jawata.spi.lang.TestRuntime runtime) {
            this.language = language;
            this.runtime = runtime;
        }

        @Override public String language() {
            return language;
        }
        @Override public org.jawata.spi.lang.BuildVerdict verdict(org.jawata.spi.lang.ProviderContext context) {
            return fake.verdict(context);
        }
        @Override public org.jawata.spi.lang.ChangePaths paths(org.jawata.spi.lang.ProviderContext context) {
            return fake.paths(context);
        }
        @Override public org.jawata.spi.lang.SymbolAnchors anchors(org.jawata.spi.lang.ProviderContext context) {
            return fake.anchors(context);
        }
        @Override public java.util.Optional<org.jawata.spi.lang.TestRuntime> tests(org.jawata.spi.lang.ProviderContext context) {
            return java.util.Optional.ofNullable(runtime);
        }
        @Override public java.util.Optional<org.jawata.spi.lang.LoadedWorkspace> workspace(org.jawata.spi.lang.ProviderContext context) {
            return java.util.Optional.of(workspaceOfOneProject());
        }
        @Override public java.util.Set<String> sourceExtensions() {
            return java.util.Set.of("x.build");
        }
    }

    /** A workspace that holds one project; the stand-in asks it nothing else. */
    private static org.jawata.spi.lang.LoadedWorkspace workspaceOfOneProject() {
        List<org.jawata.spi.lang.LoadedWorkspace.ProjectInfo> held = List.of(new org.jawata.spi.lang.LoadedWorkspace.ProjectInfo(
            "p", Path.of("/tmp/p"), "stand", 1, 1, 1, 0, Instant.EPOCH, "p"));
        return (org.jawata.spi.lang.LoadedWorkspace) java.lang.reflect.Proxy.newProxyInstance(
            org.jawata.spi.lang.LoadedWorkspace.class.getClassLoader(), new Class<?>[] {org.jawata.spi.lang.LoadedWorkspace.class},
            (proxy, method, args) -> {
                return switch (method.getName()) {
                    case "projects" -> held;
                    case "project" -> ((String) args[0]).equals("p") ? java.util.Optional.of(held.get(0)) : java.util.Optional.empty();
                    case "wasRecentlyDropped" -> java.util.Optional.empty();
                    case "scoped" -> proxy;
                    case "problems" -> List.of();
                    case "defaultProjectKey" -> java.util.Optional.of("p");
                    case "projectHoldingFile" -> Path.of(args[0].toString()).startsWith(Path.of("/tmp/p"))
                        ? java.util.Optional.of(held.get(0)) : java.util.Optional.empty();
                    default -> throw new UnsupportedOperationException("a stand-in workspace answers no " + method.getName());
                };
            });
    }

    /** A runtime that is no C++ runtime and runs nothing itself: it answers one canned passed row. */
    private static final class StandInRuntime implements org.jawata.spi.lang.TestRuntime {
        @Override public java.util.Optional<String> buildAndCheck(String projectName, org.eclipse.core.runtime.IProgressMonitor monitor) {
            return java.util.Optional.empty();
        }
        @Override public java.util.Optional<String> frameworkFor(String projectName, String requested) {
            return java.util.Optional.of("stand-in-framework");
        }
        @Override public Path workingFolder(String projectName) {
            return Path.of("/tmp");
        }
        @Override public java.util.Optional<org.jawata.spi.lang.TestTarget> testAt(Path file, int line, int column, boolean wantMethod) {
            return java.util.Optional.empty();
        }
        @Override public org.jawata.spi.lang.TestReport run(org.jawata.spi.lang.TestSelection selection, org.eclipse.core.runtime.IProgressMonitor monitor) {
            return org.jawata.spi.lang.TestReport.of(
                List.of(new org.jawata.spi.lang.TestRow("a.B#c", org.jawata.spi.lang.TestRow.Outcome.PASSED, 3, "out")),
                "tail", Map.of("canned", "yes"));
        }
    }

    @Test
    void aPackageScopeOverTheSampleAnswersTheRefusalAndRunsNoCase() throws Exception {
        Path root = configuredCopy();
        Open open = openOn(root);
        try {
            engine.whiteboard().bindProvider(open.provider());
            var answer = engine.api().tools().callTool("run_tests", wholeProjectScope());
            assertTrue(!answer.isSuccess(), "a package scope must be refused, not run; got: " + answer.getData());
            assertEquals("PRECONDITION_NOT_MET", answer.getError().getCode(), "code: " + answer.getError());
            assertEquals("ctest names tests, not packages: name the cases with scope kind class or method.",
                answer.getError().getMessage(), "the refusal sentence");
        } finally {
            close(open);
        }
    }

    @Test
    void runTestsAppliesToTheConfiguredSampleAndReportsTheThreeCasesPassed() throws Exception {
        Path root = configuredCopy();
        Open open = openOn(root);
        try {
            engine.whiteboard().bindProvider(open.provider());
            assertTheThreeCasesPassed(threeCasesThroughTheDoor(null));
        } finally {
            close(open);
        }
    }

    @Test
    void aPlantedFailureTurnsExactlyTheCircleAreaCaseRedByName() throws Exception {
        Path root = configuredCopy();
        Open open = openOn(root);
        try {
            Path sampleTests = fileOf(root, "tests/sample_tests.cpp");
            String text = Files.readString(sampleTests);
            assertTrue(text.contains(PI_LITERAL), "the sample's tests hold the pi literal to plant over");
            Files.writeString(sampleTests, text.replace(PI_LITERAL, PI_PLANTED));
            engine.whiteboard().bindProvider(open.provider());
            Map<?, ?> data = threeCasesThroughTheDoor(null);
            List<?> rows = (List<?>) data.get("rows");
            assertEquals(3, rows.size(), "three ctest cases: " + data);
            List<String> failed = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                if (!"PASSED".equals(String.valueOf(rowAt(rows, i).get("outcome")))) {
                    failed.add(String.valueOf(rowAt(rows, i).get("name")));
                }
            }
            assertEquals(List.of("circle_area"), failed, "exactly circle_area must fail: " + data);
        } finally {
            close(open);
        }
    }

    @Test
    void runTestsOverTheCppProjectWorksBesideAStandInLanguageHoldingAProject() throws Exception {
        engine.whiteboard().bindProvider(new StandInProvider("standin", new StandInRuntime()));
        Path root = configuredCopy();
        Open open = openOn(root);
        try {
            engine.whiteboard().bindProvider(open.provider());
            assertTheThreeCasesPassed(threeCasesThroughTheDoor(open.project().key()));
        } finally {
            close(open);
        }
    }

    @Test
    void compileWorkspaceOverTheCppProjectWorksBesideAStandInLanguageHoldingAProject() throws Exception {
        engine.whiteboard().bindProvider(new StandInProvider("standin", new StandInRuntime()));
        Path root = configuredCopy();
        Open open = openOn(root);
        try {
            engine.whiteboard().bindProvider(open.provider());
            ObjectNode args = JSON.createObjectNode();
            args.put("projectKey", open.project().key());
            var answer = engine.api().tools().callTool("compile_workspace", args);
            assertTrue(answer.isSuccess(), "compile_workspace with the C++ projectKey must apply beside the stand-in; got: " + answer.getError());
            Map<?, ?> data = (Map<?, ?>) answer.getData();
            assertTrue(data.get("errorCount") instanceof Number n && n.intValue() == 0,
                "the clean sample has errorCount 0; got: " + data.get("errorCount") + " in " + data);
            assertTrue(!data.containsKey("couldNotCompile"), "no project may be named as not compiled: " + data);
        } finally {
            close(open);
        }
    }
}
