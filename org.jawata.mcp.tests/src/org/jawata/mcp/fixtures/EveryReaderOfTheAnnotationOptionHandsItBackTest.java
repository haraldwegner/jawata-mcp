package org.jawata.mcp.fixtures;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.catalogue.RepoFiles;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Every test class that reads the annotation-processing option or setting registers {@link AnnotationProcessingStateGuard}
 * and clears no editor store in an {@code @AfterEach}, so that no class can leave the state for the next one. Reads the
 * named source files as text; a class that is renamed or moved fails here by name, not silently.
 */
class EveryReaderOfTheAnnotationOptionHandsItBackTest {

    private static final List<String> READERS = List.of(
        "org.jawata.mcp.java.AnnotationProcessingPassTest",
        "org.jawata.mcp.java.JavaProviderBeforeBuildTest",
        "org.jawata.mcp.engine.EditorSettingsTest",
        "org.jawata.mcp.java.lsp.JavaLanguageServerConfigurationTest",
        "org.jawata.mcp.tools.AnnotationProcessingSettingTest");

    @Test
    @DisplayName("every reader of the annotation-processing state registers the guard and clears no store in an @AfterEach")
    void everyReaderHandsTheStateBack() throws IOException {
        Path root = RepoFiles.sourceOf("org.jawata.mcp.tests/src");
        assertNotNull(root, "looked for org.jawata.mcp.tests/src above " + Path.of("").toAbsolutePath());
        List<String> problems = new ArrayList<>();
        for (String name : READERS) {
            Path file = root.resolve(name.replace('.', '/') + ".java");
            assertTrue(Files.isRegularFile(file), "the reader is found: " + file);
            String text = Files.readString(file);
            if (!text.contains("AnnotationProcessingStateGuard")) {
                problems.add(name + " does not register AnnotationProcessingStateGuard");
            }
            if (clearsInAfterEach(text)) {
                problems.add(name + " calls EditorSettings.clear() in an @AfterEach");
            }
        }
        assertTrue(problems.isEmpty(), () -> problems.size() + " reader(s) do not hand the state back:\n  "
            + String.join("\n  ", problems));
    }

    /** True when an {@code @AfterEach} method's text, up to the next annotation, calls {@code EditorSettings.clear()}. */
    static boolean clearsInAfterEach(String text) {
        int at = text.indexOf("@AfterEach");
        while (at >= 0) {
            int end = text.indexOf('@', at + 1);
            String body = end < 0 ? text.substring(at) : text.substring(at, end);
            if (body.contains("EditorSettings.clear()")) {
                return true;
            }
            at = text.indexOf("@AfterEach", at + 1);
        }
        return false;
    }
}
