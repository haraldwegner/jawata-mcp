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
}
