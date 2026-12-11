package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-221 piece 2: the action push of the publish tool and the actions fetch and merge of the git tool, reached only through PublishTool#execute and GitTool#execute. Every repository is a temporary one:
 * a local bare repository is the origin, the clone named repo is the working repository and a second clone plays the other person.
 */
class GitToolPushFetchMergeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;
    private Path second;
    private String key;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aBareOriginAClonePushedOnceAndASecondClone() throws Exception {
        upstream = work.resolve("upstream.git");
        run(work, "init", "-q", "--bare", upstream.toString());
        repo = Files.createDirectories(work.resolve("repo"));
        run(repo, "init", "-q", "-b", "main");
        run(repo, "config", "user.name", "Person");
        run(repo, "config", "user.email", "person@example.invalid");
        run(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        run(repo, "add", "a.txt");
        run(repo, "commit", "-q", "-m", "start");
        run(repo, "remote", "add", "origin", upstream.toString());
        run(repo, "push", "-q", "-u", "origin", "main");
        second = work.resolve("second");
        run(work, "clone", "-q", "-b", "main", upstream.toString(), second.toString());
        run(second, "config", "user.name", "Other");
        run(second, "config", "user.email", "other@example.invalid");
        run(second, "config", "core.autocrlf", "false");
        key = "principal-" + System.nanoTime();
    }

    private ToolResponse act(String action) {
        ObjectNode arguments = JSON.createObjectNode().put("action", action).put("folder", repo.toString());
        Tool tool = action.equals("push") ? new PublishTool("gh") : new GitTool(new PlanLedger());
        return CallerIdentity.supplied(key).speaking(() -> tool.execute(arguments));
    }

    private void theSecondClonePushes(String file, String text) throws Exception {
        Files.writeString(second.resolve(file), text);
        run(second, "add", file);
        run(second, "commit", "-q", "-m", "from the second clone");
        run(second, "push", "-q", "origin", "main");
    }

    private Map<?, ?> data(ToolResponse answer) {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        return (Map<?, ?>) answer.getData();
    }

    @Test
    @DisplayName("28hb-221 R1: a commit with a co-author line naming Claude is not pushed: AGENT_ATTRIBUTION and the remote head is unchanged")
    void anAttributedCommitIsNotPushed() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "unpushed", "-m", "Co-authored-by: Claude <noreply@anthropic.com>");
        String headBefore = run(upstream, "rev-parse", "main");

        ToolResponse answer = act("push");

        assertFalse(answer.isSuccess(), "an attributed commit was pushed");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertEquals(headBefore, run(upstream, "rev-parse", "main"), "the branch head of the remote moved");
    }

    @Test
    @DisplayName("28hb-221 R1: a clean commit is pushed: the remote head is the clone's HEAD, the answer names it and says not forced")
    void aCleanCommitIsPushed() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "clean commit");
        String head = run(repo, "rev-parse", "HEAD");

        Map<?, ?> answer = data(act("push"));

        assertEquals(head, run(upstream, "rev-parse", "main"));
        assertEquals(head, answer.get("pushed"));
        assertEquals("main", answer.get("branch"));
        assertEquals(Boolean.FALSE, answer.get("forced"));
    }

    @Test
    @DisplayName("28hb-221 R3: a push makes no tag on the remote and calls no gh")
    void aPushMakesNoTagAndCallsNoGh() throws Exception {
        Path log = work.resolve("gh.log");
        Path gh = work.resolve("gh-stand-in.sh");
        Files.writeString(gh, "#!/bin/bash\necho \"$*\" >> '" + log + "'\n");
        assertTrue(gh.toFile().setExecutable(true), "the stand-in gh could not be made executable");
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "clean commit");
        ObjectNode arguments = JSON.createObjectNode().put("action", "push").put("folder", repo.toString());

        ToolResponse answer = CallerIdentity.supplied(key)
            .speaking(() -> new PublishTool(gh.toString()).execute(arguments));

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("", run(upstream, "tag", "-l"), "a tag reached the remote");
        assertTrue(!Files.exists(log) || Files.readString(log).isEmpty(), "the stand-in gh was called");
    }

    @Test
    @DisplayName("28hb-221: fetch answers how many commits the clone is ahead of and behind its upstream")
    void fetchCountsAheadAndBehind() throws Exception {
        theSecondClonePushes("c.txt", "from second\n");

        Map<?, ?> answer = data(act("fetch"));

        assertEquals(1, ((Number) answer.get("behind")).intValue());
        assertEquals(0, ((Number) answer.get("ahead")).intValue());
    }

    @Test
    @DisplayName("28hb-221: merge takes the commit the second clone pushed by a fast-forward")
    void mergeFastForwards() throws Exception {
        theSecondClonePushes("c.txt", "from second\n");
        String theirs = run(second, "rev-parse", "HEAD");

        Map<?, ?> answer = data(act("merge"));

        assertEquals(theirs, run(repo, "rev-parse", "HEAD"));
        assertEquals(theirs, answer.get("merged"));
    }

    @Test
    @DisplayName("28hb-221: a merge that conflicts is aborted: MERGE_CONFLICT names the file, the tree is clean and HEAD is unchanged")
    void aConflictingMergeIsAbortedAndLeavesTheTreeAsItWas() throws Exception {
        theSecondClonePushes("a.txt", "from second\n");
        Files.writeString(repo.resolve("a.txt"), "from first\n");
        run(repo, "add", "a.txt");
        run(repo, "commit", "-q", "-m", "from the first clone");
        String head = run(repo, "rev-parse", "HEAD");

        ToolResponse answer = act("merge");

        assertFalse(answer.isSuccess(), "a conflicting merge was answered as done");
        assertEquals("MERGE_CONFLICT", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("a.txt"), answer.getError().getMessage());
        assertEquals("", run(repo, "status", "--porcelain"), "the merge was not aborted");
        assertEquals(head, run(repo, "rev-parse", "HEAD"));
    }

    @Test
    @DisplayName("28hb-221: a push that is not a fast-forward fails as git fails and the remote head is unchanged")
    void aPushThatIsNotAFastForwardFails() throws Exception {
        theSecondClonePushes("c.txt", "from second\n");
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "from the first clone");
        String remoteHead = run(upstream, "rev-parse", "main");

        ToolResponse answer = act("push");

        assertFalse(answer.isSuccess(), "a push that was not a fast-forward went through");
        assertEquals("GIT_FAILED", answer.getError().getCode());
        assertEquals(remoteHead, run(upstream, "rev-parse", "main"), "the remote head moved");
    }
}
