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
 * Ledger row 28hb-325, the undo of a move the compile gate refuses. The shape: {@code Third} calls {@code Helper.util()},
 * where {@code Helper} is package-private in {@code com.example}, so moved to another package {@code Third} no longer
 * compiles against it. A move that breaks the compile is answered undone and both trees are byte-identical afterwards.
 */
class MoveThatBreaksTheCompileIsUndoneTest {

    private static final ObjectMapper OM = new ObjectMapper();

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private MoveClassTool tool;
    private Path a;
    private Path b;
    private String aKey;
    private String bKey;

    @BeforeEach
    void setUp() throws Exception {
        service = helper.loadWorkspaceCopy("simple-maven", "simple-maven-b");
        a = helper.getTempDirectory().resolve("simple-maven");
        b = helper.getTempDirectory().resolve("simple-maven-b");
        write(a.resolve("src/main/java/com/example/Helper.java"),
            "package com.example;\n\nclass Helper {\n    static int util() {\n        return 1;\n    }\n}\n");
        write(a.resolve("src/main/java/com/example/Base.java"),
            "package com.example;\n\npublic class Base {\n    Object make() {\n        return new Third();\n    }\n}\n");
        write(a.resolve("src/main/java/com/example/Third.java"),
            "package com.example;\n\npublic class Third {\n    Third() {\n    }\n}\n");
        write(a.resolve("src/main/java/com/shared/SharedInA.java"),
            "package com.shared;\n\npublic class SharedInA {\n}\n");
        write(b.resolve("src/main/java/com/shared/SharedInB.java"),
            "package com.shared;\n\npublic class SharedInB {\n}\n");
        new org.jawata.resident.workspace.OwnedReconciler(() -> service).syncBeforeCall();
        tool = new MoveClassTool(() -> service, new org.jawata.mcp.change.RefactoringChangeCache());
        aKey = keyOf(a);
        bKey = keyOf(b);
    }

    @Test
    @DisplayName("an intra-project move that breaks the compile is refused, undone, and leaves both trees byte-identical")
    void anIntraProjectMoveThatBreaksTheCompileIsUndone() throws Exception {
        Map<String, String> aBefore = snapshot(a);
        Map<String, String> bBefore = snapshot(b);

        ToolResponse r = tool.execute(move(aKey, null));

        assertFalse(r.isSuccess(), "a move that breaks the compile must be refused: " + r.getError());
        assertEquals(Boolean.TRUE, undoneOf(r), "the answer reports the change as undone");
        assertTrue(String.valueOf(r.getError()).contains("REFACTORING_BROKE_COMPILE"),
            "the refusal comes from the compile gate, code REFACTORING_BROKE_COMPILE: " + r.getError());
        assertEquals(aBefore, snapshot(a), "every file of A is byte-identical after the undo");
        assertEquals(bBefore, snapshot(b), "every file of B is byte-identical after the undo");
    }

    @Test
    @DisplayName("a cross-project move that breaks the compile is refused, undone, and leaves both trees byte-identical")
    void aCrossProjectMoveThatBreaksTheCompileIsUndone() throws Exception {
        Map<String, String> aBefore = snapshot(a);
        Map<String, String> bBefore = snapshot(b);

        ToolResponse r = tool.execute(move(aKey, bKey));

        assertFalse(r.isSuccess(), "a cross-project move that breaks the compile must be refused: " + r.getError());
        assertEquals(Boolean.TRUE, undoneOf(r), "the answer reports the change as undone");
        assertTrue(String.valueOf(r.getError()).contains("REFACTORING_BROKE_COMPILE"),
            "the refusal comes from the compile gate, code REFACTORING_BROKE_COMPILE: " + r.getError());
        assertEquals(aBefore, snapshot(a), "every file of A is byte-identical after the undo");
        assertEquals(bBefore, snapshot(b), "every file of B is byte-identical after the undo");
    }

    private ObjectNode move(String projectKey, String targetProjectKey) {
        ObjectNode n = OM.createObjectNode();
        n.put("filePath", a.resolve("src/main/java/com/example/Third.java").toString());
        n.put("line", 2);
        n.put("column", 13);
        n.put("targetPackage", "com.shared");
        n.put("projectKey", projectKey);
        if (targetProjectKey != null) {
            n.put("targetProjectKey", targetProjectKey);
        }
        return n;
    }

    private static Object undoneOf(ToolResponse r) {
        return r.getData() instanceof Map<?, ?> data ? data.get("undone") : null;
    }

    private String keyOf(Path root) {
        for (var p : service.allProjects()) {
            if (p.projectRoot().getFileName().equals(root.getFileName())) {
                return p.projectKey();
            }
        }
        throw new IllegalStateException("no loaded project at " + root);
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
