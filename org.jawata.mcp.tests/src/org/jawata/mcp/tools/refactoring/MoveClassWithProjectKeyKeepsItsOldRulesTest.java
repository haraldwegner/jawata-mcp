package org.jawata.mcp.tools.refactoring;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.MoveClassTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ledger row 28hb-325, review fix: a move that names its own project by {@code projectKey} keeps the rules it had
 * without the key. The same-package refusal and the member-type promotion (D7e) must not change because a caller
 * states the project it is already in.
 */
class MoveClassWithProjectKeyKeepsItsOldRulesTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private MoveClassTool tool;
    private ObjectMapper objectMapper;
    private Path projectPath;
    private String ownKey;

    @BeforeEach
    void setUp() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        projectPath = service.getProjectRoot();
        write(projectPath.resolve("src/main/java/com/fixtureonly/Holder.java"),
            "package com.fixtureonly;\n\npublic class Holder {\n    public static class Standalone {\n    }\n}\n");
        write(projectPath.resolve("src/main/java/com/fixtureonly/Top.java"),
            "package com.fixtureonly;\n\npublic class Top {\n}\n");
        new org.jawata.resident.workspace.OwnedReconciler(() -> service).syncBeforeCall();
        tool = new MoveClassTool(() -> service, new RefactoringChangeCache());
        objectMapper = new ObjectMapper();
        ownKey = service.allProjects().iterator().next().projectKey();
    }

    @Test
    @DisplayName("with projectKey naming its own project, a static member type is still promoted to its own file")
    void aStaticMemberTypeIsStillPromotedWhenItsOwnProjectIsNamed() throws Exception {
        Path holder = projectPath.resolve("src/main/java/com/fixtureonly/Holder.java");
        int[] at = declarationOf(holder, "class Standalone {");

        ToolResponse r = tool.execute(move(holder, at, "com.fixtureonly", ownKey));

        assertTrue(r.isSuccess(), () -> "promotion must still succeed with projectKey: " + describe(r));
        assertEquals(Boolean.TRUE, dataOf(r).get("promotedToTopLevel"),
            () -> "the response must say the member type was promoted: " + dataOf(r));
        assertTrue(Files.exists(projectPath.resolve("src/main/java/com/fixtureonly/Standalone.java")),
            "the promoted type must exist as its own compilation unit in the same package");
    }

    @Test
    @DisplayName("with projectKey naming its own project, a top-level type told to its own package is still refused")
    void aTopLevelTypeIsStillRefusedWhenItsOwnProjectIsNamed() throws Exception {
        Path top = projectPath.resolve("src/main/java/com/fixtureonly/Top.java");
        int[] at = declarationOf(top, "public class Top");

        ToolResponse r = tool.execute(move(top, at, "com.fixtureonly", ownKey));

        assertFalse(r.isSuccess(), "a top-level type already in its target package must still be refused");
        assertTrue(describe(r).contains("Target package equals source package in the source project; nothing to move"),
            () -> "the refusal must keep its sentence: " + describe(r));
    }

    private ObjectNode move(Path file, int[] at, String targetPackage, String projectKey) {
        ObjectNode args = objectMapper.createObjectNode();
        args.put("filePath", file.toString());
        args.put("line", at[0]);
        args.put("column", at[1]);
        args.put("targetPackage", targetPackage);
        args.put("projectKey", projectKey);
        return args;
    }

    /** The zero-based line and column of the type name in the first line containing {@code needle}. */
    private static int[] declarationOf(Path file, String needle) throws Exception {
        List<String> lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
            String text = lines.get(i);
            int at = text.indexOf(needle);
            if (at < 0) continue;
            int nameAt = text.indexOf("class ", at) + "class ".length();
            return new int[]{i, nameAt};
        }
        throw new AssertionError("fixture no longer declares '" + needle + "' in " + file);
    }

    private static void write(Path file, String text) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private static String describe(ToolResponse r) {
        return r.isSuccess() ? String.valueOf(r.getData())
            : r.getError().getCode() + " / " + r.getError().getMessage();
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Object> dataOf(ToolResponse r) {
        return (java.util.Map<String, Object>) r.getData();
    }
}
