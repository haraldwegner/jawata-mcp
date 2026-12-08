package org.jawata.mcp.java;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.jdt.core.ICompilationUnit;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * 28h z162: a Java file that is on disk inside a loaded project's source folder is that project's source,
 * whether or not the engine's picture of the folder has caught up with the disk. An agent writes a file with
 * its own editor and calls a jawata tool on it at once; in the release gate of 4.6.34 a test doing exactly that
 * was answered NOT_A_JAVA_SOURCE (ExtractMethodToolTest#declaredInSelectionUsedAfter_isReturned), and on
 * 2026-11-27 another test of that class was answered so for a file of a project loaded a moment before. Alone
 * both passed: whether the file was found depended on when the engine had last read the folder.
 */
class AFileWrittenAfterTheLoadIsFoundTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private static final String NEW_CLASS = """
        package com.example;

        public class WrittenAfterTheLoad {
            int one() { return 1; }
        }
        """;

    @Test
    @DisplayName("a file written into a package the engine has already read is found at once, not answered as no Java source")
    void aFileWrittenIntoAPackageTheEngineHasReadIsFound() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        Path folder = helper.getTempDirectory().resolve("simple-maven/src/main/java/com/example");
        // the engine reads the package before the file exists, as any earlier call on a file beside it does
        ICompilationUnit beside = service.getCompilationUnit(folder.resolve("RefactoringTarget.java"));
        assertNotNull(beside, "the fixture's own file was not found; the test cannot say anything");
        ((org.eclipse.jdt.core.IPackageFragment) beside.getParent()).getCompilationUnits();

        Path written = folder.resolve("WrittenAfterTheLoad.java");
        Files.writeString(written, NEW_CLASS);

        assertAll(
            () -> assertNotNull(service.getCompilationUnit(written),
                "a file written after the package was read is not found: a tool answers NOT_A_JAVA_SOURCE for it"),
            () -> assertNotNull(service.getCompilationUnit(folder.resolve("RefactoringTarget.java")),
                "the file beside it is no longer found"));
    }

    @Test
    @DisplayName("a file written right after the load is found at once")
    void aFileWrittenRightAfterTheLoadIsFound() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        Path written = helper.getTempDirectory().resolve("simple-maven/src/main/java/com/example/WrittenAfterTheLoad.java");
        Files.writeString(written, NEW_CLASS);

        assertNotNull(service.getCompilationUnit(written),
            "a file written after the load is not found: a tool answers NOT_A_JAVA_SOURCE for it");
    }
}
