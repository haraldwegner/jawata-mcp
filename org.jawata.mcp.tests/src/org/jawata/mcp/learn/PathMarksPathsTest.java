package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.access.CallPlaces;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.1 E10.3: the two path cases of the marks. Both show their worth only on the CI runs of Windows and macOS: on Linux the first proves no
 * more than the comparison itself, the second is skipped.
 */
class PathMarksPathsTest {

    @TempDir
    Path scratch;

    /** The path of the row of the spec file itself in the marks of a record with that one spec waiting for sign-off (not the row of the folder). */
    private static String pathOfSpecRow(Path spec) {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("s1");
        sprint.setDocumentStep(DocumentStep.SPEC, spec.toString(), DocumentStepState.IN_PROGRESS);
        AuditFixtures.signOffRawSpec(sprint);
        JsonNode marks = ProjectSnapshot.of(record).path("marks");
        String folder = CallPlaces.comparable(spec.getParent().toString());
        for (JsonNode row : marks) {
            if (row.path("mark").asText().equals("WAITS") && !row.path("path").asText().equals(folder)) {
                return row.path("path").asText();
            }
        }
        throw new AssertionError("no WAITS row for the spec " + spec + " in " + marks);
    }

    private static boolean linked(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (IOException | UnsupportedOperationException | SecurityException noLink) {
            return false;
        }
    }

    @Test
    @DisplayName("(8) a document reached through a symbolic link gets the same path in its row as the document given by its real place")
    void aPathThroughALinkIsTheSamePath() throws IOException {
        Path real = Files.createDirectories(scratch.resolve("real"));
        Path spec = real.resolve("spec.md");
        Files.writeString(spec, "the spec");
        Path link = scratch.resolve("link");
        assumeTrue(linked(link, real), "symbolic links need a privilege on Windows, so the link could not be made here");

        String viaLink = pathOfSpecRow(link.resolve("spec.md"));
        String byRealPlace = pathOfSpecRow(spec);

        assertEquals(byRealPlace, viaLink);
        assertFalse(viaLink.contains("/link/"), viaLink);
    }

    @Test
    @DisplayName("(9) a path in Windows' mixed spelling compares equal to the same path in forward slashes")
    void aMixedSpellingComparesEqual() {
        // No assumption: no budget pattern of build/expected-aborts.* words a skip for "only on Windows". On Linux the drive letter is a folder name
        // of the working directory and the backslashes are turned into slashes after the path is made absolute, so the two spellings meet there too;
        // the drive letter's own case (a real C:) is met only on Windows.
        assertEquals(CallPlaces.comparable("C:/plans/s1/spec.md"), CallPlaces.comparable("C:\\plans\\s1/spec.md"));
    }
}
