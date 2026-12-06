package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes K21 / K21b: a lead is not told {@code stalled}, and is not stopped, while a hire below it at any depth is serving a call or waits
 * on a background command. Measured 2026-12-06: the engine stopped a test manager whose tester's full suite ran in the background, because the
 * tester's between-turns wait marks {@code waitingOn} and serves no call, and the lead's idle counted only the calls of the hires below it.
 *
 * <p>Each stand-in hire runs on a thread of its own, because a plan id is bound to every hire begun on the current thread. A hire's lead id is
 * the plan id of the hire above it. Idle time is real: a ceiling of one second and a wait of 1.3 seconds, as {@link HireQuietEventTest} does.</p>
 */
class HireRegistryQuietBelowTest {

    private final CountDownLatch release = new CountDownLatch(1);
    private final List<Thread> threads = new ArrayList<>();
    private final Map<String, AtomicBoolean> interruptedBySeat = new ConcurrentHashMap<>();

    @AfterEach
    void endTheHires() throws InterruptedException {
        release.countDown();
        for (Thread thread : threads) {
            thread.join(5_000);
        }
    }

    /** Begins one running hire of this seat on a thread of its own, under the hire whose plan id is the lead key, and waits until its plan is open. */
    private void hire(String seat, String leadKey, String plan) throws InterruptedException {
        AtomicBoolean interrupted = new AtomicBoolean();
        interruptedBySeat.put(seat, interrupted);
        CountDownLatch opened = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (HireRegistry.Registration ignored = HireRegistry.shared().begin(seat, "k21 " + plan, "", leadKey, Optional.empty())) {
                HireRegistry.shared().planOpened(plan);
                opened.countDown();
                try {
                    release.await();
                } catch (InterruptedException stopped) {
                    interrupted.set(true);
                }
            }
        }, "k21-" + plan);
        threads.add(thread);
        thread.start();
        assertTrue(opened.await(10, TimeUnit.SECONDS), plan + " did not open its plan");
    }

    /** A lead L, a hire H1 under it and a hire H2 under H1; the seats are {@code <tag>-lead}, {@code <tag>-h1} and {@code <tag>-h2}. */
    private void chainOf(String tag) throws InterruptedException {
        hire(tag + "-lead", "", "plan-" + tag + "-L");
        hire(tag + "-h1", "plan-" + tag + "-L", "plan-" + tag + "-H1");
        hire(tag + "-h2", "plan-" + tag + "-H1", "plan-" + tag + "-H2");
    }

    /** The seats this test class began that appear in an answer of the registry, as it names them: first name and seat. */
    private static Set<String> seatsOf(List<String> names) {
        Set<String> seats = new TreeSet<>();
        for (String name : names) {
            if (name.contains("k21")) {
                seats.add(name.substring(name.indexOf(" · ") + 3));
            }
        }
        return seats;
    }

    private Set<String> interruptedSeats() throws InterruptedException {
        Thread.sleep(300);
        Set<String> seats = new TreeSet<>();
        interruptedBySeat.forEach((seat, flag) -> {
            if (flag.get()) {
                seats.add(seat);
            }
        });
        return seats;
    }

    @Test
    @DisplayName("K21 (1): a hire two levels down waits on a background command: its leads are neither told stalled nor stopped")
    void aHireBelowThatWaitsOnABackgroundCommandKeepsItsLeadsAlive() throws Exception {
        chainOf("k21a");
        try (HireRegistry.Busy waiting = HireRegistry.shared().waitingOn("plan-k21a-H2", "background command job-k21a")) {
            Thread.sleep(1_300);
            List<String> told = HireRegistry.shared().noteQuiet(1);
            List<String> stopped = HireRegistry.shared().stopStalled(1);

            assertAll(
                () -> assertEquals(Set.of(), seatsOf(told), "a lead was told stalled while a hire below it waited on its background command"),
                () -> assertEquals(Set.of(), seatsOf(stopped), "a lead was stopped while a hire below it waited on its background command"),
                () -> assertEquals(Set.of(), interruptedSeats(), "a hire's thread was interrupted"));
        }
    }

    @Test
    @DisplayName("K21 (2): a hire two levels down is serving a call: its leads are neither told stalled nor stopped")
    void aHireBelowThatServesACallKeepsItsLeadsAlive() throws Exception {
        chainOf("k21b");
        try (HireRegistry.Busy serving = HireRegistry.shared().serving("plan-k21b-H2")) {
            Thread.sleep(1_300);
            List<String> told = HireRegistry.shared().noteQuiet(1);
            List<String> stopped = HireRegistry.shared().stopStalled(1);

            assertAll(
                () -> assertEquals(Set.of(), seatsOf(told), "a lead was told stalled while a hire below it served a call"),
                () -> assertEquals(Set.of(), seatsOf(stopped), "a lead was stopped while a hire below it served a call"),
                () -> assertEquals(Set.of(), interruptedSeats(), "a hire's thread was interrupted"));
        }
    }

    @Test
    @DisplayName("K21 (3) control: the same chain with nobody waiting or serving and all idle past the ceiling is stopped, every hire of it")
    void aWholeQuietChainIsStopped() throws Exception {
        chainOf("k21c");
        Thread.sleep(1_300);

        List<String> stopped = HireRegistry.shared().stopStalled(1);

        assertEquals(Set.of("k21c-lead", "k21c-h1", "k21c-h2"), seatsOf(stopped), "a quiet chain is stopped as before: " + stopped);
    }

    @Test
    @DisplayName("K21 (4) control: a lead with no hire below it, idle past the ceiling, is stopped")
    void aQuietLeadWithNothingBelowIsStopped() throws Exception {
        hire("k21d-lead", "", "plan-k21d-L");
        Thread.sleep(1_300);

        List<String> stopped = HireRegistry.shared().stopStalled(1);

        assertEquals(Set.of("k21d-lead"), seatsOf(stopped), "a quiet hire with nothing below it is stopped as before: " + stopped);
    }
}
