package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes K23: the engine reported that a reviewer told not to write, and a tester that only ran tests, each changed three Java files
 * another lead's developer had written, because a hire's census is everything that changed in the folder while it ran.
 */
class CensusCreditTest {

    private static final Path TOP = Path.of("/repo");

    @Test
    @DisplayName("a file only another lead's hire is recorded as writing is not credited to this hire")
    void aFileOfAnotherAccountIsNotCredited() {
        Map<String, Set<String>> writers = Map.of("Theirs.java", Set.of("plan-dev-of-other-lead"));

        CensusCredit.Split split = CensusCredit.split(List.of("Theirs.java"), "plan-reviewer", TOP,
            (top, file) -> writers.getOrDefault(file, Set.of()), (writer, account) -> writer.equals(account));

        assertEquals(List.of(), split.credited(), "the reviewer was credited with a file another lead's developer wrote");
        assertEquals(Map.of("Theirs.java", List.of("plan-dev-of-other-lead")), split.others());
    }

    @Test
    @DisplayName("a file this hire or a hire under it wrote, and a file no call recorded, stay credited")
    void ownAndUnrecordedFilesStayCredited() {
        Map<String, Set<String>> writers = Map.of("Mine.java", Set.of("plan-lead"), "Sub.java", Set.of("plan-sub", "plan-dev-of-other-lead"));

        CensusCredit.Split split = CensusCredit.split(List.of("Mine.java", "Sub.java", "Shell.txt"), "plan-lead", TOP,
            (top, file) -> writers.getOrDefault(file, Set.of()), (writer, account) -> writer.equals(account) || writer.equals("plan-sub"));

        assertEquals(List.of("Mine.java", "Sub.java", "Shell.txt"), split.credited(),
            "its own file, a file its hire co-wrote, and a file nobody recorded (a shell's) must stay with the census");
        assertEquals(Map.of(), split.others());
    }
}
