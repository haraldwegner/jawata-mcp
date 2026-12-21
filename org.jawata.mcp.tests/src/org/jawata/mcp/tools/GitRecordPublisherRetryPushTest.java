package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.RecordPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 R-A9: {@code pushAgain} of the git adapter pushes the record that is already committed, once more, and makes no commit; it is the
 * push behind his command {@code retry_push}. A publish called again on a file git shows no change for does not push (the commit step refuses
 * it), which is why the method exists. Every repository is made inside the test; the remote is "gone" by moving the bare repository away.
 */
class GitRecordPublisherRetryPushTest {

    @TempDir
    Path folder;

    private Path bare;
    private Path bareAway;
    private Path work;
    private Path recordFile;

    @BeforeEach
    void aWorkTreeWithABareRemoteAndAnUpstream() throws Exception {
        bare = folder.resolve("remote.git");
        bareAway = folder.resolve("remote-away.git");
        work = folder.resolve("work");
        Files.createDirectories(bare);
        Files.createDirectories(work);
        GitTool.git(bare, "-c", "init.defaultBranch=main", "init", "--bare", "-q");
        GitTool.git(work, "-c", "init.defaultBranch=main", "init", "-q");
        GitTool.git(work, "config", "user.name", "Test Person");
        GitTool.git(work, "config", "user.email", "person@example.com");
        recordFile = work.resolve("project-control.json");
        Files.writeString(recordFile, "{\"n\":0}\n");
        GitTool.git(work, "add", "--", "project-control.json");
        GitTool.git(work, "commit", "-q", "-m", "start");
        GitTool.git(work, "remote", "add", "origin", bare.toString());
        GitTool.git(work, "push", "-q", "-u", "origin", "HEAD:main");
    }

    private GitRecordPublisher publisher() {
        return new GitRecordPublisher(new GitTool(new PlanLedger()), new GitRemote("gh")::push);
    }

    /** A change of the record file published while the remote is gone: committed, push refused. */
    private RecordPublisher.PushState publishWhileTheRemoteIsGone() throws Exception {
        Files.move(bare, bareAway);
        Files.writeString(recordFile, "{\"n\":1}\n");
        return publisher().publish(recordFile, "record while the remote is gone");
    }

    @Test
    @DisplayName("(a) a record committed while the remote was gone is pushed by pushAgain once the remote is back: pushed, and the bare repository holds the commit; a publish of the unchanged file does not push")
    void pushAgainPushesTheCommitOnceTheRemoteIsBack() throws Exception {
        RecordPublisher.PushState refused = publishWhileTheRemoteIsGone();
        assertEquals(RecordPublisher.PUSH_REFUSED, refused.state());
        Files.move(bareAway, bare);
        String head = GitTool.git(work, "rev-parse", "HEAD");
        assertNotEquals(head, GitTool.git(bare, "rev-parse", "main"), "the remote does not hold the commit yet");

        RecordPublisher.PushState control = publisher().publish(recordFile, "again");
        assertEquals(RecordPublisher.NOT_PUBLISHED, control.state(), "control: a publish of the unchanged file answers not published");
        assertNotEquals(head, GitTool.git(bare, "rev-parse", "main"), "control: and it does not push");

        RecordPublisher.PushState again = publisher().pushAgain(recordFile);

        assertNotNull(again, "pushAgain answered nothing");
        assertEquals(RecordPublisher.PUSHED, again.state());
        assertEquals(head, again.commit());
        assertEquals(head, GitTool.git(bare, "rev-parse", "main"), "the bare repository holds the commit");
    }

    @Test
    @DisplayName("(b) with the remote still gone pushAgain answers committed, push refused with git's own non-empty reason and the HEAD commit id, and makes no new commit")
    void pushAgainWithTheRemoteStillGoneIsRefusedWithGitsReason() throws Exception {
        publishWhileTheRemoteIsGone();
        String head = GitTool.git(work, "rev-parse", "HEAD");
        String commits = GitTool.git(work, "rev-list", "--count", "HEAD");

        RecordPublisher.PushState again = publisher().pushAgain(recordFile);

        assertNotNull(again, "pushAgain answered nothing");
        assertEquals(RecordPublisher.PUSH_REFUSED, again.state());
        assertFalse(again.reason().isBlank(), "git's own refusal text is the reason");
        assertEquals(head, again.commit());
        assertEquals(commits, GitTool.git(work, "rev-list", "--count", "HEAD"), "no new commit");
        assertEquals(head, GitTool.git(work, "rev-parse", "HEAD"));
    }

    @Test
    @DisplayName("(c) pushAgain of a file outside a git work tree answers not published with a reason")
    void pushAgainOutsideAWorkTreeIsNotPublished() throws Exception {
        Path alone = folder.resolve("alone");
        Files.createDirectories(alone);
        Path file = alone.resolve("project-control.json");
        Files.writeString(file, "{\"n\":9}\n");

        RecordPublisher.PushState again = publisher().pushAgain(file);

        assertNotNull(again, "pushAgain answered nothing");
        assertEquals(RecordPublisher.NOT_PUBLISHED, again.state());
        assertFalse(again.reason().isBlank());
        assertEquals("", again.commit());
    }
}
