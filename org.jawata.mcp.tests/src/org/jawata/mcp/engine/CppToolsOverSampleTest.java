package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.Enumeration;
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

/**
 * Sprint 35a M10b-8 piece B: the engine's two diagnostic tools, get_diagnostics and compile_workspace, called by name over a real
 * C++ provider bound beside the engine, answer the planted error of the sample's square.cpp and no error on a clean copy.
 */
class CppToolsOverSampleTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String PLANTED = "int broken = \"text\";";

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

    /** A copy of the sample, its compile database written, and the project loaded in a provider of its own. */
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
        Path root = Files.createTempDirectory("jawata-gate-").toRealPath();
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
        writeCompileDatabase(root);
        return root;
    }

    /** The compile database, written by hand as SampleCopy#writeCompileDatabase does: no cmake, no ninja. */
    private static void writeCompileDatabase(Path root) throws IOException {
        Path build = root.resolve("build");
        List<String> sources = List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp", "src/standalone.cpp",
            "tests/sample_tests.cpp");
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.node.ArrayNode entries = mapper.createArrayNode();
        for (String source : sources) {
            String file = root.resolve(source).toString();
            com.fasterxml.jackson.databind.node.ObjectNode entry = mapper.createObjectNode();
            entry.put("directory", build.toString());
            entry.put("file", file);
            entry.put("command", "c++ -std=c++20 -I" + root.resolve("include") + " -c " + file);
            entries.add(entry);
        }
        Files.createDirectories(build);
        Files.writeString(build.resolve("compile_commands.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(entries) + "\n");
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

    /** The 0-based line of the planted error in square.cpp, the base the tool's rows use. */
    private static int plantedLineOf(Path square) throws IOException {
        int at = Files.readAllLines(square).indexOf(PLANTED);
        assertTrue(at >= 0, "the planted line is in square.cpp");
        return at;
    }

    private static boolean isNumber(Object value, int expected) {
        return value instanceof Number n && n.intValue() == expected;
    }

    @Test
    void getDiagnosticsAppliesToTheSampleAndAnswersThePlantedSquareError() throws Exception {
        Path root = copySample();
        Open open = openOn(root);
        try {
            Path square = fileOf(root, "src/square.cpp");
            Files.writeString(square, Files.readString(square) + "\n" + PLANTED + "\n");
            int planted = plantedLineOf(square);
            engine.whiteboard().bindProvider(open.provider());
            JsonNode arguments = JSON.createObjectNode().put("filePath", square.toString());
            var answer = engine.api().tools().callTool("get_diagnostics", arguments);
            assertTrue(answer.isSuccess(), "get_diagnostics must apply to square.cpp; got: " + answer.getError());
            Map<?, ?> data = (Map<?, ?>) answer.getData();
            List<?> rows = (List<?>) data.get("diagnostics");
            boolean hasPlanted = rows.stream().anyMatch(o -> o instanceof Map<?, ?> d
                && "error".equals(d.get("severity")) && isNumber(d.get("line"), planted));
            assertTrue(hasPlanted, "no error row at the planted line " + planted + " in " + rows);
        } finally {
            close(open);
        }
    }

    @Test
    void getDiagnosticsOnTheCleanStandaloneUnitAnswersNoErrorRow() throws Exception {
        Path root = copySample();
        Open open = openOn(root);
        try {
            engine.whiteboard().bindProvider(open.provider());
            Path standalone = fileOf(root, "src/standalone.cpp");
            JsonNode arguments = JSON.createObjectNode().put("filePath", standalone.toString());
            var answer = engine.api().tools().callTool("get_diagnostics", arguments);
            assertTrue(answer.isSuccess(), "get_diagnostics must apply to standalone.cpp; got: " + answer.getError());
            Map<?, ?> data = (Map<?, ?>) answer.getData();
            List<?> rows = (List<?>) data.get("diagnostics");
            boolean hasError = rows.stream().anyMatch(o -> o instanceof Map<?, ?> d && "error".equals(d.get("severity")));
            assertTrue(!hasError, "standalone.cpp must carry no error row; got: " + rows);
        } finally {
            close(open);
        }
    }

    @Test
    void getDiagnosticsOnAHeaderNamesNoRowOfAnotherFileWhileTheUnitKeepsItsError() throws Exception {
        Path root = copySample();
        Open open = openOn(root);
        try {
            Path circle = fileOf(root, "src/circle.cpp");
            Path shape = fileOf(root, "include/geometry/shape.hpp");
            Files.writeString(circle, Files.readString(circle) + "\nint planted = undeclared_name;\n");
            engine.whiteboard().bindProvider(open.provider());
            var headerAnswer = engine.api().tools().callTool("get_diagnostics", JSON.createObjectNode().put("filePath", shape.toString()));
            assertTrue(headerAnswer.isSuccess(), "get_diagnostics must apply to shape.hpp; got: " + headerAnswer.getError());
            List<?> headerRows = (List<?>) ((Map<?, ?>) headerAnswer.getData()).get("diagnostics");
            boolean otherFile = headerRows.stream().anyMatch(o -> o instanceof Map<?, ?> d
                && !String.valueOf(d.get("filePath")).endsWith("geometry/shape.hpp"));
            boolean leaked = headerRows.stream().anyMatch(o -> o instanceof Map<?, ?> d
                && (String.valueOf(d.get("message")).contains("undeclared") || String.valueOf(d.get("message")).contains("cstddef")));
            assertTrue(!otherFile, "shape.hpp answers a row of another file: " + headerRows);
            assertTrue(!leaked, "shape.hpp answers an undeclared or cstddef row: " + headerRows);
            var unitAnswer = engine.api().tools().callTool("get_diagnostics", JSON.createObjectNode().put("filePath", circle.toString()));
            assertTrue(unitAnswer.isSuccess(), "get_diagnostics must apply to circle.cpp; got: " + unitAnswer.getError());
            List<?> unitRows = (List<?>) ((Map<?, ?>) unitAnswer.getData()).get("diagnostics");
            assertTrue(unitRows.stream().anyMatch(o -> o instanceof Map<?, ?> d && "error".equals(d.get("severity"))),
                "circle.cpp lost its error row: " + unitRows);
        } finally {
            close(open);
        }
    }

    @Test
    void searchSymbolsFindsTheAreaOfShapeAtItsPosition() throws Exception {
        Path root = copySample();
        Open open = openOn(root);
        try {
            engine.whiteboard().bindProvider(open.provider());
            var answer = engine.api().tools().callTool("search_symbols", JSON.createObjectNode().put("query", "area"));
            for (int i = 0; i < 300 && (!answer.isSuccess() || (answer.getData() instanceof Map<?, ?> m && m.get("results") instanceof List<?> l && l.isEmpty())); i++) {
                Thread.sleep(100);
                answer = engine.api().tools().callTool("search_symbols", JSON.createObjectNode().put("query", "area"));
            }
            assertTrue(answer.isSuccess(), "search_symbols must answer for area; got: " + answer.getError());
            List<?> rows = (List<?>) ((Map<?, ?>) answer.getData()).get("results");
            assertTrue(!rows.isEmpty(), "search_symbols answered no row for area");
            boolean found = rows.stream().anyMatch(o -> o instanceof Map<?, ?> r
                && String.valueOf(r.get("filePath")).endsWith("geometry/shape.hpp")
                && isNumber(r.get("line"), 10) && isNumber(r.get("column"), 19));
            assertTrue(found, "no row for area at shape.hpp line 10 column 19 in " + rows);
        } finally {
            close(open);
        }
    }

    @Test
    void findReferencesOfAreaAtShapeNamesAReferenceInReportCpp() throws Exception {
        Path root = copySample();
        Open open = openOn(root);
        try {
            engine.whiteboard().bindProvider(open.provider());
            Path shape = fileOf(root, "include/geometry/shape.hpp");
            JsonNode arguments = JSON.createObjectNode().put("kind", "references").put("filePath", shape.toString()).put("line", 10).put("column", 19);
            var answer = engine.api().tools().callTool("find_references", arguments);
            for (int i = 0; i < 300 && (!answer.isSuccess() || (answer.getData() instanceof Map<?, ?> m && m.get("references") instanceof List<?> l && l.stream().noneMatch(o -> o instanceof Map<?, ?> r && String.valueOf(r.get("filePath")).endsWith("report.cpp")))); i++) {
                Thread.sleep(100);
                answer = engine.api().tools().callTool("find_references", arguments);
            }
            assertTrue(answer.isSuccess(), "find_references must answer for area at shape.hpp; got: " + answer.getError());
            List<?> rows = (List<?>) ((Map<?, ?>) answer.getData()).get("references");
            assertTrue(!rows.isEmpty(), "find_references answered no reference row for area");
            boolean inReport = rows.stream().anyMatch(o -> o instanceof Map<?, ?> r
                && String.valueOf(r.get("filePath")).endsWith("report.cpp"));
            assertTrue(inReport, "no reference row in report.cpp for area at shape.hpp: " + rows);
        } finally {
            close(open);
        }
    }

    /** Every row of the answer's diagnostics, one line each, for a failing assertion's message (measurement only). */
    private static String diagnosticRows(Map<?, ?> data) {
        if (!(data.get("diagnostics") instanceof List<?> rows)) {
            return "\nno diagnostics list";
        }
        StringBuilder text = new StringBuilder();
        for (Object o : rows) {
            Map<?, ?> d = (Map<?, ?>) o;
            text.append('\n').append(d.get("filePath")).append(':').append(d.get("line"))
                .append(' ').append(d.get("severity")).append(' ').append(d.get("message"));
        }
        return text.toString();
    }

    /** One staged C++ rename answers the same key set through rename_symbol and refactoring(action=apply), operation aside. */
    @Test
    void oneStagedCppRenameAnswersTheSameKeysThroughRenameSymbolAndApply() throws Exception {
        Path rootA = copySample();
        Path rootB = copySample();
        Map<?, ?> dataA;
        Map<?, ?> dataB;
        boolean successA;
        boolean successB;
        Open openA = openOn(rootA);
        try {
            engine.whiteboard().bindProvider(openA.provider());
            Path shapeA = fileOf(rootA, "include/geometry/shape.hpp");
            JsonNode argsA = JSON.createObjectNode().put("filePath", shapeA.toString()).put("line", 10).put("column", 19)
                .put("newName", "areaRenamed").put("auto_apply", true);
            var answerA = engine.api().tools().callTool("rename_symbol", argsA);
            successA = answerA.isSuccess();
            dataA = answerA.getData() instanceof Map<?, ?> m ? m : Map.of();
        } finally {
            close(openA);
        }
        Open openB = openOn(rootB);
        try {
            engine.whiteboard().bindProvider(openB.provider());
            Path shapeB = fileOf(rootB, "include/geometry/shape.hpp");
            JsonNode argsB = JSON.createObjectNode().put("filePath", shapeB.toString()).put("line", 10).put("column", 19)
                .put("newName", "areaRenamed").put("auto_apply", false);
            var staged = engine.api().tools().callTool("rename_symbol", argsB);
            Object changeId = staged.getData() instanceof Map<?, ?> s ? s.get("changeId") : null;
            JsonNode applyArgs = JSON.createObjectNode().put("action", "apply").put("changeId", String.valueOf(changeId));
            var answerB = engine.api().tools().callTool("refactoring", applyArgs);
            successB = answerB.isSuccess();
            dataB = answerB.getData() instanceof Map<?, ?> m ? m : Map.of();
        } finally {
            close(openB);
        }
        assertTrue(successA, "rename_symbol with auto_apply true must answer success");
        assertTrue(successB, "refactoring(action=apply) must answer success for the staged rename");
        assertTrue(dataA.keySet().equals(dataB.keySet()),
            "the two answers must carry the same keys: " + dataA.keySet() + " vs " + dataB.keySet());
        assertTrue("rename_symbol".equals(dataA.get("operation")), "operation of rename_symbol: " + dataA.get("operation"));
        assertTrue("apply_refactoring".equals(dataB.get("operation")), "operation of apply: " + dataB.get("operation"));
        assertTrue(String.valueOf(dataA.get("summary")).equals(String.valueOf(dataB.get("summary"))),
            "summary must be equal: " + dataA.get("summary") + " vs " + dataB.get("summary"));
        assertTrue(String.valueOf(dataA.get("compileVerified")).equals(String.valueOf(dataB.get("compileVerified"))),
            "compileVerified must be equal");
        assertTrue(dataA.containsKey("filesModified") && dataA.containsKey("undoChangeId"),
            "rename_symbol answer must carry filesModified and undoChangeId: " + dataA.keySet());
        assertTrue(dataB.containsKey("filesModified") && dataB.containsKey("undoChangeId"),
            "apply answer must carry filesModified and undoChangeId: " + dataB.keySet());
    }

    @Test
    void compileWorkspaceAppliesAndNamesSquareCppAsTheOnlyFileWithErrors() throws Exception {
        Path root = copySample();
        Open open = openOn(root);
        try {
            Path square = fileOf(root, "src/square.cpp");
            Files.writeString(square, Files.readString(square) + "\n" + PLANTED + "\n");
            engine.whiteboard().bindProvider(open.provider());
            var answer = engine.api().tools().callTool("compile_workspace", JSON.createObjectNode());
            assertTrue(answer.isSuccess(), "compile_workspace must apply; got: " + answer.getError());
            Map<?, ?> data = (Map<?, ?>) answer.getData();
            assertTrue(data.get("errorCount") instanceof Number n && n.intValue() >= 1,
                "errorCount must be at least 1; got: " + data.get("errorCount"));
            Map<?, ?> byFile = (Map<?, ?>) data.get("errorsByFile");
            String expected = square.toString().replace('\\', '/');
            assertEquals(Set.of(expected), byFile == null ? Set.of() : byFile.keySet(),
                "errorsByFile must name exactly square.cpp; got: " + byFile + diagnosticRows(data));
            assertTrue(!data.containsKey("couldNotCompile"), "no project may be named as not compiled: " + data);
        } finally {
            close(open);
        }
    }

    @Test
    void compileWorkspaceOnTheCleanSampleAnswersNoError() throws Exception {
        Path root = copySample();
        Open open = openOn(root);
        try {
            engine.whiteboard().bindProvider(open.provider());
            var answer = engine.api().tools().callTool("compile_workspace", JSON.createObjectNode());
            assertTrue(answer.isSuccess(), "compile_workspace must apply; got: " + answer.getError());
            Map<?, ?> data = (Map<?, ?>) answer.getData();
            assertTrue(data.get("errorCount") instanceof Number n && n.intValue() == 0,
                "a clean sample has errorCount 0; got: " + data.get("errorCount"));
            assertTrue(!data.containsKey("errorsByFile"), "a clean sample names no file: " + data);
            assertTrue(!data.containsKey("couldNotCompile"), "a clean sample names no project: " + data);
        } finally {
            close(open);
        }
    }

    @Test
    void theToolsArePublishedWhileOnlyCppIsBound() throws Exception {
        engine.whiteboard().bindProvider(new CppProvider());
        List<String> names = engine.api().tools().getToolDefinitions().stream()
            .map(tool -> String.valueOf(tool.get("name"))).toList();
        assertTrue(names.contains("get_diagnostics"), "get_diagnostics is published: " + names);
        assertTrue(names.contains("compile_workspace"), "compile_workspace is published: " + names);
    }
}
