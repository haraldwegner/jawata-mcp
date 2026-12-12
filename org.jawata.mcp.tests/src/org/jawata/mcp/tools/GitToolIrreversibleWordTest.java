package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.execution.PersonsWords;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-221 piece 1: the person's exact order (PersonsWords#gaveTheOrder) and the two things the release of the publish tool needs before the remote
 * actions are built (the force push and delete_ref, too, are the publish tool's): an unpushed commit that names an AI agent refuses the release and leaves the remote untouched, and the publish goes through
 * the gh program the tool was built with. Every repository is a temporary one whose origin is a local bare repository; gh is a stand-in script.
 */
class GitToolIrreversibleWordTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;
    private String key;
    private ProjectRecord record;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aRepositoryWithAnUpstreamAndOneUnpushedCommit() throws Exception {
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
        record = ProjectRecord.inMemory();
    }

    /** The person's one release order for this test's chat, OPEN and of no stage, as the host records it. */
    private void theChatHoldsAnOpenOrder() throws Exception {
        assertTrue(record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "CONTROL: the order was not opened");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
    }

    @Test
    @DisplayName("28hb-221 P1: gaveTheOrder is true when the person's last message is exactly the text")
    void theExactMessageIsTheOrder() {
        PersonsWords.said(key, "/force-push");

        assertTrue(PersonsWords.gaveTheOrder(key, "/force-push"));
    }

    @Test
    @DisplayName("28hb-221 P1: gaveTheOrder is true when the message is the text with surrounding blanks or a newline")
    void blanksAroundTheMessageAreIgnored() {
        PersonsWords.said(key, "  /force-push\n");

        assertTrue(PersonsWords.gaveTheOrder(key, "/force-push"));
    }

    @Test
    @DisplayName("28hb-221 P1: gaveTheOrder is false for a message that only holds the text inside a sentence")
    void aSentenceThatMentionsTheOrderIsNotTheOrder() {
        PersonsWords.said(key, "please /force-push now");

        assertFalse(PersonsWords.gaveTheOrder(key, "/force-push"));
    }

    @Test
    @DisplayName("28hb-221 P1: gaveTheOrder is false when no message of his is known for the caller")
    void noMessageIsNoOrder() {
        assertFalse(PersonsWords.gaveTheOrder(key, "/force-push"));
    }

    @Test
    @DisplayName("28hb-221 P1: gaveTheOrder is false when only another caller's message is the text")
    void anotherCallersMessageIsNotMine() {
        PersonsWords.said(key + "-other", "/force-push");

        assertFalse(PersonsWords.gaveTheOrder(key, "/force-push"));
    }

    @Test
    @DisplayName("28hb-221 P1: gaveTheOrder consumes nothing: it is true twice in a row")
    void theOrderIsNotConsumed() {
        PersonsWords.said(key, "/force-push");

        assertTrue(PersonsWords.gaveTheOrder(key, "/force-push"));
        assertTrue(PersonsWords.gaveTheOrder(key, "/force-push"));
    }

    @Test
    @DisplayName("28hb-221 P1 R1: an unpushed commit with a co-author line naming Claude refuses the release AGENT_ATTRIBUTION and the remote is unchanged")
    void anAttributedUnpushedCommitRefusesTheReleaseAndTheRemoteStaysAsItWas() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "unpushed", "-m", "Co-authored-by: Claude <noreply@anthropic.com>");
        String headBefore = run(upstream, "rev-parse", "main");
        String tagsBefore = run(upstream, "tag", "-l");
        theChatHoldsAnOpenOrder();
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", "v1.0.0").put("notes", "notes").put("publish", false);

        ToolResponse answer = CallerIdentity.supplied(key).speaking(() -> new PublishTool("gh", root -> key.equals(root) ? record : null).execute(arguments));

        assertFalse(answer.isSuccess(), "a release with an attributed commit was accepted");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertEquals(headBefore, run(upstream, "rev-parse", "main"), "the branch head of the remote moved");
        assertEquals(tagsBefore, run(upstream, "tag", "-l"), "the tags of the remote changed");
    }

    @Test
    @DisplayName("28hb-221 P1 R1: a release with publish calls the gh program the tool was built with, with the tag and notes, and answers success")
    void thePublishGoesThroughTheConfiguredGhProgram() throws Exception {
        Path log = work.resolve("gh.log");
        Path gh = GhStandIn.write(work, "gh-stand-in", "echo \"$*\" >> '" + GhStandIn.inScript(log) + "'\n");
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "clean commit");
        theChatHoldsAnOpenOrder();
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", "v1.0.0").put("notes", "the notes").put("publish", true);

        ToolResponse answer = CallerIdentity.supplied(key)
            .speaking(() -> new PublishTool(gh.toString(), root -> key.equals(root) ? record : null).execute(arguments));

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(Files.exists(log), "the stand-in gh was never called");
        List<String> calls = Files.readAllLines(log);
        assertEquals(1, calls.size(), calls.toString());
        assertTrue(calls.get(0).startsWith("release create v1.0.0 --title v1.0.0 --notes"), calls.get(0));
    }

    private ToolResponse serve(ObjectNode arguments) {
        return CallerIdentity.supplied(key).speaking(() -> new PublishTool("gh").execute(arguments));
    }

    private void aPushedCommitThenAnAmendedOne() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "to be rewritten");
        run(repo, "push", "-q");
        run(repo, "commit", "-q", "--amend", "-m", "rewritten");
    }

    @Test
    @DisplayName("28hb-221 R2: a force push without his word is refused NO_HIS_WORD and the remote head is unchanged")
    void aForcePushWithoutHisWordIsRefused() throws Exception {
        aPushedCommitThenAnAmendedOne();
        String remoteHead = run(upstream, "rev-parse", "main");
        ObjectNode arguments = JSON.createObjectNode().put("action", "push").put("folder", repo.toString()).put("force", true);

        ToolResponse answer = serve(arguments);

        assertFalse(answer.isSuccess(), "a force push was made without his word");
        assertEquals("NO_HIS_WORD", answer.getError().getCode());
        assertEquals(remoteHead, run(upstream, "rev-parse", "main"), "the remote head moved");
    }

    @Test
    @DisplayName("28hb-221 R2: with his message /force-push the force push of a rewritten commit succeeds and the remote head is the clone's HEAD")
    void aForcePushWithHisWordRewritesTheRemote() throws Exception {
        aPushedCommitThenAnAmendedOne();
        PersonsWords.said(key, "/force-push");
        ObjectNode arguments = JSON.createObjectNode().put("action", "push").put("folder", repo.toString()).put("force", true);

        ToolResponse answer = serve(arguments);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        String head = run(repo, "rev-parse", "HEAD");
        assertEquals(head, run(upstream, "rev-parse", "main"));
        assertEquals(Boolean.TRUE, ((java.util.Map<?, ?>) answer.getData()).get("forced"));
        assertEquals(head, ((java.util.Map<?, ?>) answer.getData()).get("pushed"));
    }

    @Test
    @DisplayName("28hb-221 R2: a message that only holds /force-push inside a sentence does not allow the force push")
    void aSentenceWithTheForceWordDoesNotAllowTheForcePush() throws Exception {
        aPushedCommitThenAnAmendedOne();
        String remoteHead = run(upstream, "rev-parse", "main");
        PersonsWords.said(key, "please /force-push now");
        ObjectNode arguments = JSON.createObjectNode().put("action", "push").put("folder", repo.toString()).put("force", true);

        ToolResponse answer = serve(arguments);

        assertFalse(answer.isSuccess(), "a force push was made on a sentence");
        assertEquals("NO_HIS_WORD", answer.getError().getCode());
        assertEquals(remoteHead, run(upstream, "rev-parse", "main"));
    }

    @Test
    @DisplayName("28hb-221 R2: deleting a branch of the remote needs exactly his message /delete <name>; without it the branch stays")
    void aBranchIsDeletedOnlyOnHisWord() throws Exception {
        run(repo, "push", "-q", "origin", "main:refs/heads/topic");
        assertTrue(run(upstream, "branch", "--list", "topic").contains("topic"), "the branch was not made");
        ObjectNode arguments = JSON.createObjectNode().put("action", "delete_ref").put("folder", repo.toString())
            .put("refKind", "branch").put("name", "topic");

        ToolResponse refused = serve(arguments);
        PersonsWords.said(key, "/delete other");
        ToolResponse wrongName = serve(arguments);

        assertFalse(refused.isSuccess(), "a branch was deleted without his word");
        assertEquals("NO_HIS_WORD", refused.getError().getCode());
        assertFalse(wrongName.isSuccess(), "a branch was deleted on another name's word");
        assertEquals("NO_HIS_WORD", wrongName.getError().getCode());
        assertTrue(run(upstream, "branch", "--list", "topic").contains("topic"), "the branch is gone");

        PersonsWords.said(key, "/delete topic");
        ToolResponse done = serve(arguments);

        assertTrue(done.isSuccess(), String.valueOf(done.getError()));
        assertEquals("", run(upstream, "branch", "--list", "topic"), "the branch is still on the remote");
        assertEquals("topic", ((java.util.Map<?, ?>) done.getData()).get("deleted"));
        assertEquals("branch", ((java.util.Map<?, ?>) done.getData()).get("refKind"));
    }

    @Test
    @DisplayName("28hb-221 R2: deleting a tag of the remote needs exactly his message /delete <name>; without it the tag stays")
    void aTagIsDeletedOnlyOnHisWord() throws Exception {
        run(repo, "tag", "v9");
        run(repo, "push", "-q", "origin", "v9");
        assertEquals("v9", run(upstream, "tag", "--list", "v9"));
        ObjectNode arguments = JSON.createObjectNode().put("action", "delete_ref").put("folder", repo.toString())
            .put("refKind", "tag").put("name", "v9");

        ToolResponse refused = serve(arguments);

        assertFalse(refused.isSuccess(), "a tag was deleted without his word");
        assertEquals("NO_HIS_WORD", refused.getError().getCode());
        assertEquals("v9", run(upstream, "tag", "--list", "v9"), "the tag is gone");

        PersonsWords.said(key, "/delete v9");
        ToolResponse done = serve(arguments);

        assertTrue(done.isSuccess(), String.valueOf(done.getError()));
        assertEquals("", run(upstream, "tag", "--list", "v9"), "the tag is still on the remote");
    }

    @Test
    @DisplayName("28hb-221: delete_ref with an unknown refKind is INVALID_PARAMETER")
    void anUnknownRefKindIsInvalid() {
        PersonsWords.said(key, "/delete topic");
        ObjectNode arguments = JSON.createObjectNode().put("action", "delete_ref").put("folder", repo.toString())
            .put("refKind", "stash").put("name", "topic");

        ToolResponse answer = serve(arguments);

        assertFalse(answer.isSuccess());
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("refKind"), answer.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-221 R2c: deleting a release needs exactly his message /delete <name>; a refusal never calls gh, with the word gh release delete <name> --yes runs")
    void aReleaseIsDeletedOnlyOnHisWord() throws Exception {
        Path log = work.resolve("gh-release.log");
        Path gh = GhStandIn.write(work, "gh-release-stand-in", "echo \"$*\" >> '" + GhStandIn.inScript(log) + "'\n");
        ObjectNode arguments = JSON.createObjectNode().put("action", "delete_ref").put("folder", repo.toString())
            .put("refKind", "release").put("name", "v9.9.9");

        ToolResponse refused = CallerIdentity.supplied(key)
            .speaking(() -> new PublishTool(gh.toString()).execute(arguments));
        PersonsWords.said(key, "/delete v1.0.0");
        ToolResponse wrongName = CallerIdentity.supplied(key)
            .speaking(() -> new PublishTool(gh.toString()).execute(arguments));

        assertFalse(refused.isSuccess(), "a release was deleted without his word");
        assertEquals("NO_HIS_WORD", refused.getError().getCode());
        assertFalse(wrongName.isSuccess(), "a release was deleted on another name's word");
        assertEquals("NO_HIS_WORD", wrongName.getError().getCode());
        assertFalse(Files.exists(log), "gh was called by a refused delete");

        PersonsWords.said(key, "/delete v9.9.9");
        ToolResponse done = CallerIdentity.supplied(key)
            .speaking(() -> new PublishTool(gh.toString()).execute(arguments));

        assertTrue(done.isSuccess(), String.valueOf(done.getError()));
        assertEquals(List.of("release delete v9.9.9 --yes"), Files.readAllLines(log));
        assertEquals("v9.9.9", ((java.util.Map<?, ?>) done.getData()).get("deleted"));
        assertEquals("release", ((java.util.Map<?, ?>) done.getData()).get("refKind"));
    }

    @Test
    @DisplayName("28hb-221 P5: the force push refusal quotes the first line of his last message, and says no message is known when there is none")
    void theForcePushRefusalQuotesHisLastMessage() throws Exception {
        aPushedCommitThenAnAmendedOne();
        ObjectNode arguments = JSON.createObjectNode().put("action", "push").put("folder", repo.toString()).put("force", true);

        ToolResponse noMessage = serve(arguments);
        PersonsWords.said(key, "go ahead and push\nsecond line");
        ToolResponse withMessage = serve(arguments);

        assertEquals("NO_HIS_WORD", noMessage.getError().getCode());
        assertTrue(noMessage.getError().getMessage().contains("(no message of his is known)"), noMessage.getError().getMessage());
        assertEquals("NO_HIS_WORD", withMessage.getError().getCode());
        assertTrue(withMessage.getError().getMessage().contains("(his last message: \"go ahead and push\")"), withMessage.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-221 P5: a branch of a remote not named origin is deleted on that remote, the one the upstream names")
    void aBranchIsDeletedOnTheRemoteTheUpstreamNames() throws Exception {
        run(repo, "remote", "rename", "origin", "up");
        run(repo, "push", "-q", "up", "main:refs/heads/topic");
        assertTrue(run(upstream, "branch", "--list", "topic").contains("topic"), "the branch was not made");
        PersonsWords.said(key, "/delete topic");
        ObjectNode arguments = JSON.createObjectNode().put("action", "delete_ref").put("folder", repo.toString())
            .put("refKind", "branch").put("name", "topic");

        ToolResponse done = serve(arguments);

        assertTrue(done.isSuccess(), String.valueOf(done.getError()));
        assertEquals("", run(upstream, "branch", "--list", "topic"), "the branch is still on the remote");
    }
}
