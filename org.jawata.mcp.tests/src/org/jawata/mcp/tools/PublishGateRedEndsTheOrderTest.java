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
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.core.host.HostCommand;
import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i step 1.9 E-13c: a red release gate ends the chat's open release order. publish(action="gate") subscribes to the end of its own job; when
 * the job ends with a non-zero exit code, and only for the chat's own gate, the order is ended with a reason that names the gate. The
 * repository is a scratch folder whose build/release-gate.sh is a stand-in that sleeps and then exits with the code the test wants; each test
 * holds its own job registry.
 */
class PublishGateRedEndsTheOrderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ELSEWHERE = "someone-else";

    @TempDir
    Path work;

    private Path repo;
    private ProjectRecord record;
    private ShellJobs jobs;
    private PublishTool publish;
    private String chat;
    private final List<String[]> started = new ArrayList<>();

    @BeforeEach
    void aRepositoryWithAStandInGate() throws IOException {
        Assumptions.assumeFalse(org.jawata.core.host.HostOS.current().isWindows(), "the stub is a POSIX script: the stand-in gate is a POSIX shell script");
        repo = Files.createDirectories(work.resolve("repo"));
        standInGate(repo, 2, 0);
        chat = "chat-" + System.nanoTime();
        record = ProjectRecord.inMemory();
        jobs = new ShellJobs();
        String known = chat;
        publish = new PublishTool("gh", root -> known.equals(root) ? record : null, jobs);
    }

    @AfterEach
    void stopWhatRuns() throws InterruptedException {
        for (String[] job : started) {
            jobs.stop(job[0], job[1]);
        }
    }

    /** The stand-in for build/release-gate.sh in the folder: sleeps for the seconds given, then exits with the code given. */
    private static void standInGate(Path folder, int seconds, int exitCode) throws IOException {
        Path script = folder.resolve("build").resolve("release-gate.sh");
        Files.createDirectories(script.getParent());
        Files.writeString(script, "#!/bin/bash\nsleep " + seconds + "\nexit " + exitCode + "\n");
    }

    private void theChatHoldsAnOpenOrder(String stage) {
        assertTrue(record.openReleaseOrder(Channel.HOST, stage, ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "CONTROL: the order was not opened");
    }

    private ToolResponse gateCall() {
        ObjectNode arguments = JSON.createObjectNode().put("action", "gate").put("folder", repo.toString());
        ToolResponse answer = CallerIdentity.supplied(chat).speaking(() -> publish.execute(arguments));
        if (answer.isSuccess() && fieldOf(answer, "jobId") != null) {
            started.add(new String[] {String.valueOf(fieldOf(answer, "jobId")), chat});
        }
        return answer;
    }

    private static Object fieldOf(ToolResponse response, String name) {
        return response.getData() instanceof Map<?, ?> data ? data.get(name) : null;
    }

    /** Waits, after the gate call returned, until the chat's gate job has ended: the tool's own end step runs before this listener. */
    private void awaitTheChatsGateEnd() throws InterruptedException {
        CountDownLatch ended = new CountDownLatch(1);
        Runnable stop = jobs.whenAJobEnds((owner, status) -> {
            if (chat.equals(owner)) {
                ended.countDown();
            }
        });
        try {
            assertTrue(ended.await(30, TimeUnit.SECONDS), "the chat's gate job did not end");
        } finally {
            stop.run();
        }
    }

    private List<CommandEntry> endedEntries() {
        return record.history().stream().filter(entry -> "release order ended".equals(entry.name())).toList();
    }

    @Test
    @DisplayName("E-13c (1): a gate job that exits with code 3 ends the chat's open order, and the history reason names the gate and its exit code")
    void aRedGateEndsTheOrder() throws Exception {
        theChatHoldsAnOpenOrder("v9.9.9");
        standInGate(repo, 2, 3);

        ToolResponse answer = gateCall();
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        awaitTheChatsGateEnd();

        assertEquals(ReleaseOrder.State.ENDED, record.releaseOrder().orElseThrow().state(), "the red gate did not end the order");
        CommandEntry entry = endedEntries().stream().findFirst().orElseThrow(() -> new AssertionError("no 'release order ended' history entry"));
        String reason = entry.arguments().path("reason").asText();
        assertTrue(reason.contains("release gate"), reason);
        assertTrue(reason.contains("release-gate.sh"), reason);
        assertTrue(reason.contains("3"), reason);
    }

    @Test
    @DisplayName("E-13c (2): a gate job that exits with code 0 leaves the chat's order OPEN and writes no 'release order ended' entry")
    void aGreenGateLeavesTheOrderOpen() throws Exception {
        theChatHoldsAnOpenOrder("v9.9.9");
        standInGate(repo, 2, 0);

        ToolResponse answer = gateCall();
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        awaitTheChatsGateEnd();

        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state(), "a green gate changed the order");
        assertTrue(endedEntries().isEmpty(), "a 'release order ended' entry was written by a green gate");
    }

    @Test
    @DisplayName("E-13c (3): after a red gate ended the order, a release is refused NO_RELEASE_WORD naming ENDED, and the repository is not touched")
    void aReleaseAfterARedGateIsRefused() throws Exception {
        theChatHoldsAnOpenOrder("v9.9.9");
        standInGate(repo, 2, 3);

        ToolResponse answer = gateCall();
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        awaitTheChatsGateEnd();
        assertEquals(ReleaseOrder.State.ENDED, record.releaseOrder().orElseThrow().state(), "CONTROL: the red gate did not end the order");

        ObjectNode release = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", "v9.9.9").put("notes", "n");
        ToolResponse refused = CallerIdentity.supplied(chat).speaking(() -> publish.execute(release));

        assertFalse(refused.isSuccess(), "a release was made on an ENDED order");
        assertEquals("NO_RELEASE_WORD", refused.getError().getCode());
        assertTrue(refused.getError().getMessage().contains("ENDED"), refused.getError().getMessage());
        assertFalse(Files.exists(repo.resolve("gate-marker.txt")), "the release touched the repository");
        assertFalse(Files.exists(repo.resolve(".git")), "the release touched the repository");
    }

    @Test
    @DisplayName("E-13c (4): a red end of another owner's job with the same command text does not end the chat's open order")
    void anotherOwnersRedGateDoesNotEndTheOrder() throws Exception {
        theChatHoldsAnOpenOrder("");
        standInGate(repo, 4, 0);
        Path other = Files.createDirectories(work.resolve("other"));
        standInGate(other, 1, 3);

        // the chat's own gate runs for 4 seconds and exits 0; the other owner's job with the same text exits 3 after 1 second
        ToolResponse answer = gateCall();
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        String chatJobId = String.valueOf(fieldOf(answer, "jobId"));

        String commandText = "bash build/release-gate.sh";
        CountDownLatch otherEnded = new CountDownLatch(1);
        Runnable stop = jobs.whenAJobEnds((owner, status) -> {
            if (ELSEWHERE.equals(owner) && status.exitCode() != null && status.exitCode() == 3) {
                otherEnded.countDown();
            }
        });
        try {
            ShellJobs.Status otherJob = jobs.start(HostCommand.of(List.of("bash", "-c", commandText)).in(other), commandText, ELSEWHERE,
                Duration.ofSeconds(60));
            started.add(new String[] {otherJob.jobId(), ELSEWHERE});
            assertTrue(otherEnded.await(30, TimeUnit.SECONDS), "the other owner's red job did not end");
        } finally {
            stop.run();
        }

        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state(), "another owner's red end ended the chat's order");
        assertTrue(endedEntries().isEmpty(), "another owner's red end wrote a 'release order ended' entry");

        assertTrue(jobs.await(chatJobId, chat, 30).isPresent(), "the chat's gate job is not known");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state(), "the chat's own green gate changed the order");
    }
}
