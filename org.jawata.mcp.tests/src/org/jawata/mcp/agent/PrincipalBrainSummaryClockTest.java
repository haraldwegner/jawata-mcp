package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.SeatTree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes K1: the summary of the turns a reopen leaves out had no clock of its own and ran under the lock that starts main's brain, so a
 * maker that never answered held every other start. The tests here pin the clock (a maker that never answers is cut at the seconds set), the
 * lock (a call that takes the starting lock answers while a summary is in flight), and the control (a maker that answers at once is given).
 * The brains are the stand-in agent, named as the program "cursor". The setup repeats the private setup of
 * {@link PrincipalBrainReopenTest} and {@link PrincipalBrainSummaryMakerTest}, which cannot be called from here.
 */
class PrincipalBrainSummaryClockTest {

    private Path dir;
    private Path agentSource;

    @BeforeEach
    void putTheStandInAgentOnDisk() throws IOException {
        dir = Files.createTempDirectory("jawata-summary-clock-");
        try (InputStream in = PrincipalBrainSummaryClockTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            agentSource = dir.resolve("FakeAcpAgent.java");
            Files.write(agentSource, in.readAllBytes());
        }
        MainSessions.install(dir.resolve("main-sessions"));
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        MainSessions.uninstall();
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** A brain on the stand-in agent, named as the program "cursor", so the left-out turns are summarised. */
    private PrincipalBrain onTheStandIn() {
        Map<String, String> environment = new HashMap<>();
        environment.put("FAKE_ACP_STATE", dir.toString());
        // a stack large enough for the stand-in to read a handover of the full 60,000 characters with its regular expressions
        AcpBrainSession.Program started = new AcpBrainSession.Program(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Xss256m", agentSource.toString(), "cursor"), environment);
        return new PrincipalBrain(HostProcesses.system(), Optional.of(started), HireSite.in(dir), null, List.of("inspect"),
            new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
    }

    /** A conversation longer than the handover allows, whose first turn alone holds EARLIERWORD. */
    private static List<AgentRecorder.Turn> aLongConversation() {
        List<AgentRecorder.Turn> turns = new ArrayList<>();
        turns.add(new AgentRecorder.Turn(List.of("remember EARLIERWORD"), List.of("noted"), List.of()));
        for (int i = 0; i < 300; i++) {
            turns.add(new AgentRecorder.Turn(List.of("question " + i + " " + "x".repeat(150)), List.of("answer " + i + " " + "y".repeat(150)), List.of()));
        }
        return turns;
    }

    /** The call that opens the conversation (conversation(), then the note it leaves) by reflection, on a daemon thread, as its answer. */
    private static FutureTask<String> opening(PrincipalBrain brain) {
        FutureTask<String> task = new FutureTask<>(() -> {
            var start = PrincipalBrain.class.getDeclaredMethod("conversation");
            start.setAccessible(true);
            try {
                start.invoke(brain);
            } catch (InvocationTargetException failed) {
                throw failed.getCause() instanceof Exception cause ? cause : failed;
            }
            var owed = PrincipalBrain.class.getDeclaredField("owedNote");
            owed.setAccessible(true);
            return (String) owed.get(brain);
        });
        Thread thread = new Thread(task, "summary-clock-test");
        thread.setDaemon(true);
        thread.start();
        return task;
    }

    private static String head(String text) {
        return text == null ? "null" : text.length() > 300 ? text.substring(0, 300) + "..." : text;
    }

    @Test
    @DisplayName("K1: a summary maker that never answers is cut at the clock, and the first prompt says no summary was made")
    void aMakerThatNeverAnswersIsCutAtTheClock() throws Exception {
        PrincipalBrain brain = onTheStandIn();
        try {
            CountDownLatch never = new CountDownLatch(1);
            brain.summarizeWith(leftOut -> {
                try {
                    never.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return Optional.empty();
            });
            brain.summaryClock(3);
            brain.reopen("conv-clock", aLongConversation());
            FutureTask<String> opening = opening(brain);
            String note;
            try {
                note = opening.get(10, TimeUnit.SECONDS);
            } catch (TimeoutException hung) {
                opening.cancel(true);
                throw new AssertionError("the call that opens the conversation did not answer within 10 seconds");
            } catch (ExecutionException failed) {
                throw failed.getCause() instanceof Exception cause ? cause : failed;
            }
            assertTrue(note.contains("no summary of them was made"), "the note does not say that no summary was made: " + head(note));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("K1: a blocked summary does not hold the lock that starts the brain, so a call that takes that lock answers while it is in flight")
    void aBlockedSummaryDoesNotHoldTheLockThatStartsTheBrain() throws Exception {
        PrincipalBrain brain = onTheStandIn();
        Path folder = Files.createTempDirectory(dir, "work-");
        try {
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch never = new CountDownLatch(1);
            brain.summarizeWith(leftOut -> {
                started.countDown();
                try {
                    never.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return Optional.empty();
            });
            brain.summaryClock(8);
            brain.reopen("conv-lock", aLongConversation());
            FutureTask<String> opening = opening(brain);
            if (!started.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("the summary maker did not start within 10 seconds");
            }
            FutureTask<Void> working = new FutureTask<>(() -> {
                brain.workIn(folder.toString());
                return null;
            });
            Thread lock = new Thread(working, "summary-clock-work");
            lock.setDaemon(true);
            lock.start();
            try {
                working.get(2, TimeUnit.SECONDS);
            } catch (TimeoutException hung) {
                working.cancel(true);
                throw new AssertionError("workIn, a call that takes the lock which starts the brain, while a summary is in flight did not answer within 2 seconds");
            }
            try {
                opening.get(20, TimeUnit.SECONDS);
            } catch (TimeoutException | ExecutionException ended) {
                opening.cancel(true);
            }
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("K1, control: a summary maker that answers at once has its summary in the first prompt")
    void aMakerThatAnswersAtOnceIsGiven() throws Exception {
        PrincipalBrain brain = onTheStandIn();
        try {
            brain.summarizeWith(leftOut -> Optional.of("Earlier the person asked to remember EARLIERWORD."));
            brain.reopen("conv-answers", aLongConversation());
            String note = opening(brain).get(60, TimeUnit.SECONDS);
            assertAll(
                () -> assertTrue(note.contains("A summary of the conversation before these turns:"), "the summary is not introduced: " + head(note)),
                () -> assertTrue(note.contains("Earlier the person asked to remember EARLIERWORD."), "the made summary is not in the note: " + head(note)),
                () -> assertFalse(note.contains("no summary of them was made"), "the note says no summary was made though one was: " + head(note)));
        } finally {
            brain.close();
        }
    }
}
