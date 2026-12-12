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

import org.jawata.core.host.HostCommand;
import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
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
 * 28i step 1.9 I5b: publish(action="gate") starts the repository's build/release-gate.sh as a background job of the engine itself, on the chat's
 * open release order, and not while another suite runs in the job registry. The repository is a scratch folder whose release-gate.sh is a
 * stand-in that sleeps and writes a marker; each test holds its own job registry, so no job another test left can change an answer.
 */
class PublishGateTest {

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
        standInGate(1);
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

    /** The stand-in for build/release-gate.sh: sleeps for the seconds given, then writes a marker file next to where it ran. */
    private void standInGate(int seconds) throws IOException {
        Path script = repo.resolve("build").resolve("release-gate.sh");
        Files.createDirectories(script.getParent());
        Files.writeString(script, "#!/bin/bash\nsleep " + seconds + "\necho gate-ran > \"$PWD/gate-marker.txt\"\n");
    }

    private void theChatHoldsAnOpenOrder(String stage) {
        assertTrue(record.openReleaseOrder(Channel.HOST, stage, ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "CONTROL: the order was not opened");
    }

    /** Another caller's job in the same registry, started the way the shell tool starts a command: its text is what the engine judges. */
    private void anotherCallerRuns(String commandText) throws IOException {
        ShellJobs.Status job = jobs.start(HostCommand.of(List.of("bash", "-c", commandText)).in(repo), commandText, ELSEWHERE, Duration.ofSeconds(60));
        started.add(new String[] {job.jobId(), ELSEWHERE});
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

    @Test
    @DisplayName("I5b (1): on an open order, with nothing running, the gate answers a started job and the stand-in's marker appears when the job ends")
    void anOpenOrderStartsTheGateAsABackgroundJob() throws Exception {
        theChatHoldsAnOpenOrder("v9.9.9");

        ToolResponse answer = gateCall();

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        String jobId = String.valueOf(fieldOf(answer, "jobId"));
        assertTrue(jobId.startsWith("job-"), jobId);
        assertEquals("running", fieldOf(answer, "state"));
        assertTrue(fieldOf(answer, "outputFile") != null, "no output file was named");
        assertTrue(fieldOf(answer, "limitSeconds") instanceof Integer, "no limit was named: " + answer.getData());
        ShellJobs.Status ended = jobs.await(jobId, chat, 30).orElseThrow();
        assertEquals("finished", ended.state(), ended.tail());
        assertTrue(Files.exists(repo.resolve("gate-marker.txt")), "the stand-in gate did not run in the repository folder");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state(), "the gate used the order, which only a release does");
    }

    @Test
    @DisplayName("I5b (2): with no order the gate is refused NO_RELEASE_WORD and no job is started")
    void noOrderRefusesTheGate() {
        ToolResponse answer = gateCall();

        assertFalse(answer.isSuccess(), "the gate was started with no order");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(jobs.runningFor(chat).isEmpty(), "a job was started");
    }

    @Test
    @DisplayName("I5b (3): a USED order refuses the gate NO_RELEASE_WORD")
    void aUsedOrderRefusesTheGate() {
        theChatHoldsAnOpenOrder("");
        assertTrue(record.useReleaseOrder(), "CONTROL: the order was not used");

        ToolResponse answer = gateCall();

        assertFalse(answer.isSuccess(), "the gate was started on a USED order");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(jobs.runningFor(chat).isEmpty(), "a job was started");
    }

    @Test
    @DisplayName("I5b (3): an ENDED order refuses the gate NO_RELEASE_WORD")
    void anEndedOrderRefusesTheGate() {
        theChatHoldsAnOpenOrder("");
        assertTrue(record.endReleaseOrder("the gate went red"), "CONTROL: the order was not ended");

        ToolResponse answer = gateCall();

        assertFalse(answer.isSuccess(), "the gate was started on an ENDED order");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(jobs.runningFor(chat).isEmpty(), "a job was started");
    }

    @Test
    @DisplayName("I5b (4): while another suite job runs in the same registry the gate is refused SUITE_RUNNING and no second job is started")
    void aRunningSuiteRefusesASecondGate() throws Exception {
        theChatHoldsAnOpenOrder("");
        standInGate(5);
        anotherCallerRuns("bash build/release-gate.sh");
        assertTrue(jobs.suiteJobRunning(), "CONTROL: the stand-in suite is not running");

        ToolResponse answer = gateCall();

        assertFalse(answer.isSuccess(), "a second suite was started");
        assertEquals("SUITE_RUNNING", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("shell_wait"), answer.getError().getMessage());
        assertTrue(jobs.runningFor(chat).isEmpty(), "a second job was started");
    }

    @Test
    @DisplayName("I5b (5): with only a job that is not a suite running, the gate is started")
    void aRunningNonSuiteJobDoesNotBlockTheGate() throws Exception {
        theChatHoldsAnOpenOrder("");
        anotherCallerRuns("sleep 5");

        ToolResponse answer = gateCall();

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("running", fieldOf(answer, "state"));
        assertFalse(jobs.runningFor(chat).isEmpty(), "the gate job is not held by the registry");
    }

    @Test
    @DisplayName("I5b (6): a repository without build/release-gate.sh is refused INVALID_PARAMETER naming the folder")
    void aRepositoryWithoutTheGateScriptIsRefused() throws Exception {
        theChatHoldsAnOpenOrder("");
        Files.delete(repo.resolve("build").resolve("release-gate.sh"));

        ToolResponse answer = gateCall();

        assertFalse(answer.isSuccess(), "a gate was started with no script");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("folder") && answer.getError().getMessage().contains(repo.toString()),
            answer.getError().getMessage());
        assertTrue(jobs.runningFor(chat).isEmpty(), "a job was started");
    }

    @Test
    @DisplayName("I5b2 (9): a forbidden variable set in the engine's environment does not reach the gate job, and one not on the list does")
    void aForbiddenVariableDoesNotReachTheGate() throws Exception {
        theChatHoldsAnOpenOrder("");
        Files.writeString(repo.resolve("build").resolve("release-gate.sh"),
            "#!/bin/bash\necho \"[$GITHUB_TOKEN][$MY_SERVICE_API_KEY][$KEEP_ME]\" > \"$PWD/gate-env.txt\"\n");
        String known = chat;
        publish = new PublishTool("gh", root -> known.equals(root) ? record : null, jobs,
            Map.of("GITHUB_TOKEN", "ghp-secret", "MY_SERVICE_API_KEY", "k-secret", "KEEP_ME", "kept"));

        ToolResponse answer = gateCall();

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        ShellJobs.Status ended = jobs.await(String.valueOf(fieldOf(answer, "jobId")), chat, 30).orElseThrow();
        assertEquals("finished", ended.state(), ended.tail());
        // the person's own login profile may print a line of its own first: the marker is the script's alone
        assertEquals("[][][kept]", Files.readString(repo.resolve("gate-env.txt")).strip());
    }

    @Test
    @DisplayName("I5b (7): the schema's action enum is exactly push, release, delete_ref, ci_rerun, gate and an unknown action lists those five")
    void theFiveActionsAreNamed() {
        Map<?, ?> properties = (Map<?, ?>) publish.getInputSchema().get("properties");
        Map<?, ?> action = (Map<?, ?>) properties.get("action");
        assertEquals(List.of("push", "release", "delete_ref", "ci_rerun", "gate"), action.get("enum"));

        ObjectNode arguments = JSON.createObjectNode().put("action", "bogus").put("folder", repo.toString());
        ToolResponse unknown = CallerIdentity.supplied(chat).speaking(() -> publish.execute(arguments));

        assertFalse(unknown.isSuccess());
        assertEquals("INVALID_PARAMETER", unknown.getError().getCode());
        assertTrue(unknown.getError().getMessage().contains("push, release, delete_ref, ci_rerun, gate"), unknown.getError().getMessage());
    }
}
