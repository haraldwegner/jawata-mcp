package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.execution.PersonsWords;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes 2b_1 item 7: git(action="release") also accepts a release word the person gave earlier and the engine recorded (once, for 24
 * hours, and for its tag when it named one). Each test runs on a scratch repository whose upstream is a local bare repository; publish is
 * false, so nothing reaches a real remote.
 */
class GitToolReleaseWordTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Instant T = Instant.parse("2026-12-09T10:00:00Z");

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;
    private GitTool git;
    private String key;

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
        git = new GitTool(new PlanLedger());
        key = "principal-" + System.nanoTime();
        PersonsWords.setClock(Clock.fixed(T, ZoneOffset.UTC));
    }

    @AfterEach
    void theSystemClockIsPutBack() {
        PersonsWords.setClock(Clock.systemUTC());
    }

    /** The person's own message to the principal of this test's caller, recorded as the host does. */
    private void personSays(String text) {
        PersonsWords.said(key, text);
    }

    /** A release call as the caller, with publish off and the notes fixed. */
    private ToolResponse release(String tag) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", tag).put("notes", "notes").put("publish", false);
        return CallerIdentity.supplied(key).speaking(() -> git.execute(arguments));
    }

    private boolean upstreamHasTag(String tag) throws Exception {
        return Arrays.asList(run(upstream, "tag", "-l").split("\n")).contains(tag);
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a release word given once is used once; a second release after another message is refused NO_RELEASE_WORD")
    void aRecordedReleaseWordIsUsedOnce() throws Exception {
        personSays("release");
        personSays("looks good, carry on");

        ToolResponse first = release("v1.0.1");
        assertTrue(first.isSuccess(), String.valueOf(first.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");

        ToolResponse second = release("v1.0.2");
        assertFalse(second.isSuccess(), "a release word was used twice");
        assertEquals("NO_RELEASE_WORD", second.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.2"), "the tag v1.0.2 reached the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a person who never gave the order is refused NO_RELEASE_WORD and nothing reaches the upstream")
    void aPersonWhoOnlyChattedIsRefused() throws Exception {
        personSays("looks good, carry on");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess());
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().startsWith("the person's last message is not the release order"),
            answer.getError().getMessage());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a recorded tag must match: v1.2.4 is refused, v1.2.3 is accepted")
    void aRecordedTagMustMatch() throws Exception {
        personSays("/release v1.2.3");
        personSays("carry on");

        ToolResponse other = release("v1.2.4");
        assertFalse(other.isSuccess(), "a tag other than the recorded one was accepted");
        assertEquals("NO_RELEASE_WORD", other.getError().getCode());
        assertFalse(upstreamHasTag("v1.2.4"), "the tag v1.2.4 reached the upstream");

        ToolResponse same = release("v1.2.3");
        assertTrue(same.isSuccess(), String.valueOf(same.getError()));
        assertTrue(upstreamHasTag("v1.2.3"), "the recorded tag v1.2.3 did not reach the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a recorded bare release word accepts any tag")
    void aRecordedBareWordAcceptsAnyTag() throws Exception {
        personSays("release");
        personSays("carry on");

        ToolResponse answer = release("v9.9.9");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v9.9.9"), "the tag v9.9.9 did not reach the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a recorded release word is still accepted at 23 hours 59 minutes")
    void aRecordedWordIsAcceptedJustInsideTwentyFourHours() throws Exception {
        personSays("release");
        personSays("carry on");
        PersonsWords.setClock(Clock.fixed(T.plus(Duration.ofHours(23).plusMinutes(59)), ZoneOffset.UTC));

        ToolResponse answer = release("v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a recorded release word is refused NO_RELEASE_WORD at 24 hours 1 minute")
    void aRecordedWordIsRefusedAfterTwentyFourHours() throws Exception {
        personSays("release");
        personSays("carry on");
        PersonsWords.setClock(Clock.fixed(T.plus(Duration.ofHours(24).plusMinutes(1)), ZoneOffset.UTC));

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "an expired release word was accepted");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a message that only mentions a release records no release word")
    void aMentionIsNotAnOrder() throws Exception {
        personSays("do not release yet");
        personSays("carry on");

        ToolResponse answer = release("v1.0.1");

        assertFalse(answer.isSuccess(), "a mention of a release was taken as the order");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertFalse(upstreamHasTag("v1.0.1"), "the tag reached the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a later order replaces the recorded word: v1.0.2 is accepted and v1.0.1 is refused")
    void aLaterOrderReplacesTheRecord() throws Exception {
        personSays("/release v1.0.1");
        personSays("/release v1.0.2");
        personSays("carry on");

        ToolResponse old = release("v1.0.1");
        assertFalse(old.isSuccess(), "the replaced release word was accepted");
        assertEquals("NO_RELEASE_WORD", old.getError().getCode());

        ToolResponse current = release("v1.0.2");
        assertTrue(current.isSuccess(), String.valueOf(current.getError()));
        assertTrue(upstreamHasTag("v1.0.2"), "the tag v1.0.2 did not reach the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7 CONTROL: the person's last message Release it still releases with no earlier record")
    void releaseItStillReleases() throws Exception {
        personSays("Release it");

        ToolResponse answer = release("v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("v1.0.1"), "the tag v1.0.1 did not reach the upstream");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a recorded tag with its leading v matches the same tag given without it")
    void aRecordedTagMatchesWithoutItsLeadingV() throws Exception {
        personSays("/release v1.2.3");
        personSays("carry on");

        ToolResponse answer = release("1.2.3");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(upstreamHasTag("1.2.3"), "the tag 1.2.3 did not reach the upstream");
    }
}
