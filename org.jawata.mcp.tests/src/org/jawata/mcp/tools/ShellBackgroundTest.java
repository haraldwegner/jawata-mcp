package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The background shell (a change the person ordered, 2026-12-02): {@code shell} with {@code background=true} answers at once with a job, and
 * {@code shell_wait} asks for its end, shows the end of its output and stops it. The model is {@code hire} and {@code hire_wait}.
 */
class ShellBackgroundTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    private static final String LONG = WINDOWS ? "ping -n 40 127.0.0.1 >nul" : "sleep 40";
    private static final String THREE_SECONDS = WINDOWS ? "ping -n 4 127.0.0.1 >nul" : "sleep 3";

    @TempDir
    Path dir;

    private final List<String> started = new ArrayList<>();

    @AfterEach
    void endWhatIsStillRunning() {
        for (String id : started) {
            new ShellWaitTool().execute(JSON.createObjectNode().put("jobId", id).put("action", "stop"));
        }
    }

    private ToolResponse startInBackground(String line) {
        ObjectNode args = JSON.createObjectNode().put("command", line).put("folder", dir.toString()).put("background", true);
        ToolResponse response = new ShellTool().execute(args);
        if (response.isSuccess()) {
            started.add(String.valueOf(field(response, "jobId")));
        }
        return response;
    }

    private static ToolResponse askFor(String jobId, int waitSeconds) {
        return new ShellWaitTool().execute(JSON.createObjectNode().put("jobId", jobId).put("waitSeconds", waitSeconds));
    }

    private static ToolResponse stop(String jobId) {
        return new ShellWaitTool().execute(JSON.createObjectNode().put("jobId", jobId).put("action", "stop"));
    }

    private static Object field(ToolResponse response, String name) {
        return response.getData() instanceof Map<?, ?> data ? data.get(name) : null;
    }

    private static String code(ToolResponse response) {
        return response.isSuccess() ? "success" : response.getError().getCode();
    }

    @Test
    @DisplayName("a command started with background=true answers at once with a job, and shell_wait gives its end: exit code, output file and the end of its output")
    void aBackgroundCommandIsAskedForByItsJob() throws Exception {
        ToolResponse begun = startInBackground("echo background-marker");
        String jobId = String.valueOf(field(begun, "jobId"));

        ToolResponse ended = askFor(jobId, 20);

        assertAll(
            () -> assertEquals("success", code(begun)),
            () -> assertTrue(jobId.startsWith("job-"), jobId),
            () -> assertEquals("success", code(ended)),
            () -> assertEquals("finished", field(ended, "state"), String.valueOf(ended.getData())),
            () -> assertEquals(Integer.valueOf(0), field(ended, "exitCode")),
            () -> assertTrue(String.valueOf(field(ended, "tail")).contains("background-marker"), "the end of the output: " + field(ended, "tail")),
            () -> assertTrue(Files.readString(Path.of(String.valueOf(field(ended, "outputFile")))).contains("background-marker"),
                "the output file does not hold the output"));
    }

    @Test
    @DisplayName("a command that fails ends as finished with its own exit code, which is an answer and not a fault")
    void aFailingCommandEndsWithItsExitCode() {
        String jobId = String.valueOf(field(startInBackground("exit 3"), "jobId"));

        ToolResponse ended = askFor(jobId, 20);

        assertAll(
            () -> assertEquals("finished", field(ended, "state")),
            () -> assertEquals(Integer.valueOf(3), field(ended, "exitCode")));
    }

    @Test
    @DisplayName("a running job says so with the seconds it has printed nothing, and stop ends it")
    void aRunningJobIsSeenAndStopped() {
        long before = System.nanoTime();
        String jobId = String.valueOf(field(startInBackground(LONG), "jobId"));

        ToolResponse running = askFor(jobId, 0);
        ToolResponse stopped = stop(jobId);
        ToolResponse stoppedAgain = stop(jobId);
        long seconds = (System.nanoTime() - before) / 1_000_000_000L;

        assertAll(
            () -> assertEquals("running", field(running, "state"), String.valueOf(running.getData())),
            () -> assertTrue(running.getData() instanceof Map<?, ?> data && data.containsKey("idleSeconds"), "a running job reports idleSeconds"),
            () -> assertEquals("stopped", field(stopped, "state"), String.valueOf(stopped.getData())),
            () -> assertEquals("JOB_NOT_RUNNING", code(stoppedAgain), "stopping an ended job is told, not repeated"),
            () -> assertTrue(seconds < 30, "stop did not end the job at once: " + seconds + " s"));
    }

    @Test
    @DisplayName("shell_wait returns the moment the job ends, not when the wait is over")
    void theWaitReturnsWhenTheJobEnds() {
        String jobId = String.valueOf(field(startInBackground(THREE_SECONDS), "jobId"));
        long before = System.nanoTime();

        ToolResponse ended = askFor(jobId, 60);
        long seconds = (System.nanoTime() - before) / 1_000_000_000L;

        assertAll(
            () -> assertEquals("finished", field(ended, "state"), String.valueOf(ended.getData())),
            () -> assertTrue(seconds < 30, "waited " + seconds + " s for a job that takes 3"));
    }

    @Test
    @DisplayName("a job is its caller's alone: another caller can neither wait for it nor stop it, and an unknown id is told")
    void aJobBelongsToItsCaller() {
        ObjectNode args = JSON.createObjectNode().put("command", LONG).put("folder", dir.toString()).put("background", true);
        ToolResponse begun = CallerIdentity.supplied("caller-a").speaking(() -> new ShellTool().execute(args));
        String jobId = String.valueOf(field(begun, "jobId"));
        started.add(jobId);
        ObjectNode ask = JSON.createObjectNode().put("jobId", jobId);
        ObjectNode end = JSON.createObjectNode().put("jobId", jobId).put("action", "stop");

        ToolResponse otherWaits = CallerIdentity.supplied("caller-b").speaking(() -> new ShellWaitTool().execute(ask));
        ToolResponse otherStops = CallerIdentity.supplied("caller-b").speaking(() -> new ShellWaitTool().execute(end));
        ToolResponse ownWaits = CallerIdentity.supplied("caller-a").speaking(() -> new ShellWaitTool().execute(ask));
        ToolResponse ownStops = CallerIdentity.supplied("caller-a").speaking(() -> new ShellWaitTool().execute(end));
        ToolResponse unknown = askFor("job-nothing", 0);

        assertAll(
            () -> assertEquals("NO_SUCH_JOB", code(otherWaits)),
            () -> assertEquals("NO_SUCH_JOB", code(otherStops)),
            () -> assertEquals("running", field(ownWaits, "state"), String.valueOf(ownWaits.getData())),
            () -> assertEquals("stopped", field(ownStops, "state"), String.valueOf(ownStops.getData())),
            () -> assertEquals("NO_SUCH_JOB", code(unknown)));
    }

    @Test
    @DisplayName("a wait above the largest is refused, not cut, and a call with no job id is refused")
    void theWaitHasALimitAndNeedsAJob() {
        ToolResponse tooLong = askFor("job-anything", ShellWaitTool.MAX_WAIT_SECONDS + 1);
        ToolResponse noJob = new ShellWaitTool().execute(JSON.createObjectNode());

        assertAll(
            () -> assertFalse(tooLong.isSuccess(), "a wait above the largest was accepted"),
            () -> assertTrue(String.valueOf(tooLong.getError()).contains(String.valueOf(ShellWaitTool.MAX_WAIT_SECONDS)), String.valueOf(tooLong.getError())),
            () -> assertFalse(noJob.isSuccess(), "a call with no job id was accepted"));
    }
}
