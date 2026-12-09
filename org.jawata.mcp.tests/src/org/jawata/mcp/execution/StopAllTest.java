package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ShellTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/** Stop all ends every hire under a chat, their hires included, and every process those hires started (sprint 28h-bugfixes, 1a, M4). */
class StopAllTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int STARTS = 30;
    private static final int REPLACEMENTS = 300;

    @TempDir
    Path dir;

    private final CountDownLatch end = new CountDownLatch(1);
    private final List<Thread> held = new ArrayList<>();

    @AfterEach
    void endTheHires() throws InterruptedException {
        end.countDown();
        for (Thread thread : held) {
            thread.join(5_000);
        }
    }

    private void running(String seat, String planId, String leadId) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin(seat, "m4 " + planId, "", leadId, Optional.empty())) {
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

    @Test
    @DisplayName("one stop-all stops two hires and a hire's own hire under the chat, names all three, and leaves another chat's hire running")
    void stopAllStopsEveryHireUnderTheChat() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor("m4-key", "m4-chat");
        running("pm", "plan-m4-pm", "m4-key");
        running("chief-engineer", "plan-m4-chief", "plan-m4-pm");
        running("developer", "plan-m4-solo", "m4-key");
        running("developer", "plan-m4-other", "m4-other-key");

        HireRegistry.StoppedAll stopped = hires.stopAll("m4-chat");

        assertAll(
            () -> assertEquals(3, stopped.names().size(), "stopped: " + stopped.names()),
            () -> assertTrue(stopped.plans().containsAll(Set.of("plan-m4-pm", "plan-m4-chief", "plan-m4-solo")), "plans: " + stopped.plans()),
            () -> assertFalse(stopped.plans().contains("plan-m4-other"), "another chat's hire was taken: " + stopped.plans()));
    }

    @Test
    @DisplayName("a detached script a hire started through the shell is gone after its processes are ended")
    void aDetachedProcessOfAHireIsEnded() throws Exception {
        assumeTrue(System.getProperty("os.name", "").toLowerCase().startsWith("linux"), "the marks are read on Linux");
        HireRegistry.shared().speaksFor("m4-key-2", "m4-chat-2");
        running("developer", "plan-m4-detach", "m4-key-2");
        // Stop-all looks right after the start, when the program may still be replacing itself, and a program caught in a replacement
        // shows an empty environment for a moment. Each "env" is one more replacement, so the look falls into that time; it is
        // repeated because one look meets such a moment only now and then.
        List<Integer> missed = new ArrayList<>();
        for (int start = 0; start < STARTS; start++) {
            ToolResponse ran = CallerIdentity.supplied("plan-m4-detach").speaking(() -> new ShellTool().execute(JSON.createObjectNode()
                .put("command", "setsid nohup " + "env ".repeat(REPLACEMENTS) + "sleep 60 >/dev/null 2>&1 & echo $!").put("folder", dir.toString())));
            assertTrue(ran.isSuccess(), String.valueOf(ran.getError()));
            String output = String.valueOf(((Map<?, ?>) ran.getData()).get("output")).strip();
            long pid = Long.parseLong(output.substring(output.lastIndexOf('\n') + 1));
            assertTrue(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "CONTROL: the detached sleep is not running");
            try {
                List<Long> ended = HireProcesses.endMarked(Set.of("plan-m4-detach"));
                for (int i = 0; i < 100 && ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false); i++) {
                    Thread.sleep(20);
                }
                if (!ended.contains(pid) || ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
                    missed.add(start);
                }
            } finally {
                ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly);
            }
        }
        assertEquals(List.of(), missed, "starts whose detached sleep stop-all did not end, of " + STARTS);
    }

    @Test
    @DisplayName("stop-all stops a hire whose session has not yet opened its plan, and does not stop a hire under another key")
    void aHireWhoseSessionHasNotYetOpenedItsPlanIsStoppedByStopAll() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor("m4-key-3", "m4-chat-3");
        CountDownLatch registeredFirst = new CountDownLatch(1);
        Thread first = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "m4 unopened", "", "m4-key-3", Optional.empty())) {
                registeredFirst.countDown();
                end.await();
            } catch (InterruptedException ended) {
                // stopped
            }
        });
        first.setDaemon(true);
        held.add(first);
        first.start();
        assertTrue(registeredFirst.await(5, TimeUnit.SECONDS), "the first hire did not register");
        CountDownLatch registeredOther = new CountDownLatch(1);
        Thread other = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "m4 other unopened", "", "m4-other-key-3", Optional.empty())) {
                registeredOther.countDown();
                end.await();
            } catch (InterruptedException ended) {
                // stopped
            }
        });
        other.setDaemon(true);
        held.add(other);
        other.start();
        assertTrue(registeredOther.await(5, TimeUnit.SECONDS), "the other hire did not register");

        HireRegistry.StoppedAll stopped = hires.stopAll("m4-chat-3");
        first.join(5_000);

        assertAll(
            () -> assertEquals(1, stopped.names().size(), "stopped: " + stopped.names()),
            () -> assertFalse(first.isAlive(), "the hire whose plan is not open is still running after stop-all"),
            () -> assertTrue(other.isAlive(), "a hire under another key was stopped"));
    }
}
