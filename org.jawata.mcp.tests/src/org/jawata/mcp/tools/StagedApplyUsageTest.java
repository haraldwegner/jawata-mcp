package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.catalogue.RepoFiles;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 35a C2fix-8: the staged rename and the staged apply share one apply sequence, StagedApply.
 *
 * <p>Reads the production source text, as AResultConditionedAssertionIsDeclaredTest does, so the
 * test fails on the text of the router and the tool, not on a compile error.</p>
 */
class StagedApplyUsageTest {

    private static final String PRODUCTION_SOURCES = "org.jawata.mcp/src";
    private static final String DIRECT_CALL = "GatedApply.perform(";
    private static final String SHARED_CALL = "StagedApply.perform(";

    @Test
    @DisplayName("35a C2fix-8: the rename router applies through the shared sequence, not a copy of it")
    void renameSymbolRouterAppliesThroughTheSharedSequence() throws IOException {
        String source = sourceOf("RenameSymbolRouter");
        assertFalse(source.contains(DIRECT_CALL),
            "RenameSymbolRouter calls GatedApply.perform itself; it must call StagedApply.perform");
        assertTrue(source.contains(SHARED_CALL),
            "RenameSymbolRouter does not call StagedApply.perform");
    }

    @Test
    @DisplayName("35a C2fix-8: the apply tool applies through the shared sequence, not a copy of it")
    void applyRefactoringToolAppliesThroughTheSharedSequence() throws IOException {
        String source = sourceOf("ApplyRefactoringTool");
        assertFalse(source.contains(DIRECT_CALL),
            "ApplyRefactoringTool calls GatedApply.perform itself; it must call StagedApply.perform");
        assertTrue(source.contains(SHARED_CALL),
            "ApplyRefactoringTool does not call StagedApply.perform");
    }

    @Test
    @DisplayName("35a C2fix-8: the file reading found real source text naming each class")
    void theReadFoundTheClassesSource() throws IOException {
        for (String name : new String[] {"RenameSymbolRouter", "ApplyRefactoringTool"}) {
            String source = sourceOf(name);
            assertFalse(source.isBlank(), name + ": the source read was empty");
            assertTrue(source.contains("class " + name), name + ": the source read does not name the class");
        }
    }

    private static String sourceOf(String simpleName) throws IOException {
        Path root = RepoFiles.sourceOf(PRODUCTION_SOURCES);
        assertNotNull(root, "looked for " + PRODUCTION_SOURCES + " above " + Path.of("").toAbsolutePath());
        Path file = root.resolve("org/jawata/mcp/tools/" + simpleName + ".java");
        return Files.readString(file);
    }
}
