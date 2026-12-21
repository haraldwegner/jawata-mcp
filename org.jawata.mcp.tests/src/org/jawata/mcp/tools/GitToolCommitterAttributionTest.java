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
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * R1.1 R-A6 (D3a): the attribution check over every unpushed commit reads the committer as well as the author and the co-author trailers. Every repository is a
 * temporary one: a local bare repository is the origin and the clone named repo is the working repository, whose own configured identity stays clean.
 */
class GitToolCommitterAttributionTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;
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
    void aBareOriginAndAClonePushedOnce() throws Exception {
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
        key = "principal-" + System.nanoTime();
    }

    private ToolResponse push() {
        ObjectNode arguments = JSON.createObjectNode().put("action", "push").put("folder", repo.toString());
        Tool tool = new PublishTool("gh");
        return CallerIdentity.supplied(key).speaking(() -> tool.execute(arguments));
    }

    /** One unpushed commit whose author, trailers and message are clean and whose committer is the agent identity. */
    private void aCommitCommittedByTheAgent() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "-c", "user.name=Claude", "-c", "user.email=noreply@anthropic.com", "commit", "-q",
            "--author=Dev <dev@example.org>", "-m", "a clean message");
    }

    @Test
    @DisplayName("R-A6: a commit whose committer is an agent identity, with a clean author and clean trailers, is not pushed: AGENT_ATTRIBUTION and the remote head is unchanged")
    void aCommitCommittedByAnAgentIsNotPushed() throws Exception {
        aCommitCommittedByTheAgent();
        assertEquals("Dev", run(repo, "log", "-1", "--format=%an"), "CONTROL: the author is not the clean one");
        assertEquals("Claude", run(repo, "log", "-1", "--format=%cn"), "CONTROL: the committer is not the agent identity");
        String headBefore = run(upstream, "rev-parse", "main");

        ToolResponse answer = push();

        assertFalse(answer.isSuccess(), "a commit committed by an agent was pushed");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertEquals(headBefore, run(upstream, "rev-parse", "main"), "the branch head of the remote moved");
    }

    @Test
    @DisplayName("R-A6: ReleaseCandidate#refusal for a commit whose committer is an agent identity answers a refusal with the error code AGENT_ATTRIBUTION")
    void aReleaseOfACommitCommittedByAnAgentIsRefused() throws Exception {
        aCommitCommittedByTheAgent();
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("s1");
        assertTrue(sprint.addStage("st1", "", "title", "origin", "", true, "", List.of()), "CONTROL: the stage was not added");
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied(),
            "CONTROL: the order was not opened");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")),
            "CONTROL: the green gate was not taken by the order");

        Optional<ToolResponse> refusal = ReleaseCandidate.of(repo, "v1.0.50", "notes").refusal(record, new GitRemote("gh"));

        assertTrue(refusal.isPresent(), "a release of a commit committed by an agent was not refused");
        assertFalse(refusal.get().isSuccess());
        assertEquals("AGENT_ATTRIBUTION", refusal.get().getError().getCode());
    }

    @Test
    @DisplayName("R-A6: the push refusal for a commit whose committer is an agent names the committer: author, committer or co-author")
    void thePushRefusalForAnAgentNamedCommitterNamesTheCommitter() throws Exception {
        aCommitCommittedByTheAgent();

        ToolResponse answer = push();

        assertFalse(answer.isSuccess(), "a commit committed by an agent was pushed");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("unpushed commits name an AI agent as author, committer or co-author"), answer.getError().getMessage());
    }

    @Test
    @DisplayName("R-A6 control: a commit whose author, committer and trailers are all clean is pushed: the remote head is the clone's HEAD")
    void aCleanCommitIsPushed() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "a clean message");
        String head = run(repo, "rev-parse", "HEAD");

        ToolResponse answer = push();

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals(head, run(upstream, "rev-parse", "main"));
    }
}
