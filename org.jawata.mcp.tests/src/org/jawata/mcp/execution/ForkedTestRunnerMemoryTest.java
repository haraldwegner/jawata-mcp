package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h, Stage 27, row (z29): a test run is a JVM of its own, so the forked runner does not start one when the machine has less memory
 * available than the floor, saying how much there is, as the hire tool does for a hire; a machine that cannot say how much it has is admitted,
 * not guessed at. 28h-bugfixes H28 (his sign-off of 2026-12-07): such a run is no longer refused at once. It waits its turn for the memory
 * and for a free session slot, says what it waits for, and gives up with the reason said when the wait passes its limit or it is cancelled.
 */
class ForkedTestRunnerMemoryTest {

    @Test
    @DisplayName("28h z29: a test run is not admitted when the machine has less memory available than the floor, naming the figure and the floor; at the floor, above it, and with no figure it is admitted")
    void aTestRunIsRefusedWhenTheMachineIsOutOfMemory() {
        Optional<String> below = ForkedTestRunner.refuseForMemory(OptionalLong.of(200), 512);

        assertAll(
            () -> assertTrue(below.isPresent(), "a test run was let start on a machine with 200 MB available against a floor of 512"),
            () -> assertTrue(below.orElse("").contains("200") && below.orElse("").contains("512"), "the refusal names neither the figure nor the floor: " + below),
            () -> assertEquals(Optional.empty(), ForkedTestRunner.refuseForMemory(OptionalLong.of(512), 512), "CONTROL: a machine with exactly the floor was refused"),
            () -> assertEquals(Optional.empty(), ForkedTestRunner.refuseForMemory(OptionalLong.of(4000), 512), "CONTROL: a machine with plenty was refused"),
            () -> assertEquals(Optional.empty(), ForkedTestRunner.refuseForMemory(OptionalLong.empty(), 512), "CONTROL: a machine that cannot say how much it has was refused"));
    }

    @Test
    @DisplayName("H28: a run asked while the machine has too little memory waits, and is admitted once the memory is there")
    void aRunWaitsForMemoryAndIsAdmittedWhenItIsThere() throws Exception {
        AtomicInteger looks = new AtomicInteger();
        Semaphore slots = new Semaphore(1);
        ForkedTestRunner.Waiting waiting = new ForkedTestRunner.Waiting(() -> OptionalLong.of(looks.incrementAndGet() <= 3 ? 200 : 4000), 512, new ForkedTestRunner.SessionSlots(slots),5_000, 10);

        Optional<String> notStarted = waiting.forTheMachine(() -> false);

        assertAll(
            () -> assertEquals(Optional.empty(), notStarted, "THE CLAIM: a run asked on a machine short of memory was not started although the memory came"),
            () -> assertTrue(looks.get() > 3, "the run did not wait: it looked at the machine " + looks.get() + " time(s)"),
            () -> assertEquals(0, slots.availablePermits(), "an admitted run holds no session slot"));
    }

    @Test
    @DisplayName("H28: a run asked while every session slot is taken waits, says what it waits for, and is admitted when a slot is freed")
    void aRunWaitsForASlotAndIsAdmittedWhenOneIsFreed() throws Exception {
        Semaphore slots = new Semaphore(0);
        ForkedTestRunner.Waiting waiting = new ForkedTestRunner.Waiting(() -> OptionalLong.of(4000), 512, new ForkedTestRunner.SessionSlots(slots),5_000, 10);
        FutureTask<Optional<String>> asked = new FutureTask<>(() -> waiting.forTheMachine(() -> false));
        Thread run = new Thread(asked, "a-waiting-run");
        run.setDaemon(true);
        run.start();

        String said = null;
        for (int look = 0; look < 300 && said == null; look++) {
            Thread.sleep(10);
            said = waiting.waitingFor();
        }
        String whileWaiting = said;
        slots.release();
        Optional<String> notStarted = asked.get(5, TimeUnit.SECONDS);

        assertAll(
            () -> assertTrue(whileWaiting != null && whileWaiting.contains("running"), "a waiting run does not say what it waits for: " + whileWaiting),
            () -> assertEquals(Optional.empty(), notStarted, "THE CLAIM: a run asked while every slot was taken was not started although one was freed"),
            () -> assertEquals(0, slots.availablePermits(), "an admitted run holds no session slot"),
            () -> assertNull(waiting.waitingFor(), "an admitted run still says it is waiting"));
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0 (28hb-109): two runs that wait their turn each name their place and how many wait, and the second moves up when the first is admitted")
    void twoWaitingRunsNameTheirPlaceAndTheSecondMovesUp() throws Exception {
        Semaphore slots = new Semaphore(0);
        ForkedTestRunner.SessionSlots shared = new ForkedTestRunner.SessionSlots(slots);
        ForkedTestRunner.Waiting first = new ForkedTestRunner.Waiting(() -> OptionalLong.of(4000), 512, shared, 10_000, 10);
        ForkedTestRunner.Waiting second = new ForkedTestRunner.Waiting(() -> OptionalLong.of(4000), 512, shared, 10_000, 10);
        FutureTask<Optional<String>> firstAsked = new FutureTask<>(() -> first.forTheMachine(() -> false));
        FutureTask<Optional<String>> secondAsked = new FutureTask<>(() -> second.forTheMachine(() -> false));
        Thread firstRun = new Thread(firstAsked, "the-first-waiting-run");
        firstRun.setDaemon(true);
        firstRun.start();
        String firstSaid = said(first, "place 1 of 1");
        Thread secondRun = new Thread(secondAsked, "the-second-waiting-run");
        secondRun.setDaemon(true);
        secondRun.start();

        String secondWhileTwo = said(second, "place 2 of 2");
        String firstWhileTwo = said(first, "place 1 of 2");
        slots.release();
        Optional<String> firstStarted = firstAsked.get(5, TimeUnit.SECONDS);
        String secondAfter = said(second, "place 1 of 1");
        slots.release();
        Optional<String> secondStarted = secondAsked.get(5, TimeUnit.SECONDS);

        assertAll(
            () -> assertTrue(firstSaid != null && firstSaid.contains("place 1 of 1"), "a lone waiting run does not name its place: " + firstSaid),
            () -> assertTrue(firstWhileTwo != null && firstWhileTwo.contains("place 1 of 2"), "the first of two does not name its place: " + firstWhileTwo),
            () -> assertTrue(secondWhileTwo != null && secondWhileTwo.contains("place 2 of 2"), "the second of two does not name its place: " + secondWhileTwo),
            () -> assertEquals(Optional.empty(), firstStarted, "the first run was not admitted when a slot was freed"),
            () -> assertTrue(secondAfter != null && secondAfter.contains("place 1 of 1"), "the second did not move up when the first was admitted: " + secondAfter),
            () -> assertEquals(Optional.empty(), secondStarted, "the second run was not admitted when the next slot was freed"));
    }

    /** What the waiting run says once it says {@code expected}, or what it said last when it never did within three seconds. */
    private static String said(ForkedTestRunner.Waiting waiting, String expected) throws InterruptedException {
        String said = null;
        for (int look = 0; look < 300 && (said == null || !said.contains(expected)); look++) {
            Thread.sleep(10);
            said = waiting.waitingFor();
        }
        return said;
    }

    @Test
    @DisplayName("H28: a wait past its limit ends with the reason said, naming how long it waited, the memory figure and the floor, and takes no session slot")
    void aWaitPastItsLimitEndsWithASaidReason() throws Exception {
        Semaphore slots = new Semaphore(1);
        ForkedTestRunner.Waiting waiting = new ForkedTestRunner.Waiting(() -> OptionalLong.of(200), 512, new ForkedTestRunner.SessionSlots(slots),1_000, 10);
        long asked = System.nanoTime();

        Optional<String> notStarted = waiting.forTheMachine(() -> false);

        long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked);
        assertAll(
            () -> assertTrue(notStarted.isPresent(), "a run was started on a machine that never had the memory"),
            () -> assertTrue(notStarted.orElse("").contains("waited 1 seconds") && notStarted.orElse("").contains("200") && notStarted.orElse("").contains("512"),
                "the reason names neither the wait, the figure nor the floor: " + notStarted),
            () -> assertTrue(waitedMillis >= 900, "the run gave up after " + waitedMillis + " ms of a limit of 1000"),
            () -> assertEquals(1, slots.availablePermits(), "a run that was not started holds a session slot"));
    }

    @Test
    @DisplayName("H28: a run cancelled while it waits is not started, says so, and takes no session slot")
    void aRunCancelledWhileItWaitsIsNotStarted() throws Exception {
        AtomicInteger asks = new AtomicInteger();
        Semaphore slots = new Semaphore(1);
        ForkedTestRunner.Waiting waiting = new ForkedTestRunner.Waiting(() -> OptionalLong.of(200), 512, new ForkedTestRunner.SessionSlots(slots),60_000, 10);

        Optional<String> notStarted = waiting.forTheMachine(() -> asks.incrementAndGet() > 3);

        assertAll(
            () -> assertTrue(notStarted.orElse("").contains("cancelled"), "a cancelled wait does not say that it was cancelled: " + notStarted),
            () -> assertEquals(1, slots.availablePermits(), "a cancelled run holds a session slot"));
    }

    @Test
    @DisplayName("H28: through the runner, a run the machine never admits shows as queued with what it waits for, ends as not started with the reason, and the waiting call says it by its exception")
    void throughTheRunnerARunTheMachineNeverAdmitsIsQueuedAndThenNotStarted() throws Exception {
        Supplier<OptionalLong> real = ForkedTestRunner.memoryReading;
        ForkedTestRunner.memoryReading = () -> OptionalLong.of(200);
        try {
            ForkedTestRunner.Spec spec = new ForkedTestRunner.Spec();
            spec.timeoutSeconds = 1;
            TestSessionRegistry.Session session = new TestSessionRegistry().create();

            session.attach(new ForkedTestRunner().start(spec));
            String state = session.state();
            String said = null;
            for (int look = 0; look < 80 && said == null; look++) {
                Thread.sleep(10);
                said = session.waitingFor();
                state = session.state();
            }
            String whileWaiting = said;
            String stateWhileWaiting = state;
            ForkedTestRunner.Result ended = null;
            for (int look = 0; look < 500 && ended == null; look++) {
                Thread.sleep(10);
                ended = session.resultNow();
            }
            ForkedTestRunner.Result result = ended;
            ForkedTestRunner.SessionLimitException waitedInTheCall = assertThrows(ForkedTestRunner.SessionLimitException.class, () -> new ForkedTestRunner().run(spec));

            assertAll(
                () -> assertEquals("QUEUED", stateWhileWaiting, "a run that waits for the machine is not shown as queued"),
                () -> assertTrue(whileWaiting != null && whileWaiting.contains("200"), "a queued run does not say what it waits for: " + whileWaiting),
                () -> assertTrue(result != null && result.notStarted != null && result.notStarted.contains("waited 1 seconds") && result.notStarted.contains("200"),
                    "the session did not end as not started with the reason: " + (result == null ? "no result" : result.notStarted)),
                () -> assertEquals("FINISHED", session.state(), "a run that gave up waiting is still shown as queued or running"),
                () -> assertTrue(waitedInTheCall.getMessage().contains("was not started"), "the waiting call does not say the run was not started: " + waitedInTheCall.getMessage()));
        } finally {
            ForkedTestRunner.memoryReading = real;
        }
    }
}
