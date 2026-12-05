package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.jawata.core.host.HostCommand;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.tools.ShellJobs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes H30, his requirement of 2026-12-05: a command the chat's brain started in the background ends as a new turn of that brain, as a
 * hire's report does, so nobody sits in {@code shell_wait} waiting for it. A job another caller started gives this session no turn.
 */
class BackgroundJobEndsAsATurnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private final List<String> prompts = new CopyOnWriteArrayList<>();
    private AcpServer server;

    @AfterEach
    void close() {
        if (server != null) {
            server.closed();
        }
    }

    private String connect() {
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                answer(prompt, chunks, call -> { });
            }

            @Override
            public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls) {
                prompts.add(prompt);
                chunks.accept("ok");
            }
        };
        server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        return said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    private boolean waitUntil(java.util.function.BooleanSupplier condition, int seconds) throws InterruptedException {
        for (int i = 0; i < seconds * 20 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    @Test
    @DisplayName("28h-bugfixes H30: a background command the session started ends as a new turn naming the job, its exit and its last lines; another caller's job gives no turn")
    void aBackgroundCommandEndsAsATurnOfItsSession() throws Exception {
        Assumptions.assumeFalse(org.jawata.core.host.HostOS.current().isWindows(), "the fixture is a POSIX shell; the Windows path has no equivalent one-liner");
        String session = connect();

        ShellJobs.shared().start(HostCommand.of(List.of("bash", "-c", "echo someone-elses-h30-job")), "echo someone-elses-h30-job",
            "another-caller-h30", Duration.ofSeconds(60));
        ShellJobs.Status started = ShellJobs.shared().start(HostCommand.of(List.of("bash", "-c", "echo the-h30-job-is-done; exit 3")),
            "echo the-h30-job-is-done; exit 3", session, Duration.ofSeconds(60));

        boolean told = waitUntil(() -> prompts.stream().anyMatch(prompt -> prompt.contains(started.jobId())), 10);
        Thread.sleep(500);

        assertAll(
            () -> assertTrue(told, "the session was given no turn when its background command ended: " + prompts),
            () -> assertTrue(prompts.stream().anyMatch(p -> p.contains(started.jobId()) && p.contains("exit code 3") && p.contains("the-h30-job-is-done")),
                "the turn does not name the job's exit and last lines: " + prompts),
            () -> assertTrue(prompts.stream().noneMatch(p -> p.contains("someone-elses-h30-job")),
                "CONTROL: a job another caller started gave this session a turn: " + prompts));
    }
}
