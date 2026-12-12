package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.learn.PlanLedger;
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
 * Row 28hb-220, piece B, as 28i 1.9 I4d2 left it: the seat rule of {@code GitTool#seatRefusal} is deleted (28hb-202: the seat's tool list is the only permission). A calling hire of any seat
 * (test-manager, developer, pm) is NOT refused commit and bump (git tool) or release (publish tool) with SEAT_NOT_ALLOWED; each is answered by the action's own outcome.
 * Each test runs on a scratch repository with no remote.
 */
class GitToolSeatRefusalMutantsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private GitTool git;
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
    void aRepositoryWithOneCommitAndNoRemote() throws Exception {
        repo = Files.createDirectories(work.resolve("repo"));
        run(repo, "init", "-q", "-b", "main");
        run(repo, "config", "user.name", "Person");
        run(repo, "config", "user.email", "person@example.invalid");
        run(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        run(repo, "add", "a.txt");
        run(repo, "commit", "-q", "-m", "start");
        Files.writeString(repo.resolve("a.txt"), "two\n");
        git = new GitTool(new PlanLedger());
        record = ProjectRecord.inMemory();
    }

    /** The person's one release order for the chat, OPEN and of no stage, as the host records it. */
    private void theChatHoldsAnOpenOrder() throws Exception {
        assertTrue(record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "CONTROL: the order was not opened");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
    }

    /**
     * 28i 1.9 I4d2 (was M5, which pinned the removed seat rule): a hire of the test-manager seat is NOT refused commit by its seat;
     * the answer is the commit's own outcome (no such plan), the same code a pm hire gets for the same call, and nothing is committed.
     */
    @Test
    @DisplayName("28i I4d2 (was 28hb-220 M5): a hire of the test-manager seat is not refused commit by its seat; the answer is the commit's own outcome, the same as a pm hire gets, and nothing is committed")
    void aTestManagerHireIsNotRefusedCommitBySeat() throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("planId", "m5-plan").put("message", "Step 1");

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("test-manager", "m5 test-manager asks to commit", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("m5-test-manager");
            answer = CallerIdentity.supplied("m5-test-manager").speaking(() -> git.execute(arguments));
        }
        ToolResponse pmAnswer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("pm", "m5 pm asks the same commit", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("m5-pm");
            pmAnswer = CallerIdentity.supplied("m5-pm").speaking(() -> git.execute(arguments));
        }

        assertFalse(answer.isSuccess(), "a commit of a plan that does not exist went through");
        assertNotEquals("SEAT_NOT_ALLOWED", answer.getError().getCode(), "a test-manager hire was refused commit by its seat");
        assertEquals("NO_SUCH_PLAN", answer.getError().getCode(), answer.getError().getMessage());
        assertFalse(pmAnswer.isSuccess(), "CONTROL: the pm hire's commit of a plan that does not exist went through");
        assertEquals(pmAnswer.getError().getCode(), answer.getError().getCode(), "the test-manager hire's answer differs from the pm hire's for the same call");
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
    }

    @Test
    @DisplayName("28i I4d2 (was 28hb-220 M6): a hire of the test-manager seat is not refused release by its seat; with no release order it is answered NO_RELEASE_WORD, and nothing is tagged")
    void aTestManagerHireIsNotRefusedReleaseBySeat() throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString()).put("tag", "v9.9.9")
            .put("notes", "notes").put("publish", false);

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("test-manager", "m6 test-manager asks to release", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("m6-test-manager");
            answer = CallerIdentity.supplied("m6-test-manager").speaking(() -> new PublishTool("gh").execute(arguments));
        }

        assertFalse(answer.isSuccess(), "a release without an order went through");
        assertNotEquals("SEAT_NOT_ALLOWED", answer.getError().getCode(), "a test-manager hire was refused release by its seat");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode(), answer.getError().getMessage());
        assertEquals("", run(repo, "tag"), "a tag was made");
    }

    @Test
    @DisplayName("28i I4d2 (was 28hb-220 M7): a hire of the test-manager seat is not refused bump by its seat; the bump is answered by its own outcome: the script runs and the bump succeeds")
    void aTestManagerHireIsNotRefusedBumpBySeat() throws Exception {
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/bump-version.sh"), "#!/usr/bin/env bash\ntouch ran\n");
        ObjectNode arguments = JSON.createObjectNode().put("action", "bump").put("folder", repo.toString()).put("version", "1.2.4");

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("test-manager", "m7 test-manager asks to bump", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("m7-test-manager");
            answer = CallerIdentity.supplied("m7-test-manager").speaking(() -> git.execute(arguments));
        }

        assertTrue(answer.isSuccess(), "a test-manager hire's bump was refused: " + (answer.isSuccess() ? "" : answer.getError().getCode() + " " + answer.getError().getMessage()));
        assertTrue(Files.exists(repo.resolve("ran")), "the script did not run for a caller its seat does not refuse");
    }

    @Test
    @DisplayName("28hb-220: a hire of the pm seat is not refused SEAT_NOT_ALLOWED for commit, release or bump; each is refused for another reason, and nothing is committed, tagged or bumped")
    void aPmHireIsNotRefusedBySeatForCommitReleaseOrBump() throws Exception {
        ObjectNode commit = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "Step 1");
        ObjectNode release = JSON.createObjectNode().put("action", "release").put("folder", repo.toString()).put("tag", "v9.9.9")
            .put("notes", "notes").put("publish", false);
        ObjectNode bump = JSON.createObjectNode().put("action", "bump").put("folder", repo.toString()).put("version", "1.2.4");

        ToolResponse committed;
        ToolResponse released;
        ToolResponse bumped;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("pm", "220 pm asks for the three actions", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("s220-pm");
            committed = CallerIdentity.supplied("s220-pm").speaking(() -> git.execute(commit));
            released = CallerIdentity.supplied("s220-pm").speaking(() -> new PublishTool("gh").execute(release));
            bumped = CallerIdentity.supplied("s220-pm").speaking(() -> git.execute(bump));
        }

        assertFalse(committed.isSuccess(), "a commit without a plan id went through");
        assertNotEquals("SEAT_NOT_ALLOWED", committed.getError().getCode(), "a pm hire was refused commit by its seat");
        assertFalse(released.isSuccess(), "a release without the release word went through");
        assertNotEquals("SEAT_NOT_ALLOWED", released.getError().getCode(), "a pm hire was refused release by its seat");
        assertFalse(bumped.isSuccess(), "a bump without the script went through");
        assertNotEquals("SEAT_NOT_ALLOWED", bumped.getError().getCode(), "a pm hire was refused bump by its seat");
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
        assertEquals("", run(repo, "tag"), "a tag was made");
    }

    /** Writes the stand-in build/bump-version.sh with the given body (copied from GitToolBumpTest); the real script is never run. */
    private void stand(String body) throws Exception {
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/bump-version.sh"), "#!/usr/bin/env bash\n" + body + "\n");
    }

    /** A bare repository as the upstream under the given remote name, the start commit pushed to it, and one more commit left unpushed. */
    private Path anUpstreamNamed(String remote) throws Exception {
        Path upstream = work.resolve("upstream.git");
        run(work, "init", "-q", "--bare", upstream.toString());
        run(repo, "remote", "add", remote, upstream.toString());
        run(repo, "push", "-q", "-u", remote, "main");
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "unpushed");
        return upstream;
    }

    /** A release call (publish off, so gh never runs) by the caller with the given key. */
    private ToolResponse releaseAs(String key, String tag) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", tag).put("notes", "notes").put("publish", false);
        return CallerIdentity.supplied(key).speaking(() -> new PublishTool("gh", root -> key.equals(root) ? record : null).execute(arguments));
    }

    @Test
    @DisplayName("28hb-220 D1: a bump needs the version as three dot-separated numbers; 4.6 is refused naming version and the script does not run, 4.6.37 runs the script")
    void aBumpNeedsTheVersionAsThreeDotSeparatedNumbers() throws Exception {
        stand("touch ran\nprintf '%s\\n' \"$1\" > VERSION");

        ToolResponse short2 = git.execute(JSON.createObjectNode().put("action", "bump").put("folder", repo.toString()).put("version", "4.6"));
        assertFalse(short2.isSuccess(), "the version 4.6 was accepted");
        assertEquals("INVALID_PARAMETER", short2.getError().getCode());
        assertTrue(short2.getError().getMessage().contains("version"), short2.getError().getMessage());
        assertFalse(Files.exists(repo.resolve("ran")), "the script ran for a malformed version");

        ToolResponse valid = git.execute(JSON.createObjectNode().put("action", "bump").put("folder", repo.toString()).put("version", "4.6.37"));
        assertTrue(valid.isSuccess(), String.valueOf(valid.getError()));
        java.util.Map<?, ?> data = (java.util.Map<?, ?>) valid.getData();
        assertEquals(0, ((Number) data.get("exitCode")).intValue());
        assertTrue(((List<?>) data.get("changedFiles")).containsAll(List.of("VERSION", "ran")), "changedFiles: " + data.get("changedFiles"));
        assertTrue(Files.exists(repo.resolve("ran")), "the script did not run for a valid version");
        assertEquals("4.6.37", Files.readString(repo.resolve("VERSION")).strip());
    }

    @Test
    @DisplayName("28hb-220 D2: a bump in a repository without build/bump-version.sh is refused INVALID_PARAMETER naming folder, and with the script a valid version is not refused")
    void aBumpWithoutTheScriptIsRefusedNamingFolder() throws Exception {
        ToolResponse without = git.execute(JSON.createObjectNode().put("action", "bump").put("folder", repo.toString()).put("version", "4.6.37"));
        assertFalse(without.isSuccess(), "a repository with no script was bumped");
        assertEquals("INVALID_PARAMETER", without.getError().getCode());
        assertTrue(without.getError().getMessage().contains("folder"), without.getError().getMessage());
        assertTrue(without.getError().getMessage().contains("build/bump-version.sh"), without.getError().getMessage());

        stand("echo bumped");
        ToolResponse with = git.execute(JSON.createObjectNode().put("action", "bump").put("folder", repo.toString()).put("version", "4.6.37"));
        assertTrue(with.isSuccess(), String.valueOf(with.getError()));
    }

    @Test
    @DisplayName("28hb-220 D3: a release pushes to the remote the upstream names, here 'up', and tags it there")
    void aReleasePushesToTheRemoteTheUpstreamNames() throws Exception {
        Path upstream = anUpstreamNamed("up");
        String key = "d3-principal-" + System.nanoTime();
        theChatHoldsAnOpenOrder();

        ToolResponse answer = releaseAs(key, "v1.0.0");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("v1.0.0", run(upstream, "tag", "-l"), "the tag did not reach the remote 'up'");
        assertEquals(run(repo, "rev-parse", "HEAD"), run(upstream, "rev-parse", "main"), "the unpushed commit did not reach the remote 'up'");
    }

    @Test
    @DisplayName("28i 1.9 I4c2b (was 28hb-220 D4): a release made on an OPEN order uses it; a second release on the same order is refused NO_RELEASE_WORD")
    void aReleaseMadeOnAnOpenOrderUsesIt() throws Exception {
        anUpstreamNamed("origin");
        String key = "d4-principal-" + System.nanoTime();
        theChatHoldsAnOpenOrder();
        org.jawata.mcp.execution.PersonsWords.said(key, "looks good, carry on");

        ToolResponse first = releaseAs(key, "v1.0.1");
        assertTrue(first.isSuccess(), String.valueOf(first.getError()));
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());

        ToolResponse second = releaseAs(key, "v1.0.2");
        assertFalse(second.isSuccess(), "a release order was used twice");
        assertEquals("NO_RELEASE_WORD", second.getError().getCode());
        assertEquals("v1.0.1", run(repo, "tag"), "a second tag was made");
    }

    @Test
    @DisplayName("28i 1.9 I4c2b (was 28hb-220 D5): with no order held the NO_RELEASE_WORD refusal says a release order is needed and none is held, whether or not he has chatted, and quotes no message of his")
    void theNoOrderRefusalSaysNoneIsHeldAndQuotesNoMessage() throws Exception {
        String key = "d5-principal-" + System.nanoTime();
        org.jawata.mcp.execution.PersonsWords.said(key, "looks good, carry on");

        ToolResponse chatted = releaseAs(key, "v1.0.1");
        assertEquals("NO_RELEASE_WORD", chatted.getError().getCode());
        String message = chatted.getError().getMessage();
        assertTrue(message.contains("release order is needed") && message.contains("none is held"), message);
        assertFalse(message.contains("his last message") || message.contains("looks good, carry on"), message);

        ToolResponse nobody = releaseAs("d5-nobody-" + System.nanoTime(), "v1.0.1");
        assertEquals("NO_RELEASE_WORD", nobody.getError().getCode());
        assertTrue(nobody.getError().getMessage().contains("release order is needed") && nobody.getError().getMessage().contains("none is held"),
            nobody.getError().getMessage());
        assertFalse(nobody.getError().getMessage().contains("no message of his is known"), nobody.getError().getMessage());
    }

    @Test
    @DisplayName("28i 1.9 I4c2b (was 28hb-220 D9): the refusal of a release on a USED order names the order's state USED and quotes no message of his, however long it is")
    void theRefusalOfAUsedOrderNamesItsState() throws Exception {
        anUpstreamNamed("origin");
        String key = "d9-principal-" + System.nanoTime();
        theChatHoldsAnOpenOrder();
        assertTrue(releaseAs(key, "v1.0.1").isSuccess(), "CONTROL: the first release on the order was refused");
        String text = "x".repeat(120);
        org.jawata.mcp.execution.PersonsWords.said(key, text);

        ToolResponse second = releaseAs(key, "v1.0.2");
        assertEquals("NO_RELEASE_WORD", second.getError().getCode());
        String message = second.getError().getMessage();

        assertTrue(message.contains("release order is needed") && message.contains("USED"), message);
        assertFalse(message.contains("his last message") || message.contains(text), message);
    }

    @Test
    @DisplayName("28i 1.9 I4c2b (was 28hb-220 D10): the refusal of a release on an ENDED order names the order's state ENDED and quotes no message of his, however long it is")
    void theRefusalOfAnEndedOrderNamesItsState() throws Exception {
        String key = "d10-principal-" + System.nanoTime();
        theChatHoldsAnOpenOrder();
        assertTrue(record.endReleaseOrder("the gate went red"), "CONTROL: the order was not ended");
        String text = "y".repeat(121);
        org.jawata.mcp.execution.PersonsWords.said(key, text);

        ToolResponse answer = releaseAs(key, "v1.0.1");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        String message = answer.getError().getMessage();

        assertTrue(message.contains("release order is needed") && message.contains("ENDED"), message);
        assertFalse(message.contains("his last message") || message.contains("y".repeat(120)), message);
    }

    @Test
    @DisplayName("28hb-220 D6: each of the four actions is routed to its own operation, and an unknown action is refused INVALID_PARAMETER naming action")
    void eachActionIsRoutedToItsOwnOperation() throws Exception {
        String[][] actions = {{"commit", "planId"}, {"release", "tag"}, {"discard", "files"}, {"bump", "version"}};
        for (String[] pair : actions) {
            Tool tool = pair[0].equals("release") ? new PublishTool("gh") : git;
            ToolResponse answer = tool.execute(JSON.createObjectNode().put("action", pair[0]).put("folder", repo.toString()));
            assertFalse(answer.isSuccess(), pair[0] + " with nothing given succeeded");
            assertEquals("INVALID_PARAMETER", answer.getError().getCode(), pair[0]);
            assertTrue(answer.getError().getMessage().contains("'" + pair[1] + "'"), pair[0] + " was not routed to its operation: " + answer.getError().getMessage());
        }

        ToolResponse unknown = git.execute(JSON.createObjectNode().put("action", "frobnicate").put("folder", repo.toString()));
        assertEquals("INVALID_PARAMETER", unknown.getError().getCode());
        assertTrue(unknown.getError().getMessage().contains("'action'"), unknown.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-220 D7: the lines a diff changes are zero-based: the hunk +5,3 gives {4,6} and +1 gives {0,0}")
    void changedLinesAreZeroBasedFromTheHunkStart() {
        List<int[]> ranges = GitTool.changedLines("@@ -5,2 +5,3 @@\n-a\n-b\n+c\n+d\n+e\n@@ -1 +1 @@\n-x\n+y\n");

        assertEquals(2, ranges.size());
        assertEquals(List.of(4, 6), List.of(ranges.get(0)[0], ranges.get(0)[1]));
        assertEquals(List.of(0, 0), List.of(ranges.get(1)[0], ranges.get(1)[1]));
    }

    @Test
    @DisplayName("28hb-220 D8: a pure deletion marks the line it follows, and a hunk of several lines ends at its last line")
    void aPureDeletionMarksTheLineItFollowsAndAHunkEndsAtItsLastLine() {
        List<int[]> deletion = GitTool.changedLines("@@ -5,2 +4,0 @@\n-a\n-b\n");
        assertEquals(1, deletion.size());
        assertEquals(List.of(3, 3), List.of(deletion.get(0)[0], deletion.get(0)[1]));

        List<int[]> three = GitTool.changedLines("@@ -9,0 +10,3 @@\n+a\n+b\n+c\n");
        assertEquals(List.of(9, 11), List.of(three.get(0)[0], three.get(0)[1]));
    }
}
