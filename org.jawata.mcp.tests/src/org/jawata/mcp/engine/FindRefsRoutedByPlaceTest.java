package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.FindRefsTool;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.ReferenceScope;
import org.jawata.spi.lang.SourceDiagnostics;
import org.jawata.spi.lang.SourceUnits;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.ReferenceKind;
import org.jawata.spi.lang.SymbolRef;
import org.jawata.spi.lang.SymbolRefs;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a M8 slice E2: find_references over the REAL navigations port. With a Java and a C++ provider bound, a call
 * with a Java file asks the Java navigation only, a C++ file the C++ navigation only, and no file both.
 */
class FindRefsRoutedByPlaceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SymbolRefs.Subject SUBJECT =
        new SymbolRefs.Subject("a.B#c", "method", "a.B", null, null, null, null, List.of());

    @TempDir
    Path dir;

    /** A navigation that answers the references kind with one row in its own file, and records every kind it is asked. */
    static final class Recording implements SymbolNavigation {
        private final String language;
        private final String rowFile;
        final List<ReferenceKind> asked = new ArrayList<>();

        Recording(String language, String rowFile) {
            this.language = language;
            this.rowFile = rowFile;
        }

        @Override
        public String language() {
            return language;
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
            return Set.of(ReferenceKind.REFERENCES);
        }

        @Override
        public SymbolRefs references(ReferenceKind kind, SymbolAddress at, ReferenceScope scope) {
            asked.add(kind);
            SymbolRef row = new SymbolRef(rowFile, 1, 1, null, null, "ctx", "call", true, null, null, null, null, null, null, null, null);
            return new SymbolRefs(List.of(row), 1, false, SUBJECT);
        }
    }

    /** A stand-in language with a workspace and a navigation of its own. */
    static final class Lang implements LanguageProvider {
        final String language;
        final LoadedWorkspace workspace;
        final SymbolNavigation navigation;

        Lang(String language, LoadedWorkspace workspace, SymbolNavigation navigation) {
            this.language = language;
            this.workspace = workspace;
            this.navigation = navigation;
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            return Optional.ofNullable(workspace);
        }

        @Override
        public Optional<SymbolNavigation> navigation(ProviderContext context) {
            return Optional.ofNullable(navigation);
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
        public Optional<SourceDiagnostics> diagnostics(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Optional<SourceUnits> sourceUnits(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Set<String> sourceExtensions() {
            return Set.of();
        }
    }

    private static EngineWhiteboard boardOf(LanguageProvider... providers) {
        EngineWhiteboard board = new EngineWhiteboard();
        for (LanguageProvider provider : providers) {
            board.bindProvider(provider);
        }
        return board;
    }

    private static ToolResponse find(EngineWhiteboard board, ObjectNode node) {
        FindRefsTool tool = new FindRefsTool(() -> null,
            ProviderPorts.over(board, ProviderPortsByPlaceTest.CONTEXT, List.of()).navigationsAt());
        return tool.execute(node);
    }

    private static ObjectNode callAt(String filePath) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("kind", "references");
        if (filePath != null) {
            node.put("filePath", filePath);
            node.put("line", 1);
            node.put("column", 1);
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rowsOf(ToolResponse response) {
        return (List<Map<String, Object>>) ((Map<String, Object>) response.getData()).get("references");
    }

    @Test
    void aCallWithAJavaFileAsksOnlyTheJavaNavigation() {
        Path javaRoot = dir.resolve("java");
        Path cppRoot = dir.resolve("cpp");
        String javaFile = javaRoot.resolve("Main.java").toString();
        Recording java = new Recording("java", javaFile);
        Recording cpp = new Recording("cpp", cppRoot.resolve("main.cpp").toString());
        EngineWhiteboard board = boardOf(
            new Lang("java", BoundLanguagesTest.workspace(BoundLanguagesTest.project("java", javaRoot)), java),
            new Lang("cpp", BoundLanguagesTest.workspace(BoundLanguagesTest.project("cpp", cppRoot)), cpp));

        ToolResponse response = find(board, callAt(javaFile));

        assertTrue(response.isSuccess(), "the call succeeds");
        assertEquals(List.of(ReferenceKind.REFERENCES), java.asked, "the Java navigation is asked once");
        assertTrue(cpp.asked.isEmpty(), "the C++ navigation is never asked");
        assertEquals(javaFile, rowsOf(response).get(0).get("filePath"), "the Java row is the answer");
    }

    @Test
    void aCallWithACppFileAsksOnlyTheCppNavigation() {
        Path javaRoot = dir.resolve("java");
        Path cppRoot = dir.resolve("cpp");
        String cppFile = cppRoot.resolve("main.cpp").toString();
        Recording java = new Recording("java", javaRoot.resolve("Main.java").toString());
        Recording cpp = new Recording("cpp", cppFile);
        EngineWhiteboard board = boardOf(
            new Lang("java", BoundLanguagesTest.workspace(BoundLanguagesTest.project("java", javaRoot)), java),
            new Lang("cpp", BoundLanguagesTest.workspace(BoundLanguagesTest.project("cpp", cppRoot)), cpp));

        ToolResponse response = find(board, callAt(cppFile));

        assertTrue(response.isSuccess(), "the call succeeds");
        assertEquals(List.of(ReferenceKind.REFERENCES), cpp.asked, "the C++ navigation is asked once");
        assertTrue(java.asked.isEmpty(), "the Java navigation is never asked");
        assertEquals(cppFile, rowsOf(response).get(0).get("filePath"), "the C++ row is the answer");
    }

    @Test
    void aCallWithNoFileAsksBothNavigationsAndNamesTheLanguageOfEachRow() {
        Path javaRoot = dir.resolve("java");
        Path cppRoot = dir.resolve("cpp");
        Recording java = new Recording("java", javaRoot.resolve("Main.java").toString());
        Recording cpp = new Recording("cpp", cppRoot.resolve("main.cpp").toString());
        EngineWhiteboard board = boardOf(
            new Lang("java", BoundLanguagesTest.workspace(BoundLanguagesTest.project("java", javaRoot)), java),
            new Lang("cpp", BoundLanguagesTest.workspace(BoundLanguagesTest.project("cpp", cppRoot)), cpp));

        ToolResponse response = find(board, callAt(null));

        assertTrue(response.isSuccess(), "the call succeeds");
        assertEquals(List.of(ReferenceKind.REFERENCES), java.asked, "the Java navigation is asked once");
        assertEquals(List.of(ReferenceKind.REFERENCES), cpp.asked, "the C++ navigation is asked once");
        List<Map<String, Object>> rows = rowsOf(response);
        assertEquals(2, rows.size(), "both rows are in the answer");
        assertEquals("java", rows.get(0).get("language"), "the first row names its language");
        assertEquals("cpp", rows.get(1).get("language"), "the second row names its language");
    }

    @Test
    void aJavaFileIsAnsweredTheSameWhenCppIsBoundFirst() {
        Path javaRoot = dir.resolve("java");
        Path cppRoot = dir.resolve("cpp");
        String javaFile = javaRoot.resolve("Main.java").toString();
        Recording java = new Recording("java", javaFile);
        Recording cpp = new Recording("cpp", cppRoot.resolve("main.cpp").toString());
        EngineWhiteboard board = boardOf(
            new Lang("cpp", BoundLanguagesTest.workspace(BoundLanguagesTest.project("cpp", cppRoot)), cpp),
            new Lang("java", BoundLanguagesTest.workspace(BoundLanguagesTest.project("java", javaRoot)), java));

        ToolResponse response = find(board, callAt(javaFile));

        assertTrue(response.isSuccess(), "the call succeeds");
        assertEquals(List.of(ReferenceKind.REFERENCES), java.asked, "the Java navigation is asked once");
        assertTrue(cpp.asked.isEmpty(), "the C++ navigation is never asked");
        assertEquals(javaFile, rowsOf(response).get(0).get("filePath"), "the Java row is the answer");
    }
}
