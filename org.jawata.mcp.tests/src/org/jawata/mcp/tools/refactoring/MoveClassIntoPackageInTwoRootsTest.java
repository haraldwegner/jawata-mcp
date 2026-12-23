package org.jawata.mcp.tools.refactoring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.MoveClassTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Ledger row 28hb-325, the move tool's source root: when one project holds package {@code com.shared} in two source
 * roots, a move into it names the root with {@code targetSourceRoot}, and without one the call is refused naming both roots.
 */
class MoveClassIntoPackageInTwoRootsTest {

    private static final ObjectMapper OM = new ObjectMapper();

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private MoveClassTool tool;
    private Path root;

    @BeforeEach
    void setUp() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        root = service.getProjectRoot();
        write(root.resolve("src/main/java/com/shared/SharedMain.java"),
            "package com.shared;\n\npublic class SharedMain {\n}\n");
        write(root.resolve("src/test/java/com/shared/SharedTest.java"),
            "package com.shared;\n\npublic class SharedTest {\n}\n");
        write(root.resolve("src/main/java/com/example/Third.java"),
            "package com.example;\n\npublic class Third {\n    int value() {\n        return 3;\n    }\n}\n");
        new org.jawata.resident.workspace.OwnedReconciler(() -> service).syncBeforeCall();
        tool = new MoveClassTool(() -> service, new org.jawata.mcp.change.RefactoringChangeCache());
    }

    @Test
    @DisplayName("a move into a package held by two source roots, with no root named, is refused naming both roots")
    void withoutARootNamedTheMoveIsRefusedNamingBothRoots() throws Exception {
        Map<String, String> before = snapshot(root);

        ToolResponse r = tool.execute(move(null));

        assertFalse(r.isSuccess(), "a move into a package in two roots must be refused without a root named");
        String error = String.valueOf(r.getError());
        assertTrue(error.contains("src/main/java") && error.contains("src/test/java"),
            "the refusal must name both source roots: " + error);
        assertEquals(before, snapshot(root), "the folder tree is byte-identical after the refusal");
    }

    @Test
    @DisplayName("a move with targetSourceRoot = src/test/java lands the class under that root")
    void aNamedRootReceivesTheClass() throws Exception {
        ToolResponse r = tool.execute(move("src/test/java"));

        assertTrue(r.isSuccess(), "got: " + r.getError());
        assertTrue(Files.exists(root.resolve("src/test/java/com/shared/Third.java")),
            "the moved class must be under src/test/java/com/shared");
    }

    @Test
    @DisplayName("a move with targetSourceRoot that is no source root of the project is refused naming the roots")
    void aFolderThatIsNoSourceRootIsRefused() throws Exception {
        Map<String, String> before = snapshot(root);

        ToolResponse r = tool.execute(move("src/nowhere/java"));

        assertFalse(r.isSuccess(), "a targetSourceRoot that is no source root must be refused");
        String error = String.valueOf(r.getError());
        assertTrue(error.contains("src/main/java") && error.contains("src/test/java"),
            "the refusal must name the project's source roots: " + error);
        assertEquals(before, snapshot(root), "the folder tree is byte-identical after the refusal");
    }

    private ObjectNode move(String targetSourceRoot) {
        ObjectNode n = OM.createObjectNode();
        n.put("filePath", root.resolve("src/main/java/com/example/Third.java").toString());
        n.put("line", 2);
        n.put("column", 13);
        n.put("targetPackage", "com.shared");
        if (targetSourceRoot != null) {
            n.put("targetSourceRoot", targetSourceRoot);
        }
        return n;
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /** Every regular file under the root, with its bytes, so two snapshots compare byte for byte. */
    private static Map<String, String> snapshot(Path root) throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                out.put(root.relativize(p).toString(),
                    new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1));
            }
        }
        return out;
    }
}
