package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.execution.HireRegistry;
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
 * Row 28hb-220, piece B: the seat rule of {@code GitTool#seatRefusal}. A calling hire whose seat is neither pm nor main is refused commit,
 * release and bump with SEAT_NOT_ALLOWED before anything is committed, pushed, tagged or bumped; a pm hire is never refused for that reason.
 * Each test runs on a scratch repository with no remote.
 */
class GitToolSeatRefusalMutantsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private GitTool git;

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
    }

    @Test
    @DisplayName("28hb-220 M5: a hire of the test-manager seat is refused commit with SEAT_NOT_ALLOWED, and nothing is committed")
    void aTestManagerHireIsRefusedCommitWithSeatNotAllowed() throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("planId", "m5-plan").put("message", "Step 1");

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("test-manager", "m5 test-manager asks to commit", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("m5-test-manager");
            answer = CallerIdentity.supplied("m5-test-manager").speaking(() -> git.execute(arguments));
        }

        assertFalse(answer.isSuccess(), "a test-manager hire committed");
        assertEquals("SEAT_NOT_ALLOWED", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("test-manager"), answer.getError().getMessage());
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
    }

    @Test
    @DisplayName("28hb-220 M6: a hire of the test-manager seat is refused release with SEAT_NOT_ALLOWED, and nothing is tagged")
    void aTestManagerHireIsRefusedReleaseWithSeatNotAllowed() throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString()).put("tag", "v9.9.9")
            .put("notes", "notes").put("publish", false);

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("test-manager", "m6 test-manager asks to release", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("m6-test-manager");
            answer = CallerIdentity.supplied("m6-test-manager").speaking(() -> git.execute(arguments));
        }

        assertFalse(answer.isSuccess(), "a test-manager hire released");
        assertEquals("SEAT_NOT_ALLOWED", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("test-manager"), answer.getError().getMessage());
        assertEquals("", run(repo, "tag"), "a tag was made");
    }

    @Test
    @DisplayName("28hb-220 M7: a hire of the test-manager seat is refused bump with SEAT_NOT_ALLOWED, and the script never runs")
    void aTestManagerHireIsRefusedBumpWithSeatNotAllowed() throws Exception {
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/bump-version.sh"), "#!/usr/bin/env bash\ntouch ran\n");
        ObjectNode arguments = JSON.createObjectNode().put("action", "bump").put("folder", repo.toString()).put("version", "1.2.4");

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("test-manager", "m7 test-manager asks to bump", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("m7-test-manager");
            answer = CallerIdentity.supplied("m7-test-manager").speaking(() -> git.execute(arguments));
        }

        assertFalse(answer.isSuccess(), "a test-manager hire bumped the version");
        assertEquals("SEAT_NOT_ALLOWED", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("test-manager"), answer.getError().getMessage());
        assertFalse(Files.exists(repo.resolve("ran")), "the script ran for a refused caller");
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
            released = CallerIdentity.supplied("s220-pm").speaking(() -> git.execute(release));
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
        return CallerIdentity.supplied(key).speaking(() -> git.execute(arguments));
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
        org.jawata.mcp.execution.PersonsWords.said(key, "release");

        ToolResponse answer = releaseAs(key, "v1.0.0");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("v1.0.0", run(upstream, "tag", "-l"), "the tag did not reach the remote 'up'");
        assertEquals(run(repo, "rev-parse", "HEAD"), run(upstream, "rev-parse", "main"), "the unpushed commit did not reach the remote 'up'");
    }

    @Test
    @DisplayName("28hb-220 D4: a release made on a recorded word consumes it; a second release on the same word is refused NO_RELEASE_WORD")
    void aReleaseMadeOnARecordedWordConsumesIt() throws Exception {
        anUpstreamNamed("origin");
        String key = "d4-principal-" + System.nanoTime();
        org.jawata.mcp.execution.PersonsWords.said(key, "release");
        org.jawata.mcp.execution.PersonsWords.said(key, "looks good, carry on");

        ToolResponse first = releaseAs(key, "v1.0.1");
        assertTrue(first.isSuccess(), String.valueOf(first.getError()));

        ToolResponse second = releaseAs(key, "v1.0.2");
        assertFalse(second.isSuccess(), "a recorded release word was used twice");
        assertEquals("NO_RELEASE_WORD", second.getError().getCode());
        assertEquals("v1.0.1", run(repo, "tag"), "a second tag was made");
    }

    @Test
    @DisplayName("28hb-220 D5: the NO_RELEASE_WORD refusal quotes the person's last message when one is known, and says none is known when not")
    void theNoReleaseWordRefusalQuotesHisLastMessage() throws Exception {
        String key = "d5-principal-" + System.nanoTime();
        org.jawata.mcp.execution.PersonsWords.said(key, "looks good, carry on");

        ToolResponse known = releaseAs(key, "v1.0.1");
        assertEquals("NO_RELEASE_WORD", known.getError().getCode());
        assertTrue(known.getError().getMessage().contains("(his last message: \"looks good, carry on\")"), known.getError().getMessage());

        ToolResponse unknown = releaseAs("d5-nobody-" + System.nanoTime(), "v1.0.1");
        assertEquals("NO_RELEASE_WORD", unknown.getError().getCode());
        assertTrue(unknown.getError().getMessage().contains("(no message of his is known)"), unknown.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-220 D9: a last message of exactly 120 characters is shown whole, without the ellipsis")
    void aLastMessageOfExactly120CharactersIsShownWhole() throws Exception {
        String key = "d9-principal-" + System.nanoTime();
        String text = "x".repeat(120);
        org.jawata.mcp.execution.PersonsWords.said(key, text);

        String message = releaseAs(key, "v1.0.1").getError().getMessage();

        assertTrue(message.contains("(his last message: \"" + text + "\")"), message);
        assertFalse(message.contains("…"), message);
    }

    @Test
    @DisplayName("28hb-220 D10: a last message of 121 characters is shown cut to 120 characters plus the ellipsis, and what is shown is not empty")
    void aLastMessageOf121CharactersIsShownCutTo120PlusAnEllipsis() throws Exception {
        String key = "d10-principal-" + System.nanoTime();
        String text = "y".repeat(121);
        org.jawata.mcp.execution.PersonsWords.said(key, text);

        String message = releaseAs(key, "v1.0.1").getError().getMessage();

        assertTrue(message.contains("(his last message: \"" + "y".repeat(120) + "…\")"), message);
        assertFalse(message.contains(text), message);
    }

    @Test
    @DisplayName("28hb-220 D6: each of the four actions is routed to its own operation, and an unknown action is refused INVALID_PARAMETER naming action")
    void eachActionIsRoutedToItsOwnOperation() throws Exception {
        String[][] actions = {{"commit", "planId"}, {"release", "tag"}, {"discard", "files"}, {"bump", "version"}};
        for (String[] pair : actions) {
            ToolResponse answer = git.execute(JSON.createObjectNode().put("action", pair[0]).put("folder", repo.toString()));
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
