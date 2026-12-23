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
 * Ledger row 28hb-326 part 2: with two loaded projects that both hold the target package, a move that names no project is refused
 * and names both; with one holder, the class moves into it as it does today.
 */
class MoveClassAmbiguousTargetProjectTest {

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
        write(a.resolve("src/main/java/com/shared/SharedInA.java"),
            "package com.shared;\n\npublic class SharedInA {\n}\n");
        write(b.resolve("src/main/java/com/shared/SharedInB.java"),
            "package com.shared;\n\npublic class SharedInB {\n}\n");
        write(b.resolve("src/main/java/com/onlyb/SharedOnlyInB.java"),
            "package com.onlyb;\n\npublic class SharedOnlyInB {\n}\n");
        write(a.resolve("src/main/java/com/example/Third.java"),
            "package com.example;\n\npublic class Third {\n    int value() {\n        return 3;\n    }\n}\n");
        new org.jawata.resident.workspace.OwnedReconciler(() -> service).syncBeforeCall();
        tool = new MoveClassTool(() -> service, new org.jawata.mcp.change.RefactoringChangeCache());
        aKey = keyOf(a);
        bKey = keyOf(b);
    }

    @Test
    @DisplayName("a move into a package two loaded projects hold, naming neither project, is refused and names both, and writes nothing")
    void twoProjectsHoldingThePackageAreRefusedNamingBoth() throws Exception {
        Map<String, String> aBefore = snapshot(a);
        Map<String, String> bBefore = snapshot(b);

        ToolResponse r = tool.execute(move("com.shared"));

        assertFalse(r.isSuccess(), "a move into com.shared with no project named must not be taken: got success");
        String error = String.valueOf(r.getError());
        assertTrue(error != null && error.contains(aKey) && error.contains(bKey) && error.contains("com.shared"),
            "the refusal must name both project keys and the package: got " + error);
        assertEquals(aBefore, snapshot(a), "A's tree is byte-identical: nothing was written under A");
        assertEquals(bBefore, snapshot(b), "B's tree is byte-identical: nothing was written under B");
    }

    @Test
    @DisplayName("a move into a package only one loaded project holds, naming no project, moves the class into that project as today")
    void oneProjectHoldingThePackageReceivesTheClassAsToday() throws Exception {
        ToolResponse r = tool.execute(move("com.onlyb"));

        assertTrue(r.isSuccess(), "got: " + r.getError());
        assertTrue(Files.exists(b.resolve("src/main/java/com/onlyb/Third.java")),
            "the moved class must be in B, the one project that holds com.onlyb");
    }

    private ObjectNode move(String targetPackage) {
        ObjectNode n = OM.createObjectNode();
        n.put("filePath", a.resolve("src/main/java/com/example/Third.java").toString());
        n.put("line", 2);
        n.put("column", 13);
        n.put("targetPackage", targetPackage);
        return n;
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
