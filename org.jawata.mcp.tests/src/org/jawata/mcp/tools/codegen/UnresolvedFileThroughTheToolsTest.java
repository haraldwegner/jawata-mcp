package org.jawata.mcp.tools.codegen;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.AnalyzeFileTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * C27-27, the C27 audit's finding 3: what a Java tool answers for a path it cannot resolve is decided from the loaded projects' roots, and a
 * test of {@code UnresolvedFile} alone cannot see whether a tool hands it those projects. These tests go through real tools over a loaded
 * project, and they say which tools: the generate door, which decides it once for every generate kind, and {@code AnalyzeFileTool} as the
 * representative of the tools that each pass {@code service.allProjects()} themselves. With the projects not handed on (an empty list in place
 * of the loaded ones) the file inside the project is answered as outside every project, and the inside assertion below turns red (the outside and missing ones are controls and stay green). The other call
 * sites are not tested one by one; that is recorded in the sprint 28h plan, Stage 27, with its owner.
 */
class UnresolvedFileThroughTheToolsTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private GenerateTool generate;
    private AnalyzeFileTool analyze;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        generate = new GenerateTool(() -> service, new RefactoringChangeCache());
        analyze = new AnalyzeFileTool(() -> service);
    }

    private ToolResponse generate(String kind, Path file) {
        ObjectNode arguments = json.createObjectNode();
        arguments.put("kind", kind);
        arguments.put("filePath", file.toString());
        arguments.put("line", 0);
        arguments.put("column", 0);
        arguments.put("methodName", "x");
        arguments.put("returnType", "int");
        arguments.putArray("fields").add("x");
        return generate.execute(arguments);
    }

    @Test
    @DisplayName("the generate door answers a non-Java file inside a loaded project as not a Java source, one outside every loaded project, called directly, also as not a Java source, and a missing path as not found, for four of its kinds")
    void theGenerateDoorHandsItsLoadedProjectsToTheAnswer(@TempDir Path elsewhere) throws Exception {
        Path pom = helper.getFixturePath("simple-maven").resolve("pom.xml");
        Path outside = Files.writeString(elsewhere.resolve("notes.txt"), "x");

        for (String kind : new String[] {"add_method", "constructor", "getters_setters", "tostring"}) {
            ToolResponse inside = generate(kind, pom);
            ToolResponse beside = generate(kind, outside);
            ToolResponse missing = generate(kind, elsewhere.resolve("Missing.java"));

            assertAll(kind,
                () -> assertEquals("NOT_A_JAVA_SOURCE", inside.getError().getCode(), kind + " on a non-Java file inside the project: " + inside.getError().getMessage()),
                () -> assertEquals("NOT_A_JAVA_SOURCE", beside.getError().getCode(), kind + " on a file outside every loaded project: " + beside.getError().getMessage()),
                () -> assertTrue(beside.getError().getMessage().contains(outside.toString()), kind + " names the path as given: " + beside.getError().getMessage()),
                () -> assertEquals("FILE_NOT_FOUND", missing.getError().getCode(), "CONTROL: " + kind + " on a path that is not there"));
        }
    }

    @Test
    @DisplayName("the analyze door answers the same three ways for every kind that takes a file: file, method, control_flow, data_flow, javadocs and nullness")
    void theAnalyzeDoorAnswersAnUnresolvedFileTheSameWayForEveryKindThatTakesOne(@TempDir Path elsewhere) throws Exception {
        org.jawata.mcp.tools.AnalyzeTool door = new org.jawata.mcp.tools.AnalyzeTool(() -> service);
        Path pom = helper.getFixturePath("simple-maven").resolve("pom.xml");
        Path outside = Files.writeString(elsewhere.resolve("notes.txt"), "x");
        Path missing = elsewhere.resolve("Missing.java");
        java.util.List<String> differing = new java.util.ArrayList<>();

        for (String kind : new String[] {"file", "method", "control_flow", "data_flow", "javadocs", "nullness"}) {
            java.util.Map<String, String> expected = java.util.Map.of(
                pom.toString(), "NOT_A_JAVA_SOURCE", outside.toString(), "NOT_A_JAVA_SOURCE", missing.toString(), "FILE_NOT_FOUND");
            for (java.util.Map.Entry<String, String> place : expected.entrySet()) {
                ObjectNode arguments = json.createObjectNode().put("kind", kind).put("filePath", place.getKey()).put("line", 0).put("column", 0);
                if (kind.equals("javadocs") || kind.equals("nullness")) {
                    arguments.put("subkind", kind.equals("javadocs") ? "validate" : "check");
                }
                ToolResponse answer = door.execute(arguments);
                String code = answer.getError() == null ? "(no error: " + answer.getData() + ")" : answer.getError().getCode();
                if (!place.getValue().equals(code)) {
                    differing.add(kind + " on " + place.getValue() + "-place answered " + code
                        + (answer.getError() == null ? "" : ": " + answer.getError().getMessage()));
                }
            }
        }

        assertEquals(java.util.List.of(), differing, "kinds of the analyze door that do not answer an unresolved file as the others do");
    }

    private org.jawata.mcp.tools.Tool doorOf(Class<?> type) throws Exception {
        java.util.function.Supplier<org.jawata.core.IJdtService> supplier = () -> service;
        if (type == org.jawata.mcp.tools.FindRefsTool.class) { return org.jawata.mcp.tools.JavaNavigationTools.refs(supplier); }
        for (java.lang.reflect.Constructor<?> constructor : type.getConstructors()) {
            Class<?>[] parameters = constructor.getParameterTypes();
            if (parameters.length == 1 && java.util.function.Supplier.class.isAssignableFrom(parameters[0])) {
                return (org.jawata.mcp.tools.Tool) constructor.newInstance(supplier);
            }
            if (parameters.length == 2 && java.util.function.Supplier.class.isAssignableFrom(parameters[0]) && parameters[1] == RefactoringChangeCache.class) {
                return (org.jawata.mcp.tools.Tool) constructor.newInstance(supplier, new RefactoringChangeCache());
            }
            if (parameters.length == 3 && java.util.function.Supplier.class.isAssignableFrom(parameters[0]) && parameters[1] == RefactoringChangeCache.class
                    && java.util.function.Supplier.class.isAssignableFrom(parameters[2])) {
                // rename_symbol also takes the experience store, which an unresolved file is answered without ever reading
                java.util.function.Supplier<Object> noStore = () -> null;
                return (org.jawata.mcp.tools.Tool) constructor.newInstance(supplier, new RefactoringChangeCache(), noStore);
            }
        }
        throw new IllegalStateException(type.getSimpleName() + " has no constructor this test knows how to call");
    }

    @Test
    @DisplayName("the other front doors answer an unresolved file the same three ways for each kind that takes one: extract, inline, quick_fix, apply_cleanup, refactor_to_pattern, get_at_position, the call hierarchy, inspect, validate, diagnostics, organize imports and format")
    void theOtherDoorsAnswerAnUnresolvedFileTheSameWayForEveryKindThatTakesOne(@TempDir Path elsewhere) throws Exception {
        Path pom = helper.getFixturePath("simple-maven").resolve("pom.xml");
        Path outside = Files.writeString(elsewhere.resolve("notes.txt"), "x");
        Path missing = elsewhere.resolve("Missing.java");
        java.util.Map<String, String> expected = new java.util.LinkedHashMap<>();
        expected.put(pom.toString(), "NOT_A_JAVA_SOURCE");
        expected.put(outside.toString(), "NOT_A_JAVA_SOURCE");
        expected.put(missing.toString(), "FILE_NOT_FOUND");
        String position = "\"line\":0,\"column\":0";
        String range = "\"startLine\":0,\"startColumn\":0,\"endLine\":1,\"endColumn\":0";
        java.util.List<Object[]> rows = java.util.List.of(
            new Object[] {org.jawata.mcp.tools.ExtractTool.class, "{\"kind\":\"method\"," + range + ",\"methodName\":\"x\"}"},
            new Object[] {org.jawata.mcp.tools.ExtractTool.class, "{\"kind\":\"variable\"," + range + "}"},
            new Object[] {org.jawata.mcp.tools.ExtractTool.class, "{\"kind\":\"constant\"," + range + ",\"constantName\":\"X\"}"},
            new Object[] {org.jawata.mcp.tools.ExtractTool.class, "{\"kind\":\"interface\"," + position + ",\"interfaceName\":\"I\"}"},
            new Object[] {org.jawata.mcp.tools.InlineTool.class, "{\"kind\":\"method\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.InlineTool.class, "{\"kind\":\"variable\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.QuickFixTool.class, "{\"action\":\"list\",\"line\":0}"},
            new Object[] {org.jawata.mcp.tools.ApplyCleanupTool.class, "{\"kind\":\"add_final\"}"},
            new Object[] {org.jawata.mcp.tools.RefactorToPatternTool.class, "{\"kind\":\"refactor_to_state\"," + position + ",\"states\":[\"a\",\"b\"]}"},
            new Object[] {org.jawata.mcp.tools.RefactorToPatternTool.class, "{\"kind\":\"refactor_to_command_dispatcher\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.RefactorToPatternTool.class, "{\"kind\":\"form_template_method\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.RefactorToPatternTool.class, "{\"kind\":\"decompose_conditional\"," + position + ",\"conditionName\":\"c\"}"},
            new Object[] {org.jawata.mcp.tools.RefactorToPatternTool.class, "{\"kind\":\"replace_conditional_with_polymorphism\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"type\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"method\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"enclosing\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"field\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"hover\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"javadoc\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"signature\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"super\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetAtPositionTool.class, "{\"kind\":\"symbol\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GoToDefinitionTool.class, "{" + position + "}"},
            new Object[] {org.jawata.mcp.tools.MoveTool.class, "{\"kind\":\"class\"," + position + ",\"targetPackage\":\"a.b\"}"},
            new Object[] {org.jawata.mcp.tools.MoveTool.class, "{\"kind\":\"method\"," + position + ",\"target\":\"t\"}"},
            new Object[] {org.jawata.mcp.tools.MoveTool.class, "{\"kind\":\"field\"," + position + ",\"targetType\":\"a.B\"}"},
            new Object[] {org.jawata.mcp.tools.HierarchyTool.class, "{\"direction\":\"up\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.HierarchyTool.class, "{\"direction\":\"down\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.DataTool.class, "{\"kind\":\"encapsulate_field\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.DataTool.class, "{\"kind\":\"hide_delegate\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.DataTool.class, "{\"kind\":\"special_case\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.DataTool.class, "{\"kind\":\"replace_primitive\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.DataTool.class, "{\"kind\":\"encapsulate_collection\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.DataTool.class, "{\"kind\":\"split_variable\"," + position + ",\"newName\":\"x\"}"},
            new Object[] {org.jawata.mcp.tools.ChangeMethodSignatureTool.class, "{\"kind\":\"change_signature\"," + position + ",\"newName\":\"x\"}"},
            new Object[] {org.jawata.mcp.tools.RenameSymbolTool.class, "{" + position + ",\"newName\":\"Renamed\"}"},
            new Object[] {org.jawata.mcp.tools.FindRefsTool.class, "{\"kind\":\"references\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.FindRefsTool.class, "{\"kind\":\"implementations\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.FindRefsTool.class, "{\"kind\":\"method_references\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetCallHierarchyTool.class, "{\"direction\":\"incoming\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.FindFieldWritesTool.class, "{" + position + "}"},
            new Object[] {org.jawata.mcp.tools.GetCallHierarchyTool.class, "{\"direction\":\"outgoing\"," + position + "}"},
            new Object[] {org.jawata.mcp.tools.InspectTool.class, "{\"kind\":\"document_symbols\"}"},
            new Object[] {org.jawata.mcp.tools.InspectTool.class, "{\"kind\":\"complexity\"}"},
            new Object[] {org.jawata.mcp.tools.ValidateSyntaxTool.class, "{}"},
            new Object[] {org.jawata.mcp.tools.OrganizeImportsTool.class, "{}"},
            new Object[] {org.jawata.mcp.tools.workflow.FormatTool.class, "{\"scope\":{\"kind\":\"file\"}}"});
        java.util.List<String> differing = new java.util.ArrayList<>();

        for (Object[] row : rows) {
            Class<?> type = (Class<?>) row[0];
            org.jawata.mcp.tools.Tool door;
            try {
                door = doorOf(type);
            } catch (IllegalStateException unknownShape) {
                differing.add("NOT PROBED: " + unknownShape.getMessage());
                continue;
            }
            for (java.util.Map.Entry<String, String> place : expected.entrySet()) {
                ObjectNode arguments = (ObjectNode) json.readTree((String) row[1]);
                if (arguments.has("scope")) {
                    ((ObjectNode) arguments.get("scope")).put("filePath", place.getKey());
                } else {
                    arguments.put("filePath", place.getKey());
                }
                ToolResponse answer = door.execute(arguments);
                String code = answer.getError() == null ? "(no error)" : answer.getError().getCode();
                if (!place.getValue().equals(code)) {
                    differing.add(type.getSimpleName() + " " + row[1] + " on a " + place.getValue() + " place answered " + code
                        + (answer.getError() == null ? "" : ": " + answer.getError().getMessage()));
                }
            }
        }

        assertEquals(java.util.List.of(), differing, "doors and kinds that do not answer an unresolved file as the others do");
    }

    @Test
    @DisplayName("get_diagnostics, which holds the language-neutral workspace and a diagnostics source, answers the same three ways")
    void theDiagnosticsToolAnswersAnUnresolvedFileTheSameWay(@TempDir Path elsewhere) throws Exception {
        org.jawata.mcp.tools.GetDiagnosticsTool diagnostics = new org.jawata.mcp.tools.GetDiagnosticsTool(() -> service,
            () -> new org.jawata.mcp.java.JavaSourceDiagnostics());
        Path pom = helper.getFixturePath("simple-maven").resolve("pom.xml");
        Path outside = Files.writeString(elsewhere.resolve("notes.txt"), "x");

        ToolResponse inside = diagnostics.execute(json.createObjectNode().put("filePath", pom.toString()));
        ToolResponse beside = diagnostics.execute(json.createObjectNode().put("filePath", outside.toString()));
        ToolResponse missing = diagnostics.execute(json.createObjectNode().put("filePath", elsewhere.resolve("Missing.java").toString()));

        assertAll(
            () -> assertEquals("NOT_A_JAVA_SOURCE", code(inside), "a non-Java file inside the project"),
            () -> assertEquals("NOT_A_JAVA_SOURCE", code(beside), "a file outside every loaded project"),
            () -> assertEquals("FILE_NOT_FOUND", code(missing), "CONTROL: a path that is not there"));
    }

    @Test
    @DisplayName("a request that names a symbol answers for the symbol even when it also carries a filePath that no loaded project holds: the file is not what the request is about (the post-release audit)")
    void aSymbolRequestWithAStaleFilePathIsNotRefusedAsAnUnresolvedFile(@TempDir Path elsewhere) throws Exception {
        String stale = elsewhere.resolve("Stale.java").toString();
        java.util.List<String> refused = new java.util.ArrayList<>();
        java.util.List<Object[]> rows = java.util.List.of(
            new Object[] {org.jawata.mcp.tools.FindRefsTool.class, "{\"kind\":\"references\",\"symbol\":\"com.example.Calculator\"}"},
            new Object[] {org.jawata.mcp.tools.FindRefsTool.class, "{\"kind\":\"implementations\",\"symbol\":\"com.example.Calculator\"}"},
            new Object[] {org.jawata.mcp.tools.FindFieldWritesTool.class, "{\"symbol\":\"com.example.Calculator#nothing\"}"},
            new Object[] {org.jawata.mcp.tools.GetCallHierarchyTool.class, "{\"direction\":\"incoming\",\"symbol\":\"com.example.Calculator#add\"}"});

        for (Object[] row : rows) {
            ObjectNode arguments = (ObjectNode) json.readTree((String) row[1]);
            arguments.put("filePath", stale);
            String answered = code(doorOf((Class<?>) row[0]).execute(arguments));
            if (answered.equals("FILE_NOT_FOUND") || answered.equals("NOT_A_JAVA_SOURCE") || answered.equals("NOT_APPLICABLE")) {
                refused.add(((Class<?>) row[0]).getSimpleName() + " " + row[1] + " answered " + answered);
            }
        }

        assertEquals(java.util.List.of(), refused, "requests that name a symbol and were refused for the file they also carry");
    }

    @Test
    @DisplayName("a symbol with an explicit position in a file no loaded project holds is still refused as an unresolved file, since the explicit position wins; and an unknown kind or direction is answered as a parameter error before the file is looked at (the post-release audit, round 2)")
    void anExplicitPositionBesideASymbolIsGuardedAndAnUnknownKindIsAParameterErrorFirst(@TempDir Path elsewhere) throws Exception {
        String missing = elsewhere.resolve("Missing.java").toString();
        java.util.Map<String, String> expected = new java.util.LinkedHashMap<>();
        expected.put("DataTool {\"kind\":\"encapsulate_field\",\"symbol\":\"com.example.Calculator#nothing\",\"line\":0,\"column\":0}", "FILE_NOT_FOUND");
        expected.put("FindRefsTool {\"kind\":\"nonsense\",\"line\":0,\"column\":0}", "INVALID_PARAMETER");
        expected.put("GetCallHierarchyTool {\"direction\":\"sideways\",\"line\":0,\"column\":0}", "INVALID_PARAMETER");
        java.util.List<String> wrong = new java.util.ArrayList<>();

        for (java.util.Map.Entry<String, String> row : expected.entrySet()) {
            String name = row.getKey().substring(0, row.getKey().indexOf(' '));
            Class<?> type = name.equals("FindRefsTool") ? org.jawata.mcp.tools.FindRefsTool.class
                : name.equals("DataTool") ? org.jawata.mcp.tools.DataTool.class : org.jawata.mcp.tools.GetCallHierarchyTool.class;
            ObjectNode arguments = (ObjectNode) json.readTree(row.getKey().substring(name.length() + 1));
            arguments.put("filePath", missing);
            String answered = code(doorOf(type).execute(arguments));
            if (!row.getValue().equals(answered)) {
                wrong.add(row.getKey() + " answered " + answered + ", expected " + row.getValue());
            }
        }

        assertEquals(java.util.List.of(), wrong, "requests answered otherwise than the audit says they must be");
    }

    @Test
    @DisplayName("a folder above a loaded project root, called directly on an analysis tool, is an existing place that is no Java source of a loaded project: not a Java source, not outside every project")
    void aFolderAboveALoadedProjectRootIsNotAJavaSource() throws Exception {
        Path above = service.allProjects().iterator().next().projectRoot().getParent();
        ToolResponse answer = analyze.execute(json.createObjectNode().put("filePath", above.toString()));

        assertEquals("NOT_A_JAVA_SOURCE", code(answer), "a folder above a loaded project root: " + above);
    }

    private static String code(ToolResponse answer) {
        return answer.getError() == null ? "(no error)" : answer.getError().getCode();
    }

    @Test
    @DisplayName("an analysis tool, which passes the loaded projects itself, answers the same three ways")
    void anAnalysisToolHandsItsLoadedProjectsToTheAnswer(@TempDir Path elsewhere) throws Exception {
        Path pom = helper.getFixturePath("simple-maven").resolve("pom.xml");
        Path outside = Files.writeString(elsewhere.resolve("notes.txt"), "x");

        ToolResponse inside = analyze.execute(json.createObjectNode().put("filePath", pom.toString()));
        ToolResponse beside = analyze.execute(json.createObjectNode().put("filePath", outside.toString()));
        ToolResponse missing = analyze.execute(json.createObjectNode().put("filePath", elsewhere.resolve("Missing.java").toString()));

        assertAll(
            () -> assertEquals("NOT_A_JAVA_SOURCE", inside.getError().getCode(), "a non-Java file inside the project: " + inside.getError().getMessage()),
            () -> assertEquals("NOT_A_JAVA_SOURCE", beside.getError().getCode(), "a file outside every loaded project: " + beside.getError().getMessage()),
            () -> assertEquals("FILE_NOT_FOUND", missing.getError().getCode(), "CONTROL: a path that is not there"));
    }
}
