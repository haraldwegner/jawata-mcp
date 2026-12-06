package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.execution.WrittenFiles;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28hb-55: a pm that still runs has no answer in the registry, so its commit could not know its files. The files its own tool calls named are
 * recorded in WrittenFiles, and the commit reads them. A pm is simulated by a ledger plan, and by never recording an answer for it.
 */
class GitToolPmCommitTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private PlanLedger ledger;
    private GitTool tool;

    @BeforeEach
    void aRepositoryWithOneCommit() throws Exception {
        repo = Files.createDirectories(work.resolve("repo"));
        for (List<String> step : List.of(List.of("init", "-q", "-b", "main"), List.of("config", "user.name", "Person"),
            List.of("config", "user.email", "person@example.invalid"), List.of("config", "core.autocrlf", "false"))) {
            gitIn(step.toArray(String[]::new));
        }
        Files.writeString(repo.resolve("a.txt"), "one\n");
        gitIn("add", "a.txt");
        gitIn("commit", "-q", "-m", "start");
        ledger = new PlanLedger();
        tool = new GitTool(ledger);
    }

    private String gitIn(String... command) {
        List<String> line = new ArrayList<>(List.of("git", "-C", repo.toString()));
        line.addAll(List.of(command));
        HostProcessOutcome ran;
        try {
            ran = HostProcesses.system().run(HostCommand.of(line).in(repo).waitingAtMost(Duration.ofSeconds(60)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        assertTrue(ran.succeeded(), String.join(" ", line) + ": " + ran.output());
        return ran.output().strip();
    }

    /** A running pm: a plan of one step, passed or not, and no answer recorded for it. */
    private String runningPm(boolean passed) {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        if (passed) {
            ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan.toString();
    }

    private ToolResponse commitOf(String plan) {
        return tool.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("planId", plan).put("message", "the pm's note"));
    }

    @Test
    @DisplayName("28hb-55: a running pm commits exactly the document it wrote itself, recorded with its absolute path")
    void aRunningPmCommitsWhatItWrote() throws Exception {
        String plan = runningPm(true);
        Files.createDirectories(repo.resolve("docs"));
        Files.writeString(repo.resolve("docs/note.md"), "the pm's note\n");
        WrittenFiles.shared().record(plan, List.of(repo.resolve("docs/note.md").toString()));

        ToolResponse answer = commitOf(plan);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("docs/note.md", gitIn("show", "--name-only", "--format=", "HEAD"), "the commit did not hold the note alone");
        assertTrue(String.valueOf(answer.getData()).contains("files=[docs/note.md]"), "the answer does not list the note: " + answer.getData());
    }

    @Test
    @DisplayName("28hb-55: another changed file that nobody recorded for the pm stays uncommitted")
    void aFileNobodyRecordedForThePmStaysOut() throws Exception {
        String plan = runningPm(true);
        Files.writeString(repo.resolve("note.md"), "the pm's note\n");
        Files.writeString(repo.resolve("a.txt"), "two\n");
        Files.writeString(repo.resolve("stranger.txt"), "somebody else's\n");
        WrittenFiles.shared().record(plan, List.of(repo.resolve("note.md").toString()));

        ToolResponse answer = commitOf(plan);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("note.md", gitIn("show", "--name-only", "--format=", "HEAD"), "the commit held more than the recorded note");
        String status = gitIn("status", "--porcelain");
        assertTrue(status.contains("a.txt") && status.contains("stranger.txt"), "an unrecorded file was committed or lost: " + status);
        assertFalse(String.valueOf(answer.getData()).contains("stranger.txt"), "the answer lists a file nobody recorded: " + answer.getData());
    }

    @Test
    @DisplayName("28hb-55: a file the pm recorded outside the repository does not break the commit and is not committed")
    void aFileOutsideTheRepositoryIsDropped() throws Exception {
        String plan = runningPm(true);
        Path elsewhere = Files.createDirectories(work.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("away.md"), "not in the repository\n");
        Files.writeString(repo.resolve("note.md"), "the pm's note\n");
        WrittenFiles.shared().record(plan, List.of(elsewhere.resolve("away.md").toString(), repo.resolve("note.md").toString()));

        ToolResponse answer = commitOf(plan);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("note.md", gitIn("show", "--name-only", "--format=", "HEAD"), "the commit did not hold the document inside alone");
        assertFalse(String.valueOf(answer.getData()).contains("away.md"), "the answer lists the file outside: " + answer.getData());
    }

    @Test
    @DisplayName("28hb-65: a running pm commits the file an ended hire under it wrote, and leaves another lead's hire's file out")
    void aRunningPmCommitsWhatAHireUnderItWrote() throws Exception {
        String plan = runningPm(true);
        String underIt = "plan-under-" + System.nanoTime();
        String elsewhere = "plan-elsewhere-" + System.nanoTime();
        org.jawata.mcp.execution.HireRegistry.shared().startedBy(underIt, plan);
        org.jawata.mcp.execution.HireRegistry.shared().startedBy(elsewhere, "plan-another-lead-" + System.nanoTime());
        Files.writeString(repo.resolve("fix.md"), "the hire's fix\n");
        Files.writeString(repo.resolve("theirs.md"), "another lead's note\n");
        WrittenFiles.shared().record(underIt, List.of(repo.resolve("fix.md").toString()));
        WrittenFiles.shared().record(elsewhere, List.of(repo.resolve("theirs.md").toString()));

        ToolResponse answer = commitOf(plan);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("fix.md", gitIn("show", "--name-only", "--format=", "HEAD"), "the commit did not hold the hire's file alone");
        assertTrue(gitIn("status", "--porcelain").contains("theirs.md"), "another lead's hire's file was committed or lost");
    }

    @Test
    @DisplayName("28hb-55: a running pm with no recorded write is refused with CHANGES_UNKNOWN")
    void aRunningPmWithNothingRecordedIsRefused() throws Exception {
        String plan = runningPm(true);
        Files.writeString(repo.resolve("a.txt"), "two\n");

        ToolResponse refused = commitOf(plan);

        assertFalse(refused.isSuccess());
        assertEquals("CHANGES_UNKNOWN", refused.getError().getCode());
    }

    @Test
    @DisplayName("28hb-55: a running pm whose plan has an unpassed step is refused with CHECKS_NOT_PASSED even though it wrote a document")
    void aRunningPmWithAnUnpassedStepIsRefused() throws Exception {
        String plan = runningPm(false);
        Files.writeString(repo.resolve("note.md"), "the pm's note\n");
        WrittenFiles.shared().record(plan, List.of(repo.resolve("note.md").toString()));

        ToolResponse refused = commitOf(plan);

        assertFalse(refused.isSuccess());
        assertEquals("CHECKS_NOT_PASSED", refused.getError().getCode());
    }

    @Test
    @DisplayName("28hb-55: a recorded file that is unchanged against HEAD is not committed, and alone it leaves CHANGES_UNKNOWN")
    void aRecordedFileUnchangedAgainstHeadIsNotCommitted() throws Exception {
        String plan = runningPm(true);
        String before = gitIn("rev-parse", "HEAD");
        WrittenFiles.shared().record(plan, List.of(repo.resolve("a.txt").toString()));

        ToolResponse refused = commitOf(plan);

        assertFalse(refused.isSuccess());
        assertEquals("CHANGES_UNKNOWN", refused.getError().getCode());
        assertEquals(before, gitIn("rev-parse", "HEAD"), "a commit was made for a file that did not change");
    }
}
