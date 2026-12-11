package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.RecordPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 1.3 part B2b: the git adapter of the project record's port commits the record file alone and pushes the current branch to its upstream, never
 * forced; a refused push leaves the commit, and a file outside any git work tree publishes nothing. Every repository is made inside the test.
 */
class GitRecordPublisherTest {

    @TempDir
    Path folder;

    private Path bare;
    private Path work;
    private Path recordFile;

    @BeforeEach
    void aWorkTreeWithABareRemoteAndAnUpstream() throws Exception {
        bare = folder.resolve("remote.git");
        work = folder.resolve("work");
        Files.createDirectories(bare);
        Files.createDirectories(work);
        GitTool.git(bare, "-c", "init.defaultBranch=main", "init", "--bare", "-q");
        GitTool.git(work, "-c", "init.defaultBranch=main", "init", "-q");
        GitTool.git(work, "config", "user.name", "Test Person");
        GitTool.git(work, "config", "user.email", "person@example.com");
        recordFile = work.resolve("project-control.json");
        Files.writeString(recordFile, "{\"n\":0}\n");
        Files.writeString(work.resolve("other.txt"), "other\n");
        GitTool.git(work, "add", "--", "project-control.json", "other.txt");
        GitTool.git(work, "commit", "-q", "-m", "start");
        GitTool.git(work, "remote", "add", "origin", bare.toString());
        GitTool.git(work, "push", "-q", "-u", "origin", "HEAD:main");
    }

    private GitRecordPublisher publisher() {
        return new GitRecordPublisher(new GitTool(new PlanLedger()), new GitRemote("gh")::push);
    }

    @Test
    @DisplayName("a publish of a changed record file lands one commit on the remote that holds exactly that file's change and answers pushed with the commit's id")
    void aPublishLandsOneCommitOnTheRemote() throws Exception {
        Files.writeString(recordFile, "{\"n\":1}\n");

        RecordPublisher.PushState state = publisher().publish(recordFile, "stage 1.4 marked");

        assertEquals(RecordPublisher.PUSHED, state.state());
        assertEquals(GitTool.git(bare, "rev-parse", "main"), state.commit());
        assertEquals("2", GitTool.git(bare, "rev-list", "--count", "main"));
        assertEquals("project-control.json", GitTool.git(bare, "show", "--name-only", "--format=", "main"));
        assertEquals("stage 1.4 marked", GitTool.git(bare, "log", "-1", "--format=%s", "main"));
    }

    @Test
    @DisplayName("a push refused because the remote has moved on leaves the commit in the local repository and the remote unmoved, and the next publish after a merge pushes both")
    void aRefusedPushKeepsTheCommit() throws Exception {
        Path second = folder.resolve("second");
        GitTool.git(folder, "clone", "-q", bare.toString(), second.toString());
        GitTool.git(second, "config", "user.name", "Other Person");
        GitTool.git(second, "config", "user.email", "other@example.com");
        Files.writeString(second.resolve("elsewhere.txt"), "x\n");
        GitTool.git(second, "add", "--", "elsewhere.txt");
        GitTool.git(second, "commit", "-q", "-m", "second clone");
        GitTool.git(second, "push", "-q");
        String movedOn = GitTool.git(bare, "rev-parse", "main");
        Files.writeString(recordFile, "{\"n\":1}\n");

        RecordPublisher.PushState refused = publisher().publish(recordFile, "first record");

        assertEquals(RecordPublisher.PUSH_REFUSED, refused.state());
        assertFalse(refused.reason().isBlank(), "git's own refusal text is the reason");
        assertEquals("first record", GitTool.git(work, "log", "-1", "--format=%s"), "the commit stays in the local repository");
        assertEquals(movedOn, GitTool.git(bare, "rev-parse", "main"), "the remote has not moved");

        GitTool.git(work, "fetch", "-q");
        GitTool.git(work, "merge", "-q", "--no-edit", "origin/main");
        Files.writeString(recordFile, "{\"n\":2}\n");
        RecordPublisher.PushState pushed = publisher().publish(recordFile, "second record");

        assertEquals(RecordPublisher.PUSHED, pushed.state());
        String subjects = GitTool.git(bare, "log", "--format=%s", "main");
        assertTrue(subjects.contains("second clone") && subjects.contains("first record") && subjects.contains("second record"), subjects);
        assertEquals(GitTool.git(work, "rev-parse", "HEAD"), GitTool.git(bare, "rev-parse", "main"));
    }

    @Test
    @DisplayName("the push arguments carry no force flag, and a refused push is not retried with force")
    void theArgumentsCarryNoForce() throws Exception {
        List<JsonNode> pushes = new ArrayList<>();
        GitRemote remote = new GitRemote("gh");
        GitRecordPublisher recording = new GitRecordPublisher(new GitTool(new PlanLedger()), (where, arguments) -> {
            pushes.add(arguments.deepCopy());
            return remote.push(where, arguments);
        });
        Files.writeString(recordFile, "{\"n\":1}\n");
        assertEquals(RecordPublisher.PUSHED, recording.publish(recordFile, "first").state());

        GitTool.git(work, "branch", "--unset-upstream");
        Files.writeString(recordFile, "{\"n\":2}\n");
        RecordPublisher.PushState refused = recording.publish(recordFile, "second");

        assertEquals(RecordPublisher.PUSH_REFUSED, refused.state());
        assertTrue(refused.reason().contains("upstream"), refused.reason());
        assertEquals(2, pushes.size(), "one push for each publish, none repeated");
        for (JsonNode arguments : pushes) {
            assertFalse(arguments.has("force"), "no force flag in " + arguments);
        }
    }

    @Test
    @DisplayName("a record file that is not in a git work tree answers not published with a reason and changes nothing")
    void aFileOutsideAnyWorkTreeIsNotPublished() throws Exception {
        Path alone = folder.resolve("alone");
        Files.createDirectories(alone);
        Path file = alone.resolve("project-control.json");
        Files.writeString(file, "{\"n\":9}\n");

        RecordPublisher.PushState state = publisher().publish(file, "stage 1.4 marked");

        assertEquals(RecordPublisher.NOT_PUBLISHED, state.state());
        assertFalse(state.reason().isBlank());
        assertEquals("", state.commit());
        assertEquals("{\"n\":9}\n", Files.readString(file));
        assertFalse(Files.exists(alone.resolve(".git")));
    }

    @Test
    @DisplayName("a publish commits only the record file: another changed file in the same repository stays uncommitted")
    void onlyTheRecordFileIsCommitted() throws Exception {
        Files.writeString(recordFile, "{\"n\":1}\n");
        Files.writeString(work.resolve("other.txt"), "changed\n");

        RecordPublisher.PushState state = publisher().publish(recordFile, "stage 1.4 marked");

        assertEquals(RecordPublisher.PUSHED, state.state());
        assertEquals("project-control.json", GitTool.git(work, "show", "--name-only", "--format=", "HEAD"));
        assertEquals("M other.txt", GitTool.git(work, "status", "--porcelain"));
    }
}
