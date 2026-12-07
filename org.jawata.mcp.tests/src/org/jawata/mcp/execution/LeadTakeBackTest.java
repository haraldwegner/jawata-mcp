package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.agent.OwnCodeTakeBack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What a lead's take-back must leave alone: the files hires outside its own tree wrote while it ran (28hb-60). */
class LeadTakeBackTest {

    @Test
    void aRunningHireOutsideTheTreeMeansOthersWorked() {
        assertTrue(LeadTakeBack.othersWorked("lead", List.of("other"), List.of()));
    }

    @Test
    void noRunningAndNoEndedHireMeansNobodyElseWorked() {
        assertFalse(LeadTakeBack.othersWorked("lead", List.of(), List.of()));
    }

    @Test
    void anEndedHireOfTheLeadItselfIsNotOutsideTheTree() {
        HireRegistry.Event child = new HireRegistry.Event("finished", "childA", "n", "s", "b", "lead", null);
        assertFalse(LeadTakeBack.othersWorked("lead", List.of(), List.of(child)));
    }

    @Test
    void aGrandchildOfTheLeadIsInsideTheTree() {
        HireRegistry.Event child = new HireRegistry.Event("finished", "A", "n", "s", "b", "lead", null);
        HireRegistry.Event grandchild = new HireRegistry.Event("finished", "B", "n", "s", "b", "A", null);
        assertFalse(LeadTakeBack.othersWorked("lead", List.of(), List.of(child, grandchild)));
    }

    @Test
    void aGrandchildListedBeforeItsParentIsStillInsideTheTree() {
        HireRegistry.Event child = new HireRegistry.Event("finished", "A", "n", "s", "b", "lead", null);
        HireRegistry.Event grandchild = new HireRegistry.Event("finished", "B", "n", "s", "b", "A", null);
        assertFalse(LeadTakeBack.othersWorked("lead", List.of(), List.of(grandchild, child)));
    }

    @Test
    void anEndedHireOfAnotherLeadMeansOthersWorked() {
        HireRegistry.Event other = new HireRegistry.Event("finished", "C", "n", "s", "b", "other", null);
        assertTrue(LeadTakeBack.othersWorked("lead", List.of(), List.of(other)));
    }

    @Test
    void withOthersWorkingTheLeadKeepsOnlyWhatItWrote() {
        TreeAttribution.FileChange newFile = new TreeAttribution.FileChange("New60.java", null, "x\n", true);
        TreeAttribution.FileChange edit = new TreeAttribution.FileChange("Foo.java", "a\n", "b\n", true);
        TreeAttribution.FileChange own = new TreeAttribution.FileChange("Gen.java", null, "g\n", true);
        TreeAttribution.Attribution kept = new TreeAttribution.Attribution(
            Optional.of(List.of("Foo.java", "Gen.java", "New60.java")), "basis",
            Optional.of(new TreeAttribution.Changes(List.of(newFile, edit, own), List.of())));
        TreeAttribution.Attribution seen = LeadTakeBack.seen(kept, true, Set.of("Gen.java"));
        assertEquals(List.of("Gen.java"), seen.changed().orElseThrow());
        assertEquals(List.of("Gen.java"),
            seen.changes().orElseThrow().shown().stream().map(TreeAttribution.FileChange::path).toList());
    }

    @Test
    void withNobodyElseWorkingTheLeadKeepsEverythingItSaw() {
        TreeAttribution.FileChange newFile = new TreeAttribution.FileChange("New60.java", null, "x\n", true);
        TreeAttribution.FileChange edit = new TreeAttribution.FileChange("Foo.java", "a\n", "b\n", true);
        TreeAttribution.Attribution kept = new TreeAttribution.Attribution(
            Optional.of(List.of("Foo.java", "New60.java")), "basis",
            Optional.of(new TreeAttribution.Changes(List.of(newFile, edit), List.of())));
        assertSame(kept, LeadTakeBack.seen(kept, false, Set.of("Gen.java")));
    }

    @Test
    void onARealRepositoryOthersWorkingKeepsTheOtherHiresFilesAndNobodyElseWorkingPutsThemBack(@TempDir Path dir) throws Exception {
        Path repo = Files.createDirectory(dir.resolve("repo"));
        HostProcesses host = HostProcesses.system();
        host.run(HostCommand.of(List.of("git", "init", "-q")).in(repo));
        // 4.6.32 CI on Windows: git there converts line endings on checkout by default, so the restored file read "old\r\n"
        host.run(HostCommand.of(List.of("git", "config", "core.autocrlf", "false")).in(repo));
        Files.writeString(repo.resolve("Foo.java"), "old\n");
        host.run(HostCommand.of(List.of("git", "add", "Foo.java")).in(repo));
        host.run(HostCommand.of(List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe", "commit", "-qm", "base")).in(repo));
        Files.writeString(repo.resolve("Foo.java"), "new\n");
        Files.writeString(repo.resolve("New60.java"), "x\n");
        TreeAttribution.Attribution attributed = new TreeAttribution.Attribution(
            Optional.of(List.of("Foo.java", "New60.java")), "basis",
            Optional.of(new TreeAttribution.Changes(List.of(
                new TreeAttribution.FileChange("Foo.java", "old\n", "new\n", true),
                new TreeAttribution.FileChange("New60.java", null, "x\n", true)), List.of())));

        OwnCodeTakeBack.of(host, repo.toString(), LeadTakeBack.seen(attributed, true, Set.of()));
        assertTrue(Files.exists(repo.resolve("New60.java")));
        assertEquals("new\n", Files.readString(repo.resolve("Foo.java")));

        OwnCodeTakeBack.of(host, repo.toString(), LeadTakeBack.seen(attributed, false, Set.of()));
        assertFalse(Files.exists(repo.resolve("New60.java")));
        assertEquals("old\n", Files.readString(repo.resolve("Foo.java")));
    }
}
