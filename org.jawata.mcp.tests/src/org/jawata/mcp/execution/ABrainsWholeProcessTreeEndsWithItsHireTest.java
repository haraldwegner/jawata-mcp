package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28hb-2c, finding z91: the brain's process is ended together with every process the brain program started, on each way a hire can end.
 * The stand-in brain is the protocol stand-in agent behind a shell line that first starts a long-lived child of its own and writes its
 * process id to a file; after the hire's end that child must not be alive.
 */
class ABrainsWholeProcessTreeEndsWithItsHireTest {

    private Path dir;
    private Path childPid;
    private AcpBrainSession.Program brain;

    @BeforeEach
    void startABrainThatHasAChildOfItsOwn() throws IOException {
        Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase().contains("win"), "the brain fixture is a POSIX shell script: the stand-in brain is a POSIX shell line");
        dir = Files.createTempDirectory("jawata-brain-tree-");
        try (InputStream in = ABrainsWholeProcessTreeEndsWithItsHireTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        childPid = dir.resolve("child.pid");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String line = "sleep 300 >/dev/null 2>&1 </dev/null & echo $! > '" + childPid + "'; exec '" + java + "' '"
            + dir.resolve("FakeAcpAgent.java") + "'";
        brain = new AcpBrainSession.Program(List.of("sh", "-c", line), Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void endWhatTheTestStartedAndRemoveIt() throws IOException {
        if (dir == null) {
            return;
        }
        // a stand-in process of a test is ended in the test's own clean-up, whatever the test found
        if (Files.exists(childPid)) {
            ProcessHandle.of(Long.parseLong(Files.readString(childPid).strip())).ifPresent(ProcessHandle::destroyForcibly);
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private long theChildsPid() throws IOException {
        return Long.parseLong(Files.readString(childPid).strip());
    }

    private static boolean endsWithin(long pid, int seconds) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < until) {
            if (!ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }

    @Test
    @DisplayName("z91 (b): a brain that exits by itself when its input closes leaves no process its program started")
    void aBrainThatExitsOnItsOwnLeavesNoDescendant() throws Exception {
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(HostProcesses.system(), brain, HireSite.in(dir), null,
                List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), AcpBrainSession.OwnTools.KEPT)) {
            assertTrue(Files.exists(childPid), "the stand-in brain did not start its child");
            assertTrue(ProcessHandle.of(theChildsPid()).map(ProcessHandle::isAlive).orElse(false), "the brain's child is not running before the end");
        }
        assertTrue(endsWithin(theChildsPid(), 5), "the child of a brain that exited by itself is still running after the hire ended");
    }

    @Test
    @DisplayName("z91 (a): a hire stopped while its brain works leaves no process its program started")
    void aStoppedHiresBrainLeavesNoDescendant() throws Exception {
        String seat = "z91-seat-" + System.nanoTime();
        String brief = "z91-brief";
        Thread worker = new Thread(() -> {
            try (HireRegistry.Registration registration = HireRegistry.shared().begin(seat, brief, "", "", Optional.empty())) {
                AcpBrainSession.run(HostProcesses.system(), brain, HireSite.in(dir), "HANG", null, List.of(), Optional.empty(),
                    HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT);
            } catch (Exception stopped) {
                // a stopped hire ends in whatever way its run reports; the test reads the processes
            }
        }, "z91-stopped-hire");
        worker.setDaemon(true);
        worker.start();
        try {
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!Files.exists(childPid) && System.nanoTime() < until) {
                Thread.sleep(50);
            }
            assertTrue(Files.exists(childPid), "the stand-in brain did not start its child");
            Thread.sleep(1_500); // the brain has its session open and is in its prompt
            assertFalse(HireRegistry.shared().stopNaming(seat, brief).isEmpty(), "the stop found no running hire");
            assertTrue(endsWithin(theChildsPid(), 10), "the child of a stopped hire's brain is still running");
        } finally {
            worker.interrupt();
            worker.join(10_000);
        }
    }
}
