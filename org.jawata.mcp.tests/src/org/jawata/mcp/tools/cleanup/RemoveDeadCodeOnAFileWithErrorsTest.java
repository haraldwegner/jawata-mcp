package org.jawata.mcp.tools.cleanup;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ApplyCleanupTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * TASK M6c (ledger 28hb-103). {@code remove_dead_code} answered {@code hasChanges: false} for
 * unused private members of a file that does not compile, so the one case where the cleanup is
 * needed first (a replaced method leaves dead helpers behind that stop the file compiling) could
 * not be cleaned. The decision: unreferenced private members are removed even when the file has
 * errors elsewhere; where the errors make a member's own references undecidable, that member is
 * left and the answer names the file and the member.
 */
class RemoveDeadCodeOnAFileWithErrorsTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private ApplyCleanupTool tool;
    private ObjectMapper mapper;
    private Path file;
    private JdtServiceImpl service;

    /**
     * An unused private method and an unused private record, plus one method that calls a method
     * which does not exist. The error is unrelated to the dead members.
     */
    private static final String BROKEN = """
        package com.example;

        public class BrokenDead {

            private String deadHelper(String s) {
                return s.trim();
            }

            private record Ending(int at) {
            }

            public int broken(int n) {
                return doesNotExist(n);
            }

            public int live(int n) {
                return n + 1;
            }
        }
        """;

    /**
     * A private method referenced from the broken method. It must survive: it is used.
     */
    private static final String REFERENCED = """
        package com.example;

        public class BrokenUsed {

            private int usedHelper(int n) {
                return n * 2;
            }

            public int broken(int n) {
                return usedHelper(n) + doesNotExist(n);
            }
        }
        """;

    /** The control: a clean file, same shape as RemoveDeadCodeRemovesMembersTest. */
    private static final String CLEAN = """
        package com.example;

        public class CleanDead {

            private String deadMethod(String s) {
                return s.trim();
            }

            public int live(int n) {
                return n + 1;
            }
        }
        """;

    @BeforeEach
    void setUp() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        Path pkg = service.getProjectRoot().resolve("src/main/java/com/example");
        Files.createDirectories(pkg);
        file = pkg.resolve("BrokenDead.java");
        Files.writeString(file, BROKEN);
        Files.writeString(pkg.resolve("BrokenUsed.java"), REFERENCED);
        Files.writeString(pkg.resolve("CleanDead.java"), CLEAN);
        new org.jawata.resident.workspace.OwnedReconciler(() -> service).syncBeforeCall();
        tool = new ApplyCleanupTool(() -> service,
            new org.jawata.mcp.change.RefactoringChangeCache());
        mapper = new ObjectMapper();
    }

    @Test
    @DisplayName("M6c(a): an unused private method and record are removed from a file with one compile error")
    @SuppressWarnings("unchecked")
    void itRemovesUnusedPrivateMembersOfABrokenFile() throws Exception {
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "remove_dead_code");
        args.put("filePath", "src/main/java/com/example/BrokenDead.java");
        ToolResponse resp = tool.execute(args);
        assertTrue(resp.isSuccess(), "the sweep answers: " + resp.getError());

        Map<String, Object> data = (Map<String, Object>) resp.getData();
        assertTrue(Boolean.TRUE.equals(data.get("hasChanges")),
            "the file has errors but its unused private members are dead: " + data);

        String after = Files.readString(file);
        assertAll(
            () -> assertFalse(after.contains("deadHelper"),
                "the unused private method is removed:\n" + after),
            () -> assertFalse(after.contains("Ending"),
                "the unused private record is removed:\n" + after),
            () -> assertTrue(after.contains("public int live(int n)"),
                "the live method is untouched:\n" + after));
    }

    @Test
    @DisplayName("M6c(b): a private method referenced from the broken method stays")
    void aMemberReferencedFromTheBrokenMethodStays() throws Exception {
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "remove_dead_code");
        args.put("filePath", "src/main/java/com/example/BrokenUsed.java");
        ToolResponse resp = tool.execute(args);
        assertTrue(resp.isSuccess(), "the sweep answers: " + resp.getError());

        String after = Files.readString(file.resolveSibling("BrokenUsed.java"));
        assertTrue(after.contains("usedHelper"),
            "a helper the broken method calls is still used, so it stays:\n" + after);
    }

    @Test
    @DisplayName("M6c(d): a clean file is cleaned exactly as before")
    @SuppressWarnings("unchecked")
    void aCleanFileBehavesAsBefore() throws Exception {
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "remove_dead_code");
        args.put("filePath", "src/main/java/com/example/CleanDead.java");
        ToolResponse resp = tool.execute(args);
        assertTrue(resp.isSuccess(), "the sweep answers: " + resp.getError());

        Map<String, Object> data = (Map<String, Object>) resp.getData();
        assertTrue(Boolean.TRUE.equals(data.get("hasChanges")), "it found something: " + data);

        String after = Files.readString(file.resolveSibling("CleanDead.java"));
        assertAll(
            () -> assertFalse(after.contains("deadMethod"), "the dead method is gone:\n" + after),
            () -> assertTrue(after.contains("public int live(int n)"), "the live method stays:\n" + after));
    }
}
