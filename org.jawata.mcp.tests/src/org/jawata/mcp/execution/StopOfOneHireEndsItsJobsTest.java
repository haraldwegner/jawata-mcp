package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ShellTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes row 28hb-160 (Q1): the Stop of ONE hire (the Agent Control panel, hire_wait action=stop) stops the hire and the hires below it, and it
 * also ends every background job they started through the shell tool, as stop-all already does. A {@code sleep 600} started in the background
 * must not outlive the Stop.
 */
class StopOfOneHireEndsItsJobsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path dir;

    private final CountDownLatch end = new CountDownLatch(1);
    private final List<Thread> held = new ArrayList<>();
    private final List<Long> started = new ArrayList<>();

    @BeforeEach
    void onlyWhereTheMarksAreRead() {
        assumeTrue(System.getProperty("os.name", "").toLowerCase().startsWith("linux"), "the marks are read on Linux");
    }

    @AfterEach
    void endTheHiresAndTheirSleeps() throws InterruptedException {
        end.countDown();
        for (Thread thread : held) {
            thread.join(5_000);
        }
        for (long pid : started) {
            ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly);
        }
    }

    private void running(String seat, String planId, String leadId) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin(seat, "q1 " + planId, "", leadId, Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                // stopped
            }
        });
        thread.setDaemon(true);
        held.add(thread);
        thread.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the " + seat + " hire did not register");
    }

    /** Starts a background {@code sleep 600} through the shell tool as this hire's own command, and answers its pid, learned from a file. */
    private long backgroundSleepOf(String planId) throws Exception {
        Path pidFile = dir.resolve(planId + ".pid");
        ToolResponse ran = CallerIdentity.supplied(planId).speaking(() -> new ShellTool().execute(JSON.createObjectNode()
            .put("command", "echo $$ > " + pidFile + "; exec sleep 600").put("folder", dir.toString()).put("background", true)));
        assertTrue(ran.isSuccess(), String.valueOf(ran.getError()));
        for (int i = 0; i < 250 && (!Files.exists(pidFile) || !Files.readString(pidFile).endsWith("\n")); i++) {
            Thread.sleep(20);
        }
        long pid = Long.parseLong(Files.readString(pidFile).strip());
        started.add(pid);
        assertTrue(alive(pid), "CONTROL: the background sleep of " + planId + " is not running");
        return pid;
    }

    private static boolean alive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static boolean goneWithin5Seconds(long pid) throws InterruptedException {
        for (int i = 0; i < 250 && alive(pid); i++) {
            Thread.sleep(20);
        }
        return !alive(pid);
    }

    @Test
    @DisplayName("28hb-160 (a): stopping one hire ends the background job it started through the shell")
    void theStoppedHiresBackgroundJobIsEnded() throws Exception {
        running("developer", "plan-q1-solo", "q1-key-a");
        long pid = backgroundSleepOf("plan-q1-solo");

        List<String> names = HireRegistry.shared().stopTree("plan-q1-solo", null);

        assertTrue(names.size() == 1 && names.get(0).endsWith("· developer"), "the stop still names the hire it stopped: " + names);
        assertTrue(goneWithin5Seconds(pid), "the background sleep " + pid + " of the stopped hire is still alive after the stop");
    }

    @Test
    @DisplayName("28hb-160 (b): stopping a lead also ends the background job of a hire below it")
    void aHireBelowTheStoppedOnesJobIsEndedToo() throws Exception {
        running("developer", "plan-q1-upper", "q1-key-b");
        running("developer", "plan-q1-lower", "plan-q1-upper");
        long upper = backgroundSleepOf("plan-q1-upper");
        long lower = backgroundSleepOf("plan-q1-lower");

        HireRegistry.shared().stopTree("plan-q1-upper", null);

        assertTrue(goneWithin5Seconds(lower), "the background sleep " + lower + " of the hire below is still alive after the stop");
        assertTrue(goneWithin5Seconds(upper), "the background sleep " + upper + " of the stopped lead is still alive after the stop");
    }

    @Test
    @DisplayName("28hb-160 (c): a hire under no stopped plan keeps its background job")
    void aHireNotUnderTheStoppedPlanKeepsItsJob() throws Exception {
        running("developer", "plan-q1-stopped", "q1-key-c");
        running("developer", "plan-q1-bystander", "q1-key-other");
        backgroundSleepOf("plan-q1-stopped");
        long bystander = backgroundSleepOf("plan-q1-bystander");

        HireRegistry.shared().stopTree("plan-q1-stopped", null);

        Thread.sleep(500);
        assertTrue(alive(bystander), "the sleep " + bystander + " of a hire under no stopped plan was ended");
    }

    @Test
    @DisplayName("K3 (i): the Stop of a lead ends the process of a hire below it that has already ended, as stop-all does")
    void theStopOfALeadEndsTheProcessOfAnEndedHireBelowIt() throws Exception {
        running("pm", "plan-k3-i-lead", "");
        // the hire below the lead runs, opens its plan and ends: its registration is gone, its plan is still known as issued under the lead
        Thread below = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "k3 i below", "", "plan-k3-i-lead", Optional.empty())) {
                HireRegistry.shared().planOpened("plan-k3-i-below");
            }
        });
        below.start();
        below.join(5_000);
        ProcessBuilder sleeping = new ProcessBuilder("sleep", "60").directory(dir.toFile());
        sleeping.environment().put(HireProcesses.VARIABLE, "plan-k3-i-below");
        long pid = sleeping.start().pid();
        started.add(pid);
        assertTrue(alive(pid), "CONTROL: the marked sleep of the ended hire is not running");

        HireRegistry.shared().stopTree("plan-k3-i-lead", null);

        assertTrue(goneWithin5Seconds(pid), "the Stop of the lead left the process " + pid + " of its ended hire running");
    }

    @Test
    @DisplayName("K3 (ii): a shell job a hire started in the background, ended by that hire's Stop, reads stopped and not finished with exit 137")
    void aJobEndedByItsHiresStopReadsStopped() throws Exception {
        java.util.concurrent.atomic.AtomicReference<String> jobId = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> refused = new java.util.concurrent.atomic.AtomicReference<>();
        CountDownLatch jobStarted = new CountDownLatch(1);
        Thread hire = new Thread(() -> {
            try (HireRegistry.Registration registration = HireRegistry.shared().begin("developer", "k3 ii", "", "", Optional.empty())) {
                HireRegistry.shared().planOpened("plan-k3-ii");
                ToolResponse ran = CallerIdentity.supplied("plan-k3-ii").speaking(() -> new ShellTool().execute(JSON.createObjectNode()
                    .put("command", "sleep 60").put("folder", dir.toString()).put("background", true)));
                if (ran.isSuccess()) {
                    jobId.set(String.valueOf(((java.util.Map<?, ?>) ran.getData()).get("jobId")));
                } else {
                    refused.set(String.valueOf(ran.getError()));
                }
                jobStarted.countDown();
                end.await();
            } catch (InterruptedException stopped) {
                // stopped
            }
        });
        hire.setDaemon(true);
        held.add(hire);
        hire.start();
        assertTrue(jobStarted.await(5, TimeUnit.SECONDS), "the hire did not get to start its job");
        assertTrue(jobId.get() != null, "CONTROL: the hire's background job was refused: " + refused.get());
        assertTrue(org.jawata.mcp.tools.ShellJobs.shared().isRunning(jobId.get(), "plan-k3-ii"), "CONTROL: the job is not running before the Stop");

        HireRegistry.shared().stopTree("plan-k3-ii", null);

        org.jawata.mcp.tools.ShellJobs.Status after = org.jawata.mcp.tools.ShellJobs.shared().await(jobId.get(), "plan-k3-ii", 5).orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals("stopped", after.state(),
            "the job ended by its hire's Stop reads " + after.state() + ", exit " + after.exitCode());
    }

    @Test
    @DisplayName("K3 (ii) control: the Stop of a hire that started no background job stops that hire and changes nothing of another hire's job")
    void theStopOfAHireWithoutAJobLeavesAnotherHiresJobRunning() throws Exception {
        java.util.concurrent.atomic.AtomicReference<String> jobId = new java.util.concurrent.atomic.AtomicReference<>();
        CountDownLatch jobStarted = new CountDownLatch(1);
        Thread other = new Thread(() -> {
            try (HireRegistry.Registration registration = HireRegistry.shared().begin("developer", "k3 ii control other", "", "", Optional.empty())) {
                HireRegistry.shared().planOpened("plan-k3-ii-other");
                ToolResponse ran = CallerIdentity.supplied("plan-k3-ii-other").speaking(() -> new ShellTool().execute(JSON.createObjectNode()
                    .put("command", "sleep 60").put("folder", dir.toString()).put("background", true)));
                jobId.set(ran.isSuccess() ? String.valueOf(((java.util.Map<?, ?>) ran.getData()).get("jobId")) : null);
                jobStarted.countDown();
                end.await();
            } catch (InterruptedException stopped) {
                // stopped
            }
        });
        other.setDaemon(true);
        held.add(other);
        other.start();
        assertTrue(jobStarted.await(5, TimeUnit.SECONDS) && jobId.get() != null, "CONTROL: the other hire's job did not start");
        running("developer", "plan-k3-ii-quiet", "k3-ii-key");

        List<String> names = HireRegistry.shared().stopTree("plan-k3-ii-quiet", null);

        Thread.sleep(500);
        assertTrue(names.size() == 1 && names.get(0).endsWith("· developer"), "the Stop names the one hire it stopped: " + names);
        assertTrue(org.jawata.mcp.tools.ShellJobs.shared().isRunning(jobId.get(), "plan-k3-ii-other"), "the Stop of a hire with no job ended another hire's job");
    }

    @Test
    @DisplayName("K3 (iii): outside HireRegistry and HireProcesses no production class calls HireProcesses.endMarked; the scan finds a call where there is one")
    void onlyTheRegistryEndsAHiresProcesses() throws java.io.IOException {
        java.util.regex.Pattern call = java.util.regex.Pattern.compile("HireProcesses\\s*(\\.|::)\\s*endMarked");
        java.util.function.UnaryOperator<String> codeOnly = text -> text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " ");
        assertTrue(call.matcher(codeOnly.apply("int n = org.jawata.mcp.execution.HireProcesses.endMarked(plans).size();")).find(),
            "CONTROL: the scan does not see a call that is there");
        org.junit.jupiter.api.Assertions.assertFalse(call.matcher(codeOnly.apply("// HireProcesses.endMarked(plans)\n/* HireProcesses.endMarked */")).find(),
            "CONTROL: the scan takes a comment for a call");
        Path root = null;
        for (Path candidate = Path.of("").toAbsolutePath(); candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve("org.jawata.mcp/src"))) {
                root = candidate;
                break;
            }
        }
        assertTrue(root != null, "the production sources are missing: looked for the folder " + Path.of("").toAbsolutePath().resolve("org.jawata.mcp/src")
            + " and for org.jawata.mcp/src under each folder above it, and found none; the rule cannot be proven without them");
        List<String> callers = new ArrayList<>();
        try (java.util.stream.Stream<Path> walk = Files.walk(root.resolve("org.jawata.mcp/src"))) {
            for (Path file : walk.filter(p -> p.getFileName().toString().endsWith(".java")).toList()) {
                String name = file.getFileName().toString();
                if (!name.equals("HireRegistry.java") && !name.equals("HireProcesses.java")
                    && call.matcher(codeOnly.apply(Files.readString(file, java.nio.charset.StandardCharsets.UTF_8))).find()) {
                    callers.add(name);
                }
            }
        }

        org.junit.jupiter.api.Assertions.assertEquals(List.of(), callers,
            "a class outside HireRegistry ends the processes of a hire's plan by itself; the registry ends them in one place");
    }
}
