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
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-218: git(action=commit) with files and no plan id commits exactly the named files, whether or not a hire wrote them, and refuses a path
 * outside the repository or one git shows no change for.
 */
class GitToolNamedFilesCommitTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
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
        tool = new GitTool(new PlanLedger());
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

    @Test
    @DisplayName("28hb-218: main commits an untracked file no hire wrote, named from the top folder")
    void anUntrackedFileNamedByItsRelativePath() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "main's note\n");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "main's note");
        arguments.putArray("files").add("b.txt");
        ToolResponse answer = tool.execute(arguments);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("b.txt", gitIn("show", "--name-only", "--format=", "HEAD"), "the commit did not hold the named file alone");
        assertTrue(String.valueOf(answer.getData()).contains("files=[b.txt]"), "the answer does not list the file: " + answer.getData());
    }

    @Test
    @DisplayName("28hb-218: the same with an absolute path")
    void anUntrackedFileNamedByItsAbsolutePath() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "main's note\n");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "main's note");
        arguments.putArray("files").add(repo.toRealPath().resolve("b.txt").toString());
        ToolResponse answer = tool.execute(arguments);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("b.txt", gitIn("show", "--name-only", "--format=", "HEAD"), "the commit did not hold the named file alone");
        assertTrue(String.valueOf(answer.getData()).contains("files=[b.txt]"), "the answer does not list the file from the top folder: " + answer.getData());
    }

    @Test
    @DisplayName("28hb-218: a modified and an untracked file named together land in one commit, and a third changed file stays uncommitted")
    void twoNamedFilesInOneCommitAndTheThirdStaysOut() throws Exception {
        Files.writeString(repo.resolve("a.txt"), "two\n");
        Files.writeString(repo.resolve("b.txt"), "new\n");
        Files.writeString(repo.resolve("c.txt"), "somebody else's\n");
        String before = gitIn("rev-parse", "HEAD");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "two files");
        arguments.putArray("files").add("a.txt").add("b.txt");
        ToolResponse answer = tool.execute(arguments);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("a.txt\nb.txt", gitIn("show", "--name-only", "--format=", "HEAD"), "the commit did not hold the two named files alone");
        assertEquals(before, gitIn("rev-parse", "HEAD~1"), "the two files did not land in one commit");
        assertTrue(gitIn("status", "--porcelain").contains("c.txt"), "the file that was not named was committed or lost");
    }

    @Test
    @DisplayName("28hb-218: a path outside the repository is refused with OUTSIDE_REPOSITORY, naming it, and nothing is committed")
    void aPathOutsideTheRepositoryIsRefused() throws Exception {
        Path outside = work.resolve("outside.txt");
        Files.writeString(outside, "not in the repository\n");
        Files.writeString(repo.resolve("b.txt"), "inside\n");
        String before = gitIn("rev-parse", "HEAD");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "note");
        arguments.putArray("files").add("b.txt").add(outside.toString());
        ToolResponse refused = tool.execute(arguments);

        assertFalse(refused.isSuccess());
        assertEquals("OUTSIDE_REPOSITORY", refused.getError().getCode());
        assertTrue(refused.getError().getMessage().contains(outside.toString()), "the answer does not name the path: " + refused.getError().getMessage());
        assertEquals(before, gitIn("rev-parse", "HEAD"), "a commit was made although one path was outside");
    }

    @Test
    @DisplayName("28hb-218: a tracked file with no change is refused with NOT_A_CHANGE, naming it, and the valid file beside it is not committed either")
    void anUnchangedTrackedFileIsRefused() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "valid\n");
        String before = gitIn("rev-parse", "HEAD");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "note");
        arguments.putArray("files").add("b.txt").add("a.txt");
        ToolResponse refused = tool.execute(arguments);

        assertFalse(refused.isSuccess());
        assertEquals("NOT_A_CHANGE", refused.getError().getCode());
        assertTrue(refused.getError().getMessage().contains("a.txt"), "the answer does not name the file: " + refused.getError().getMessage());
        assertEquals(before, gitIn("rev-parse", "HEAD"), "a commit was made although one file had no change");
    }

    @Test
    @DisplayName("28hb-218: a message with an AI agent as co-author is refused with AGENT_ATTRIBUTION when files are given, and nothing is committed")
    void anAgentCoAuthorIsRefusedForNamedFiles() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "main's note\n");
        String before = gitIn("rev-parse", "HEAD");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("message", "note\n\nCo-authored-by: Claude <noreply@anthropic.com>");
        arguments.putArray("files").add("b.txt");
        ToolResponse refused = tool.execute(arguments);

        assertFalse(refused.isSuccess());
        assertEquals("AGENT_ATTRIBUTION", refused.getError().getCode());
        assertEquals(before, gitIn("rev-parse", "HEAD"), "a commit was made despite the agent co-author");
    }

    @Test
    @DisplayName("28hb-218: a plan id and files together are refused as an invalid parameter naming files")
    void aPlanIdAndFilesTogetherAreRefused() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "main's note\n");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("planId", "plan-1").put("message", "note");
        arguments.putArray("files").add("b.txt");
        ToolResponse refused = tool.execute(arguments);

        assertFalse(refused.isSuccess());
        assertEquals("INVALID_PARAMETER", refused.getError().getCode());
        assertTrue(refused.getError().getMessage().contains("files"), "the answer does not name files: " + refused.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-218: a tracked file deleted from disk and named is committed as a deletion")
    void aDeletedTrackedFileIsCommittedAsADeletion() throws Exception {
        Files.delete(repo.resolve("a.txt"));

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "remove a");
        arguments.putArray("files").add("a.txt");
        ToolResponse answer = tool.execute(arguments);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("D\ta.txt", gitIn("show", "--name-status", "--format=", "HEAD"), "the commit did not delete the file");
    }

    @Test
    @DisplayName("28hb-324 (b): a named path that is staged as a deletion and gone from disk is committed by files=[a.txt] as a deletion")
    void aDeletionAlreadyStagedAndNamedIsCommittedAsADeletion() throws Exception {
        gitIn("rm", "-q", "a.txt");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "remove a");
        arguments.putArray("files").add("a.txt");
        ToolResponse answer = tool.execute(arguments);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("D\ta.txt", gitIn("show", "--name-status", "--format=", "HEAD"), "the commit did not delete the file");
    }

    @Test
    @DisplayName("28hb-219: a named-files commit with a blank message is refused as an invalid parameter naming message, and nothing is committed")
    void aBlankMessageIsRefusedForNamedFiles() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "main's note\n");
        String before = gitIn("rev-parse", "HEAD");

        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "");
        arguments.putArray("files").add("b.txt");
        ToolResponse refused = tool.execute(arguments);

        assertFalse(refused.isSuccess());
        assertEquals("INVALID_PARAMETER", refused.getError().getCode());
        assertTrue(refused.getError().getMessage().contains("message"), "the answer does not name message: " + refused.getError().getMessage());
        assertEquals(before, gitIn("rev-parse", "HEAD"), "a commit was made with a blank message");
        assertTrue(gitIn("status", "--porcelain").contains("b.txt"), "the changed file is no longer uncommitted");
    }
}
