package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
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
 * 28h-bugfixes 2b_1 item 7, converted in 28i 1.9 I4c2a: publish(action="release") (the publish tool's, once the git tool's) is permitted by the chat's OPEN release order alone
 * (used once, for its stage when it named one); a typed word the host did not turn into an order permits nothing. Each test runs on a scratch repository whose upstream is a local bare repository; publish is
 * false, so nothing reaches a real remote.
 */
class GitToolReleaseWordTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;
    private PublishTool publish;
    private String key;
    private ProjectRecord record;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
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
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "unpushed");
        key = "principal-" + System.nanoTime();
        record = ProjectRecord.inMemory();
        publish = new PublishTool("gh", root -> key.equals(root) ? record : null);
    }

    /** The person's own message to the principal of this test's caller, recorded as the host does; it gives no order. */
    private void personSays(String text) {
        PersonsWords.said(key, text);
    }

    /** The person's one release order for the chat, OPEN, given on the host's channel for this stage ("" names none) and this long ago. */
    private void theChatHoldsAnOpenOrderForStage(String stage, Duration ago) throws Exception {
        assertTrue(record.openReleaseOrder(Channel.HOST, stage, ReleaseOrder.How.TYPED_WORD, Instant.now().minus(ago)).applied(), "CONTROL: the order was not opened");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
    }

    private void theChatHoldsAnOpenOrderForStage(String stage) throws Exception {
        theChatHoldsAnOpenOrderForStage(stage, Duration.ZERO);
    }

    /** A release call as the caller, with publish off and the notes fixed. */
    private ToolResponse release(String tag) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", tag).put("notes", "notes").put("publish", false);
        return CallerIdentity.supplied(key).speaking(() -> publish.execute(arguments));
    }

    private boolean upstreamHasTag(String tag) throws Exception {
        return Arrays.asList(run(upstream, "tag", "-l").split("\n")).contains(tag);
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): a release order given once is used once; a second release on it is refused NO_RELEASE_WORD")
    void anOpenOrderIsUsedOnce() throws Exception {
        theChatHoldsAnOpenOrderForStage("");

        ToolResponse first = release("v1.0.1");
        assertTrue(first.isSuccess(), String.valueOf(first.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());

        ToolResponse second = release("v1.0.2");
        assertFalse(second.isSuccess(), "a release order was used twice");
        assertEquals("NO_RELEASE_WORD", second.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.2"), "the tag v1.0.2 reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): a person who never gave the order is refused NO_RELEASE_WORD and nothing reaches the upstream")
    void aPersonWhoOnlyChattedIsRefused() throws Exception {
        personSays("looks good, carry on");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess());
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("release order is needed") && answer.getError().getMessage().contains("none is held"),
            answer.getError().getMessage());
        assertFalse(answer.getError().getMessage().contains("his last message"), answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): an order of stage v1.2.3 accepts that tag and refuses v1.2.4, leaving the order OPEN")
    void anOrderOfAStageAcceptsOnlyThatTag() throws Exception {
        theChatHoldsAnOpenOrderForStage("v1.2.3");

        ToolResponse other = release("v1.2.4");
        assertFalse(other.isSuccess(), "a tag other than the order's stage was accepted");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
        assertEquals("NO_RELEASE_WORD", other.getError().getCode());
        assertFalse(upstreamHasTag("v1.2.4"), "the tag v1.2.4 reached the upstream");

        ToolResponse same = release("v1.2.3");
        assertTrue(same.isSuccess(), String.valueOf(same.getError()));
        assertTrue(upstreamHasTag("v1.2.3"), "the recorded tag v1.2.3 did not reach the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): an order that names no stage accepts any tag")
    void anOrderOfNoStageAcceptsAnyTag() throws Exception {
        theChatHoldsAnOpenOrderForStage("");

        ToolResponse answer = release("v9.9.9");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v9.9.9"), "the tag v9.9.9 did not reach the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): an order given 23 hours 59 minutes ago is still accepted")
    void anOrderGivenJustUnderADayAgoIsAccepted() throws Exception {
        theChatHoldsAnOpenOrderForStage("", Duration.ofHours(23).plusMinutes(59));

        ToolResponse answer = release("v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): an order given 24 hours 1 minute ago and then ENDED is refused NO_RELEASE_WORD, and the message says it is ended")
    void anEndedOrderIsRefused() throws Exception {
        theChatHoldsAnOpenOrderForStage("", Duration.ofHours(24).plusMinutes(1));
        assertTrue(record.endReleaseOrder("the gate went red"), "CONTROL: the order was not ended");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "an ENDED order was accepted");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("release order is needed") && answer.getError().getMessage().contains("ENDED"),
            answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a: the order has no lifetime of its own: an OPEN order given 24 hours 1 minute ago still accepts a release")
    void anOpenOrderOlderThanADayStillAccepts() throws Exception {
        theChatHoldsAnOpenOrderForStage("", Duration.ofHours(24).plusMinutes(1));

        ToolResponse answer = release("v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): a message that only mentions a release gives no order, so a release is refused")
    void aMentionIsNotAnOrder() throws Exception {
        personSays("do not release yet");
        personSays("carry on");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a mention of a release was taken as the order");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): a later order does not replace the open one (the record keeps the first): v1.0.1 is accepted and v1.0.2 is refused")
    void aLaterOrderDoesNotReplaceTheOpenOne() throws Exception {
        theChatHoldsAnOpenOrderForStage("v1.0.1");
        assertFalse(record.openReleaseOrder(Channel.HOST, "v1.0.2", ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "a second order was opened beside the open one");

        ToolResponse later = release("v1.0.2");
        assertFalse(later.isSuccess(), "the later order's stage was accepted");
        assertEquals("NO_RELEASE_WORD", later.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.2"), "the tag v1.0.2 reached the upstream");

        ToolResponse first = release("v1.0.1");
        assertTrue(first.isSuccess(), String.valueOf(first.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7 CONTROL): an open order given by the typed word Release it releases")
    void releaseItStillReleases() throws Exception {
        theChatHoldsAnOpenOrderForStage("");

        ToolResponse answer = release("v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4c2a (was 2b_1 item 7): an order's stage with its leading v matches the same tag given without it")
    void anOrderStageMatchesWithoutItsLeadingV() throws Exception {
        theChatHoldsAnOpenOrderForStage("v1.2.3");

        ToolResponse answer = release("1.2.3");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("1.2.3"), "the tag 1.2.3 did not reach the upstream");
    }
}
