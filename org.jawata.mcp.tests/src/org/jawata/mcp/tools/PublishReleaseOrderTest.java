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

    /** Runs the chat's gate through publish action=gate: build/release-gate.sh is a stand-in that exits with the code given; waits until the job has ended. */
    private void theGateRunsAndEndsWith(int exitCode) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(org.jawata.core.host.HostOS.current().isWindows(), "the stub is a POSIX script: the stand-in gate is a POSIX shell script");
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build").resolve("release-gate.sh"), "#!/bin/bash\nsleep 2\nexit " + exitCode + "\n");
        ShellJobs jobs = new ShellJobs();
        String known = chat;
        PublishTool withJobs = new PublishTool("gh", root -> known.equals(root) ? record : null, jobs);
        ObjectNode arguments = JSON.createObjectNode().put("action", "gate").put("folder", repo.toString());
        ToolResponse started = CallerIdentity.supplied(chat).speaking(() -> withJobs.execute(arguments));
        assertTrue(started.isSuccess(), String.valueOf(started.getError()));
        java.util.concurrent.CountDownLatch ended = new java.util.concurrent.CountDownLatch(1);
        Runnable stop = jobs.whenAJobEnds((owner, status) -> {
            if (chat.equals(owner)) {
                ended.countDown();
            }
        });
        try {
            assertTrue(ended.await(30, java.util.concurrent.TimeUnit.SECONDS), "the chat's gate job did not end");
        } finally {
            stop.run();
        }
    }

    @Test
    @DisplayName("T2: an open order whose gate was never run refuses the release NO_GATE_RUN, naming the gate; nothing is pushed or tagged and the order stays OPEN")
    void aReleaseWithNoGateRunIsRefused() throws Exception {
        theChatHoldsAnOpenOrderForStage("");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a release with no gate run was accepted");
        assertEquals("NO_GATE_RUN", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("gate"), answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
        assertFalse(run(repo, "rev-parse", "HEAD").equals(run(upstream, "rev-parse", "main")), "the unpushed commit was pushed");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("T2: a gate that ended red leaves no green fact and the order OPEN; the release after it is refused NO_GATE_RUN with nothing pushed; after the fix a green gate under the SAME order lets the release through")
    void aReleaseAfterARedGateIsRefused() throws Exception {
        theChatHoldsAnOpenOrderForStage("");

        theGateRunsAndEndsWith(1);
        ToolResponse answer = release("v1.0.1");

        assertEquals("", record.releaseOrder().orElseThrow().gateGreenAt(), "a red gate left a green fact");
        assertFalse(answer.isSuccess(), "a release after a red gate was accepted");
        assertEquals("NO_GATE_RUN", answer.getError().getCode(), "a release after a red gate is refused for another reason: " + answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
        assertFalse(run(repo, "rev-parse", "HEAD").equals(run(upstream, "rev-parse", "main")), "the unpushed commit was pushed");
        // 2026-12-15, his rule: one release command covers every fix until the release is out; until that day this asserted ENDED
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state(),
            "HIS CASE: the red gate ended his release order, so he has to give his command again after the fix");

        // the fix is made (here the gate's stand-in passes), and the release goes on under the SAME order, with no new command of his
        theGateRunsAndEndsWith(0);
        ToolResponse released = release("v1.0.1");
        assertTrue(released.isSuccess(), "after the fix and a green gate under the same order the release was refused: " + released.getError());
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream after the fix");
    }

    @Test
    @DisplayName("T2: a gate that ended green at HEAD puts that commit into the order, and the release is accepted, pushes, tags, and uses the order")
    void aReleaseAfterAGreenGateAtHeadIsAccepted() throws Exception {
        theChatHoldsAnOpenOrderForStage("");

        theGateRunsAndEndsWith(0);

        assertEquals(run(repo, "rev-parse", "HEAD"), record.releaseOrder().orElseThrow().gateGreenAt(), "the green gate's commit is not in the order");
        ToolResponse answer = release("v1.0.1");
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
        assertEquals(run(repo, "rev-parse", "HEAD"), run(upstream, "rev-parse", "main"), "the commit was not pushed");
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("T2: a green gate of an earlier commit does not allow the release once one more commit was made: NO_GATE_RUN, nothing pushed, order OPEN")
    void aGreenGateOfAnEarlierCommitDoesNotAllowTheRelease() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        theGateRunsAndEndsWith(0);
        Files.writeString(repo.resolve("c.txt"), "three\n");
        run(repo, "add", "c.txt");
        run(repo, "commit", "-q", "-m", "after the gate");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a release at a commit the gate did not see was accepted");
        assertEquals("NO_GATE_RUN", answer.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
        assertFalse(run(repo, "rev-parse", "HEAD").equals(run(upstream, "rev-parse", "main")), "the unpushed commit was pushed");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("28i 1.9 I4b: an open order of no stage accepts a release with no word from the person, and the order is USED afterwards")
    void anOpenOrderReleasesAndIsUsed() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");

        ToolResponse answer = release("v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("28i 1.9 I4b: an open order of stage v1.2.3 accepts v1.2.3 and refuses v9.9.9 NO_RELEASE_WORD, leaving the order OPEN")
    void anOrderOfAStageAcceptsOnlyThatTag() throws Exception {
        theChatHoldsAnOpenOrderForStage("v1.2.3");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");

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
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");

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
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
        ToolResponse first = release("v1.0.1");
        assertTrue(first.isSuccess(), String.valueOf(first.getError()));

        ToolResponse second = release("v1.0.2");

        assertFalse(second.isSuccess(), "an order was used twice");
        assertEquals("NO_RELEASE_WORD", second.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.2"), "the tag v1.0.2 reached the upstream");
    }

    @Test
    @DisplayName("an AGENT_ATTRIBUTION refusal leaves the release order OPEN and pushes nothing")
    void anAttributionRefusalLeavesTheOrderOpenAndPushesNothing() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        String upstreamBefore = run(upstream, "rev-parse", "main");
        Files.writeString(repo.resolve("c.txt"), "three\n");
        run(repo, "add", "c.txt");
        run(repo, "commit", "-q", "-m", "by an agent\n\nCo-Authored-By: Claude <noreply@anthropic.com>");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a release was made over an AI-author commit");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
        assertEquals(upstreamBefore, run(upstream, "rev-parse", "main"), "the upstream branch moved");
        assertTheRefusalIsInTheHistory("AGENT_ATTRIBUTION");
        assertTheReleaseManagerIsStillAccepted();
    }

    /** The history holds exactly one entry {@code release refused}, and its arguments hold the code of the refusal. */
    private void assertTheRefusalIsInTheHistory(String code) {
        java.util.List<org.jawata.mcp.learn.ProjectRecord.CommandEntry> refused = record.history().stream()
            .filter(entry -> entry.name().equals("release refused")).toList();
        assertEquals(1, refused.size(), "one history entry 'release refused'");
        assertEquals(code, refused.get(0).arguments().path("code").asText());
    }

    /** A new hire of the release manager is still accepted under the order: nothing says no open order serves its stage. */
    private void assertTheReleaseManagerIsStillAccepted() {
        assertEquals(java.util.Optional.empty(), record.noOpenOrderFor(record.releaseOrder().orElseThrow().releaseStage()));
    }

    @Test
    @DisplayName("R-A7: a release refused TAG_EXISTS after the order's own checks leaves the order OPEN and pushes nothing")
    void aTagRefusalLeavesTheOrderOpen() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
        run(repo, "tag", "v1.0.1");
        String upstreamBefore = run(upstream, "rev-parse", "main");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a release over an existing tag was accepted");
        assertEquals("TAG_EXISTS", answer.getError().getCode());
        assertEquals(upstreamBefore, run(upstream, "rev-parse", "main"), "the upstream branch moved");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
        assertTheRefusalIsInTheHistory("TAG_EXISTS");
    }

    /** A release call with the given release notes, publish off. */
    private ToolResponse releaseWithNotes(String tag, String notes) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", tag).put("notes", notes).put("publish", false);
        return CallerIdentity.supplied(chat).speaking(() -> publish.execute(arguments));
    }

    @Test
    @DisplayName("an AGENT_ATTRIBUTION refusal of notes with an AI credit line leaves the release order OPEN and pushes nothing")
    void aCreditLineInTheNotesLeavesTheOrderOpen() throws Exception {
        theChatHoldsAnOpenOrderForStage("");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
        String upstreamBefore = run(upstream, "rev-parse", "main");

        ToolResponse answer = releaseWithNotes("v1.0.1", "notes\n\nCo-Authored-By: Claude <noreply@anthropic.com>");

        assertFalse(answer.isSuccess(), "a release was made with an AI credit line in its notes");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
        assertEquals(upstreamBefore, run(upstream, "rev-parse", "main"), "the upstream branch moved");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
        assertTheRefusalIsInTheHistory("AGENT_ATTRIBUTION");
        assertTheReleaseManagerIsStillAccepted();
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
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
        String hire = "hire-plan-" + System.nanoTime();
        HireRegistry.shared().startedBy(hire, chat);
        assertEquals(chat, HireRegistry.shared().rootOf(hire), "CONTROL: the hire does not trace back to the chat");

        ToolResponse answer = releaseAs(publish, hire, "v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
    }
}
