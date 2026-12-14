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

        CensusCredit.Split split = CensusCredit.split(List.of("Theirs.java"), "plan-reviewer", TOP, (top,file) -> writers.getOrDefault(file,Set.of()), (writer,account) -> writer.equals(account), file -> java.util.Optional.empty());

        assertEquals(List.of(), split.credited(), "the reviewer was credited with a file another lead's developer wrote");
        assertEquals(Map.of("Theirs.java", List.of("plan-dev-of-other-lead")), split.others());
    }

    @Test
    @DisplayName("a file this hire or a hire under it wrote, and a file no call recorded, stay credited")
    void ownAndUnrecordedFilesStayCredited() {
        Map<String, Set<String>> writers = Map.of("Mine.java", Set.of("plan-lead"), "Sub.java", Set.of("plan-sub", "plan-dev-of-other-lead"));

        CensusCredit.Split split = CensusCredit.split(List.of("Mine.java","Sub.java","Shell.txt"), "plan-lead", TOP, (top,file) -> writers.getOrDefault(file,Set.of()), (writer,account) -> writer.equals(account) || writer.equals("plan-sub"), file -> java.util.Optional.empty());

        assertEquals(List.of("Mine.java", "Sub.java", "Shell.txt"), split.credited(),
            "its own file, a file its hire co-wrote, and a file nobody recorded (a shell's) must stay with the census");
        assertEquals(Map.of(), split.others());
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0 S3 (28hb-111): a file no call recorded that another running hire claims is that hire's, not credited here")
    void anUnrecordedFileAnotherRunningHireClaimsIsTheirs() {
        // The stop of 2026-12-07: a read-only piece was reported as changing the plan, the ledger and three evidence files, which hires beside
        // it wrote with their own editors inside their own claims, so no call recorded who wrote them.
        Map<String, Set<String>> writers = Map.of("Mine.java", Set.of("plan-piece"));
        Map<String, String> claimedBy = Map.of("plan.md", "plan-sibling", "evidence.md", "plan-sibling");

        CensusCredit.Split split = CensusCredit.split(List.of("Mine.java", "plan.md", "evidence.md"), "plan-piece", TOP,
            (top, file) -> writers.getOrDefault(file, Set.of()), (writer, account) -> writer.equals(account),
            file -> java.util.Optional.ofNullable(claimedBy.get(file)));

        assertEquals(List.of("Mine.java"), split.credited(), "a file another running hire claims was credited to this hire");
        assertEquals(Map.of("plan.md", List.of("plan-sibling"), "evidence.md", List.of("plan-sibling")), split.others(),
            "the files another running hire claims are not named as that hire's");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0, the architect's C2b finding 1: a file no call recorded and nobody else claims stays this hire's while others work beside it")
    void anUnrecordedFileNobodyElseClaimsStaysCreditedWhileOthersWork() {
        // A developer's file made by its own shell (a generated file, a git mv) while another chief engineer runs beside it: no call recorded
        // it and no other hire claims it. Since 8e549fe8 it left changedFiles, so it was neither committed nor told to its lead.
        CensusCredit.Split split = CensusCredit.split(List.of("Generated.java"), "plan-dev", TOP, (top, file) -> Set.of(),
            (writer, account) -> writer.equals(account), file -> java.util.Optional.empty());

        assertEquals(List.of("Generated.java"), split.credited(), "a hire's own unrecorded file was not credited, so no commit takes it");
        assertEquals(Map.of(), split.others());
    }

    @Test
    @DisplayName("2e W16: of the credited files, the ones no call recorded are told apart, so a report counts them and names only the files a write was recorded for; they stay credited")
    void theCreditedFilesNoCallRecordedAreToldApart() {
        Map<String, Set<String>> writers = Map.of("Mine.java", Set.of("plan-dev"), "Sub.java", Set.of("plan-sub"));
        List<String> credited = CensusCredit.split(List.of("Mine.java", "Sub.java", "AnotherTrack.md", "out.log"), "plan-dev", TOP,
            (top, file) -> writers.getOrDefault(file, Set.of()), (writer, account) -> writer.equals(account) || writer.equals("plan-sub"),
            file -> java.util.Optional.empty()).credited();

        assertEquals(List.of("Mine.java", "Sub.java", "AnotherTrack.md", "out.log"), credited, "CONTROL: the split credits all four, as before");
        assertEquals(List.of("AnotherTrack.md", "out.log"), CensusCredit.unrecorded(credited, TOP, (top, file) -> writers.getOrDefault(file, Set.of())),
            "the files with no recorded write are not the two nobody's call wrote");
    }
}
