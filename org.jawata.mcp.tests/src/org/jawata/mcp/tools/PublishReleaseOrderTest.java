package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.execution.HireRegistry;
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
 * 28i step 1.9 I4b: publish(action="release") also accepts a release on the open release order the calling chat's project record holds, when the
 * person gave no word; the order is found through the root of the calling hire's chain, must be open and fit the tag, and is used once the
 * release is made. Each test runs on a scratch repository whose upstream is a local bare repository; publish is false, so nothing reaches a
 * real remote.
 */
class PublishReleaseOrderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;
    private ProjectRecord record;
    private PublishTool publish;
    private String chat;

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
        chat = "chat-" + System.nanoTime();
        record = ProjectRecord.inMemory();
        String known = chat;
        publish = new PublishTool("gh", root -> known.equals(root) ? record : null);
    }

    /** A release call as the caller, with publish off and the notes fixed. */
    private ToolResponse releaseAs(PublishTool tool, String caller, String tag) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", tag).put("notes", "notes").put("publish", false);
        return CallerIdentity.supplied(caller).speaking(() -> tool.execute(arguments));
    }

    private ToolResponse release(String tag) {
        return releaseAs(publish, chat, tag);
    }

    private boolean upstreamHasTag(String tag) throws Exception {
        return Arrays.asList(run(upstream, "tag", "-l").split("\n")).contains(tag);
    }

    private void theChatHoldsAnOpenOrderForStage(String stage) {
        assertTrue(record.openReleaseOrder(Channel.HOST, stage, ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "CONTROL: the order was not opened");
    }

    @Test
    @DisplayName("28i 1.9 I4b: an open order of no stage accepts a release with no word from the person, and the order is USED afterwards")
    void anOpenOrderReleasesAndIsUsed() throws Exception {
        theChatHoldsAnOpenOrderForStage("");

        ToolResponse answer = release("v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("28i 1.9 I4b: an open order of stage v1.2.3 accepts v1.2.3 and refuses v9.9.9 NO_RELEASE_WORD, leaving the order OPEN")
    void anOrderOfAStageAcceptsOnlyThatTag() throws Exception {
        theChatHoldsAnOpenOrderForStage("v1.2.3");

        ToolResponse other = release("v9.9.9");
        assertFalse(other.isSuccess(), "a tag other than the order's stage was accepted");
        assertEquals("NO_RELEASE_WORD", other.getError().getCode());
        assertFalse(upstreamHasTag("v9.9.9"), "the tag v9.9.9 reached the upstream");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());

        ToolResponse same = release("v1.2.3");
        assertTrue(same.isSuccess(), String.valueOf(same.getError()));
        assertTrue(upstreamHasTag("v1.2.3"), "the tag v1.2.3 did not reach the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4b: the order's stage v1.2.3 fits the same tag given without its leading v, the rule a recorded word has")
    void theLeadingVIsIgnoredLikeForARecordedWord() throws Exception {
        theChatHoldsAnOpenOrderForStage("v1.2.3");

        ToolResponse answer = release("1.2.3");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("1.2.3"), "the tag 1.2.3 did not reach the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4b: a USED order refuses NO_RELEASE_WORD and says it is used")
    void aUsedOrderIsRefused() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        assertTrue(record.useReleaseOrder(), "CONTROL: the order was not used");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a USED order released again");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("release order is needed") && answer.getError().getMessage().contains("USED"),
            answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4b: an ENDED order refuses NO_RELEASE_WORD and says it is ended")
    void anEndedOrderIsRefused() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        assertTrue(record.endReleaseOrder("the gate went red"), "CONTROL: the order was not ended");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "an ENDED order released");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("release order is needed") && answer.getError().getMessage().contains("ENDED"),
            answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4b: no order at all refuses NO_RELEASE_WORD and says none is held")
    void noOrderIsRefused() throws Exception {
        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a release was made with no word and no order");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("release order is needed") && answer.getError().getMessage().contains("none is held"),
            answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4b: a second release on the same order is refused, because the first used it")
    void aSecondReleaseOnTheSameOrderIsRefused() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        ToolResponse first = release("v1.0.1");
        assertTrue(first.isSuccess(), String.valueOf(first.getError()));

        ToolResponse second = release("v1.0.2");

        assertFalse(second.isSuccess(), "an order was used twice");
        assertEquals("NO_RELEASE_WORD", second.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.2"), "the tag v1.0.2 reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4b: a release refused for an AI-author unpushed commit leaves the order OPEN")
    void aRefusalBeforeTheTagLeavesTheOrderOpen() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        Files.writeString(repo.resolve("c.txt"), "three\n");
        run(repo, "add", "c.txt");
        run(repo, "commit", "-q", "-m", "by an agent\n\nCo-Authored-By: Claude <noreply@anthropic.com>");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a release was made over an AI-author commit");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("28i 1.9 I4b: a publish tool built with no record source accepts no order: NO_RELEASE_WORD without the person's word")
    void noRecordSourceAcceptsNoOrder() throws Exception {
        theChatHoldsAnOpenOrderForStage("");

        ToolResponse answer = releaseAs(new PublishTool("gh"), chat, "v1.0.1");

        assertFalse(answer.isSuccess(), "an order was accepted by a tool with no record source");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("28i 1.9 I4c1: the release word typed to the caller's key gives no permission without an order: NO_RELEASE_WORD, and the message does not quote his last message")
    void aTypedWordWithoutAnOrderIsRefused() throws Exception {
        org.jawata.mcp.execution.PersonsWords.said(chat, "release");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "the stored release word still permitted a release");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("release order is needed") && answer.getError().getMessage().contains("none is held"),
            answer.getError().getMessage());
        assertFalse(answer.getError().getMessage().contains("his last message"), answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28i 1.9 I4b: a caller that is a hire under the chat's root uses the chat's order")
    void aHireUnderTheChatUsesTheChatsOrder() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        String hire = "hire-plan-" + System.nanoTime();
        HireRegistry.shared().startedBy(hire, chat);
        assertEquals(chat, HireRegistry.shared().rootOf(hire), "CONTROL: the hire does not trace back to the chat");

        ToolResponse answer = releaseAs(publish, hire, "v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
    }
}
