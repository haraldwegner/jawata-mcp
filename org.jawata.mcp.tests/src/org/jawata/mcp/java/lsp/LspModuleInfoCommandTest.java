package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * S10c-3: the jawata.project.createModuleInfo command writes a module-info.java into the root of a loaded project's first
 * source folder. Each test clears that folder on disk, writes its own sources, loads the project and runs the command with
 * the path of a file the test wrote into the source folder: the workspace project's own location is not the copy's root, so
 * the path of a file inside the project is what the owning rule finds.
 */
class LspModuleInfoCommandTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private final ObjectMapper json = new ObjectMapper();

    /** The command has one id, and serves answers true for it and false for another command. */
    @Test
    @DisplayName("the command serves one id and answers no other")
    void namesAndServes() {
        LspModuleInfoCommand command = new LspModuleInfoCommand(() -> null);

        assertEquals(List.of(LspModuleInfoCommand.COMMAND), command.names());
        assertTrue(command.serves(LspModuleInfoCommand.COMMAND));
        assertFalse(command.serves("jawata.refactor"));
    }

    /** The name rule: a dash, an upper-case letter and a leading digit give the module name m2my.app. */
    @Test
    @DisplayName("the name rule turns 2My-App into the module name m2my.app")
    void nameRuleReplacesDashesAndPrefixesADigit() {
        assertEquals("m2my.app", LspModuleInfoCommand.moduleNameOf("2My-App"));
    }

    /** Packages a.b and a.c export in sorted order, the default-package class adds nothing, and the file is on disk. */
    @Test
    @DisplayName("a source folder with packages a.b and a.c answers a module-info that exports both, sorted, and writes it")
    void exportsEachPackageSortedAndWritesTheFile() throws Exception {
        JdtServiceImpl service = fixture();
        Path root = helper.getFixturePath("compile-clean");
        write(root, "src/main/java/a/b/B.java", "package a.b;\n\nclass B {}\n");
        write(root, "src/main/java/a/c/C.java", "package a.c;\n\nclass C {}\n");
        Path probe = write(root, "src/main/java/Root.java", "class Root {}\n");

        Map<String, Object> result = run(service, probe);

        String expected = header(service) + "    exports a.b;\n    exports a.c;\n}\n";
        assertEquals(Boolean.TRUE, result.get("ok"), result.toString());
        assertEquals(expected, result.get("content"), result.toString());
        assertEquals(expected, Files.readString(root.resolve("src/main/java/module-info.java")));
    }

    /** An import of java.sql.Connection adds a requires line for java.sql. */
    @Test
    @DisplayName("a class importing java.sql.Connection adds a requires line for java.sql")
    void importOfJavaSqlAddsRequiresJavaSql() throws Exception {
        JdtServiceImpl service = fixture();
        Path root = helper.getFixturePath("compile-clean");
        Path probe = write(root, "src/main/java/a/b/B.java", "package a.b;\n\nimport java.sql.Connection;\n\nclass B {}\n");

        Map<String, Object> result = run(service, probe);

        assertEquals(Boolean.TRUE, result.get("ok"), result.toString());
        assertEquals(header(service) + "    exports a.b;\n    requires java.sql;\n}\n", result.get("content"), result.toString());
    }

    /** An import of java.util.List is in java.base, so it adds no requires line. */
    @Test
    @DisplayName("a class importing java.util.List adds no requires line")
    void importOfJavaUtilAddsNoRequires() throws Exception {
        JdtServiceImpl service = fixture();
        Path root = helper.getFixturePath("compile-clean");
        Path probe = write(root, "src/main/java/a/b/B.java", "package a.b;\n\nimport java.util.List;\n\nclass B {}\n");

        Map<String, Object> result = run(service, probe);

        assertEquals(Boolean.TRUE, result.get("ok"), result.toString());
        assertEquals(header(service) + "    exports a.b;\n}\n", result.get("content"), result.toString());
    }

    /** A static import of a java.sql member adds no requires line. */
    @Test
    @DisplayName("a static import of a java.sql member adds no requires line")
    void staticImportAddsNoRequires() throws Exception {
        JdtServiceImpl service = fixture();
        Path root = helper.getFixturePath("compile-clean");
        Path probe = write(root, "src/main/java/a/b/B.java",
            "package a.b;\n\nimport static java.sql.DriverManager.getConnection;\n\nclass B {}\n");

        Map<String, Object> result = run(service, probe);

        assertEquals(Boolean.TRUE, result.get("ok"), result.toString());
        assertEquals(header(service) + "    exports a.b;\n}\n", result.get("content"), result.toString());
    }

    /** Imports of two JDK modules give two requires lines, sorted. */
    @Test
    @DisplayName("imports of two JDK modules give their requires lines sorted")
    void twoModulesGiveSortedRequires() throws Exception {
        JdtServiceImpl service = fixture();
        Path root = helper.getFixturePath("compile-clean");
        write(root, "src/main/java/a/b/B.java", "package a.b;\n\nimport java.sql.Connection;\n\nclass B {}\n");
        Path probe = write(root, "src/main/java/a/c/C.java", "package a.c;\n\nimport java.net.http.HttpClient;\n\nclass C {}\n");

        Map<String, Object> result = run(service, probe);

        assertEquals(Boolean.TRUE, result.get("ok"), result.toString());
        assertEquals(header(service) + "    exports a.b;\n    exports a.c;\n    requires java.net.http;\n"
            + "    requires java.sql;\n}\n", result.get("content"), result.toString());
    }

    /** A second run is refused naming the existing module-info.java, and that file is left unchanged. */
    @Test
    @DisplayName("a second run is refused naming the existing module-info.java and leaves it unchanged")
    void secondRunIsRefusedAndLeavesTheFile() throws Exception {
        JdtServiceImpl service = fixture();
        Path root = helper.getFixturePath("compile-clean");
        Path probe = write(root, "src/main/java/a/b/B.java", "package a.b;\n\nclass B {}\n");
        Map<String, Object> first = run(service, probe);
        Path existing = root.resolve("src/main/java/module-info.java");
        String before = Files.readString(existing);

        Map<String, Object> second = run(service, probe);

        assertEquals(Boolean.TRUE, first.get("ok"), first.toString());
        assertEquals(Boolean.FALSE, second.get("ok"), second.toString());
        assertTrue(String.valueOf(second.get("message")).contains(existing.toString()), second.toString());
        assertEquals(before, Files.readString(existing));
    }

    /** A projectPath no loaded project contains is refused, and the message names the path. */
    @Test
    @DisplayName("a projectPath that no loaded project contains is refused, naming the path")
    void unknownProjectPathIsRefused() throws Exception {
        JdtServiceImpl service = fixture();
        Path outside = Path.of("/nonexistent-jawata-modinfo/Outside.java");

        Map<String, Object> result = run(service, outside);

        assertEquals(Boolean.FALSE, result.get("ok"), result.toString());
        assertTrue(String.valueOf(result.get("message")).contains(outside.toString()), result.toString());
    }

    /** A project whose source folder holds no .java file is refused. */
    @Test
    @DisplayName("a project whose source folder holds no .java file is refused")
    void emptySourceFolderIsRefused() throws Exception {
        JdtServiceImpl service = fixture();
        Path root = helper.getFixturePath("compile-clean");
        Path probe = write(root, "src/main/java/README.txt", "no sources here\n");

        Map<String, Object> result = run(service, probe);

        assertEquals(Boolean.FALSE, result.get("ok"), result.toString());
    }

    /** Loads the compile-clean copy of this test, with its source folder cleared on disk so the test writes its own sources. */
    private JdtServiceImpl fixture() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("compile-clean");
        Path sources = helper.getFixturePath("compile-clean").resolve("src/main/java");
        if (Files.exists(sources)) {
            try (var walk = Files.walk(sources)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                    if (!p.equals(sources)) {
                        Files.delete(p);
                    }
                }
            }
        }
        Files.createDirectories(sources);
        return service;
    }

    /** The first line of the expected module-info.java: the module name of the loaded project. */
    private static String header(JdtServiceImpl service) {
        return "module " + LspModuleInfoCommand.moduleNameOf(service.getJavaProject().getProject().getName()) + " {\n";
    }

    /** Writes a file under the project copy, creating its folders, and answers the path it wrote. */
    private static Path write(Path root, String relative, String text) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        return file;
    }

    /** Runs the command with the path as its projectPath argument, over the given service. */
    private Map<String, Object> run(JdtServiceImpl service, Path projectPath) {
        ObjectNode argument = json.createObjectNode();
        argument.put("projectPath", projectPath.toString());
        return new LspModuleInfoCommand(() -> service).run(LspModuleInfoCommand.COMMAND, argument);
    }
}
