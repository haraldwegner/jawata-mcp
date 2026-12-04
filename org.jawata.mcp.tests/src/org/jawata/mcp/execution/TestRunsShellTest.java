package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.execution.TestFirst.Run;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ShellTool;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h z209b: a test run made through the jawata shell tool by a running hire counts as a run of the test-first check, as a {@code run_tests}
 * call does: kept in order under the hire's plan id, red when the command ended non-zero and green when it ended zero; a shell command that
 * runs no test is not kept.
 */
class TestRunsShellTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path dir;

    /** A registry that holds the shell tool, as the server's does, so a call passes through the same recording. */
    private final ToolRegistry registry = new ToolRegistry();

    {
        registry.register(new ShellTool());
    }

    @Test
    @DisplayName("28h z209b T1: a test command that ends non-zero in a running hire's jawata shell is kept as a red")
    void aFailingTestCommandIsKeptAsRed() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase().startsWith("windows"), "the stub is a POSIX script");
        String plan = "plan-z209b-red";
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "z209b " + plan, "", "", Optional.empty())) {
                HireRegistry.shared().planOpened(plan);
                registered.countDown();
                release.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        holder.setDaemon(true);
        holder.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the developer hire did not register as running");
        try {
            Path mvn = dir.resolve("mvn");
            Files.writeString(mvn, "#!/bin/sh\nexit 1\n");
            assertTrue(mvn.toFile().setExecutable(true), "the stub mvn could not be made executable");

            ToolResponse answered = registry.callTool("shell",
                JSON.createObjectNode().put("command", mvn + " -Dtest=FooTest test").put("folder", dir.toString()), CallerIdentity.supplied(plan));
            List<Run> kept = TestRuns.shared().take(plan);

            assertTrue(answered.isSuccess(), "the shell call itself was refused: " + answered.getError());
            assertEquals(List.of(Run.RED), kept);
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z209b T2: a test command that ends zero in a running hire's jawata shell is kept as a green")
    void aPassingTestCommandIsKeptAsGreen() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase().startsWith("windows"), "the stub is a POSIX script");
        String plan = "plan-z209b-green";
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "z209b " + plan, "", "", Optional.empty())) {
                HireRegistry.shared().planOpened(plan);
                registered.countDown();
                release.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        holder.setDaemon(true);
        holder.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the developer hire did not register as running");
        try {
            Path mvn = dir.resolve("mvn");
            Files.writeString(mvn, "#!/bin/sh\nexit 0\n");
            assertTrue(mvn.toFile().setExecutable(true), "the stub mvn could not be made executable");

            ToolResponse answered = registry.callTool("shell",
                JSON.createObjectNode().put("command", mvn + " -Dtest=FooTest test").put("folder", dir.toString()), CallerIdentity.supplied(plan));
            List<Run> kept = TestRuns.shared().take(plan);

            assertTrue(answered.isSuccess(), "the shell call itself was refused: " + answered.getError());
            assertEquals(List.of(Run.GREEN), kept);
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z209b T3 CONTROL: a shell command that runs no test keeps no run")
    void aCommandThatRunsNoTestKeepsNothing() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase().startsWith("windows"), "ls is a POSIX command");
        String plan = "plan-z209b-ls";
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "z209b " + plan, "", "", Optional.empty())) {
                HireRegistry.shared().planOpened(plan);
                registered.countDown();
                release.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        holder.setDaemon(true);
        holder.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the developer hire did not register as running");
        try {
            ToolResponse answered = registry.callTool("shell",
                JSON.createObjectNode().put("command", "ls").put("folder", dir.toString()), CallerIdentity.supplied(plan));
            List<Run> kept = TestRuns.shared().take(plan);

            assertTrue(answered.isSuccess(), "the shell call itself was refused: " + answered.getError());
            assertEquals(List.of(), kept);
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z209b T6: a shell record the caller says runs a test is kept as green for exit zero and red for non-zero")
    void aFlaggedShellRecordIsKeptByItsExitCode() {
        TestRuns runs = new TestRuns();
        runs.record("plan-flag", "shell", ToolResponse.success(java.util.Map.of("exitCode", 0)),
            true);
        runs.record("plan-flag", "shell", ToolResponse.success(java.util.Map.of("exitCode", 2)),
            true);

        assertEquals(List.of(Run.GREEN, Run.RED), runs.take("plan-flag"));
    }

    @Test
    @DisplayName("28h z209b T7: a shell record the caller says runs no test is kept as nothing even when its arguments carry a test command")
    void anUnflaggedShellRecordIsKeptAsNothing() {
        TestRuns runs = new TestRuns();
        runs.record("plan-noflag", "shell", ToolResponse.success(java.util.Map.of("exitCode", 0)),
            false);
        runs.record("plan-noflag", "shell", ToolResponse.success(java.util.Map.of("exitCode", 1)),
            false);

        assertEquals(List.of(), runs.take("plan-noflag"));
    }

    @Test
    @DisplayName("28h z209b T8: a failed shell answer, or one without a numeric exitCode, is no run")
    void aFailedOrExitlessShellAnswerIsNoRun() {
        TestRuns runs = new TestRuns();
        runs.record("plan-notrun", "shell", ToolResponse.error("REFUSED", "refused", "none"),
            true);
        runs.record("plan-notrun", "shell", ToolResponse.success(java.util.Map.of("output", "x")),
            true);

        assertEquals(List.of(Run.NOT_RUN, Run.NOT_RUN), runs.take("plan-notrun"));
    }

    @Test
    @DisplayName("28h z209b T9: a run_tests record ignores the flag")
    void aRunTestsRecordIgnoresTheFlag() {
        TestRuns runs = new TestRuns();
        ToolResponse ran = ToolResponse.success(java.util.Map.of("summary", java.util.Map.of("total", 2, "passed", 1, "failed", 1)));
        runs.record("plan-rt", "run_tests", ran, true);
        runs.record("plan-rt", "run_tests", ran, false);

        assertEquals(List.of(Run.RED, Run.RED), runs.take("plan-rt"));
    }
}
