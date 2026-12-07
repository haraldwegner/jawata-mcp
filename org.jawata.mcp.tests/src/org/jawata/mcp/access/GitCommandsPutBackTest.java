package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * 28hb-84 (K27): the hires of one team work in one folder, so a git command that puts files back or takes them away in a worker's shell
 * takes every other hire's uncommitted work with it. {@link GitCommands#refusal} refuses those commands, and the ones that make or move
 * commits beside {@code git commit}; a worker that wants a file of its own thrown away tells its lead, who holds jawata's git tool.
 */
class GitCommandsPutBackTest {

    /** Git's main porcelain commands as {@code git help -a} lists them (git 2.x, read 2026-12-07): the population the verdicts are for. */
    private static final List<String> PORCELAIN = List.of("add", "am", "archive", "bisect", "branch", "bundle", "checkout", "cherry-pick",
        "citool", "clean", "clone", "commit", "describe", "diff", "fetch", "format-patch", "gc", "gitk", "grep", "gui", "init", "log",
        "maintenance", "merge", "mv", "notes", "pull", "push", "range-diff", "rebase", "reset", "restore", "revert", "rm", "shortlog", "show",
        "sparse-checkout", "stash", "status", "submodule", "switch", "tag", "worktree");

    /** The ones a worker's shell refuses: they put back or remove work in the shared folder, or make or move commits. */
    private static final Set<String> REFUSED = Set.of("am", "bisect", "checkout", "cherry-pick", "clean", "commit", "merge", "pull", "push",
        "rebase", "reset", "restore", "revert", "sparse-checkout", "stash", "switch");

    private static boolean refused(String command) {
        return GitCommands.refusal(command).isPresent();
    }

    @Test
    @DisplayName("a command that puts back or removes uncommitted work is refused, and the sentence names the lead's discard")
    void whatPutsBackOrRemovesUncommittedWorkIsRefused() {
        List<Executable> checks = new ArrayList<>();
        for (String command : List.of("git checkout -- .", "git checkout HEAD -- src/A.java", "git checkout main", "git switch main",
            "git restore .", "git restore --staged --worktree A.java", "git stash", "git stash push -u", "git stash pop", "git stash drop",
            "git reset --hard", "git reset --hard HEAD~1", "git reset HEAD~1", "git clean -fd", "git -C /repo clean -fdx",
            "git sparse-checkout set src", "git bisect start", "ls && git stash", "bash -c \"git checkout -- .\"", "timeout 5 git restore .")) {
            checks.add(() -> assertTrue(refused(command), command + " is not refused"));
            checks.add(() -> assertTrue(GitCommands.refusal(command).orElse("").contains("discard"),
                command + ": the refusal does not say that the lead throws a file away with discard: " + GitCommands.refusal(command).orElse("")));
        }
        assertAll(checks);
    }

    @Test
    @DisplayName("a command that makes or moves commits beside git commit is refused as a commit is")
    void whatMakesOrMovesCommitsIsRefused() {
        List<Executable> checks = new ArrayList<>();
        for (String command : List.of("git rebase main", "git merge feature", "git pull", "git pull --rebase origin main", "git revert HEAD",
            "git cherry-pick abc123", "git am fix.patch")) {
            checks.add(() -> assertTrue(refused(command), command + " is not refused"));
        }
        assertAll(checks);
    }

    @Test
    @DisplayName("a command that only reads, or only says what a put-back would do, runs")
    void readsAndDryRunsAreNotRefused() {
        List<Executable> checks = new ArrayList<>();
        for (String command : List.of("git status", "git diff", "git log --grep stash", "git show HEAD:src/A.java", "git blame A.java",
            "git stash list", "git stash show -p", "git clean -n", "git clean -nd", "git clean --dry-run -d", "git add A.java", "git rm A.java",
            "git mv A.java B.java", "echo git stash", "echo git checkout -- .", "git", "git -C /repo", "git stash list && git status")) {
            checks.add(() -> assertFalse(refused(command), command + " is refused: " + GitCommands.refusal(command).orElse("")));
        }
        assertAll(checks);
    }

    @Test
    @DisplayName("every main porcelain command of git has its verdict: sixteen are refused, the others run")
    void everyPorcelainCommandHasItsVerdict() {
        Set<String> refusedNow = new TreeSet<>();
        for (String name : PORCELAIN) {
            if (refused("git " + name)) {
                refusedNow.add(name);
            }
        }
        assertEquals(new TreeSet<>(REFUSED), refusedNow, "the porcelain commands a worker's shell refuses");
        assertEquals(43, PORCELAIN.size(), "the population the verdicts were given for");
    }
}
