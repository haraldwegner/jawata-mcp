package org.jawata.mcp.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What asks for the end of a command started with {@code shell(background=true)}, the way {@code hire_wait} asks for the end of a hire: the state
 * of one job, waiting a few seconds for a running one, and with {@code action="stop"} ending it. A job belongs to the caller that started it.
 */
public final class ShellWaitTool implements Tool {

    /**
     * The longest one call waits, 280 seconds: a client such as Claude Code aborts a tool call that has been silent for 300, and a longer wait
     * would be cut off by it (measured 2026-12-02: a shell call asked to sleep 570 s was aborted after 300). A larger value is refused, not clamped.
     */
    static final int MAX_WAIT_SECONDS = 280;

    private final ShellJobs jobs;

    /** The tool of the engine, asking the engine's one registry of jobs. */
    public ShellWaitTool() {
        this(ShellJobs.shared());
    }

    public ShellWaitTool(ShellJobs jobs) {
        this.jobs = jobs;
    }

    @Override
    public String getName() {
        return "shell_wait";
    }

    @Override
    public String getDescription() {
        return """
            State of a command started with shell(background=true), and its end: call it after shell for as long as the job runs.

            shell_wait(jobId, waitSeconds=0..280): running (seconds, idleSeconds: how long it has printed nothing, outputFile, tail),
            finished (exitCode, outputFile, tail) or stopped. The call returns as soon as the job ends. While running, call again.
            action="stop" ends the job and everything it started. A job is yours alone.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        return Map.of("type", "object",
            "properties", Map.of(
                "jobId", Map.of("type", "string", "description", "From shell with background=true."),
                "waitSeconds", Map.of("type", "integer", "description", "0 to " + MAX_WAIT_SECONDS + " (default 0); the call returns the moment the job ends."),
                "action", Map.of("type", "string", "enum", List.of("wait", "stop"),
                    "description", "wait (default) or stop.")),
            "required", List.of("jobId"));
    }

    @Override
    public boolean changesCode() {
        return false;
    }

    @Override
    public ToolResponse execute(JsonNode arguments) {
        String jobId = arguments == null || !arguments.hasNonNull("jobId") ? "" : arguments.get("jobId").asText().strip();
        if (jobId.isEmpty()) {
            return ToolResponse.invalidParameter("jobId", "name the job to ask for: the jobId that shell answered");
        }
        boolean stop = "stop".equals(arguments.path("action").asText("wait"));
        if (!stop && arguments.path("waitSeconds").asInt(0) > MAX_WAIT_SECONDS) {
            return ToolResponse.invalidParameter("waitSeconds", "the largest wait is " + MAX_WAIT_SECONDS + " seconds; ask for " + MAX_WAIT_SECONDS
                + " or less and call again if the job is still running");
        }
        String caller = CallerIdentity.serving().map(CallerIdentity::id).orElse("");
        try {
            if (stop && !jobs.isRunning(jobId, caller)) {
                return jobs.status(jobId, caller).isPresent()
                    ? ToolResponse.error("JOB_NOT_RUNNING", "the job " + jobId + " has ended already", "ask shell_wait for its end instead")
                    : noSuchJob(jobId);
            }
            Optional<ShellJobs.Status> status;
            if (stop) {
                status = jobs.stop(jobId, caller);
            } else {
                // 28h-bugfixes H30: a hire waiting here for its background command reads waiting, with what it waits on, and not working
                try (org.jawata.mcp.execution.HireRegistry.Busy waiting =
                        org.jawata.mcp.execution.HireRegistry.shared().waitingOn(caller, "its background command " + jobId)) {
                    status = jobs.await(jobId, caller, Math.max(0, arguments.path("waitSeconds").asInt(0)));
                }
            }
            return status.map(ShellWaitTool::answer).orElseGet(() -> noSuchJob(jobId));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return ToolResponse.error("INTERRUPTED", "the wait was interrupted", null);
        }
    }

    private static ToolResponse noSuchJob(String jobId) {
        return ToolResponse.error("NO_SUCH_JOB", "you have no job with the id " + jobId, "start one with shell(background=true)");
    }

    private static ToolResponse answer(ShellJobs.Status status) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("jobId", status.jobId());
        data.put("state", status.state());
        if (status.exitCode() != null) {
            data.put("exitCode", status.exitCode());
        }
        data.put("seconds", status.seconds());
        if ("running".equals(status.state())) {
            data.put("idleSeconds", status.idleSeconds());
        }
        data.put("outputFile", status.outputFile().toString());
        data.put("truncated", status.truncated());
        data.put("tail", status.tail());
        return ToolResponse.success(data);
    }
}
