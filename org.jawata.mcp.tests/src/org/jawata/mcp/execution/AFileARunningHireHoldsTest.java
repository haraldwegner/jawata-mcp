package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28hb-85 (K28): with autocontinue off main changes code itself, and a hire started before the switch may still be running. What that hire
 * holds is not main's to change until it has reported: the registry lists what running hires hold, says why a principal's write into it is
 * refused, naming the holder, and tells whoever watches when the list changes.
 */
class AFileARunningHireHoldsTest {

    @Test
    @DisplayName("what a running hire holds is listed with its holder and refused to a principal's write; a file beside it is not; when the hire ends it is free, and the watcher heard both changes")
    void aHeldFileIsListedRefusedAndFreedWhenItsHireEnds() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        AtomicInteger changes = new AtomicInteger();
        Runnable unwatch = hires.watchClaims(changes::incrementAndGet);
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread hire = new Thread(() -> {
            try (HireRegistry.Registration running = hires.begin("developer", "k28 the held file", "", "k28-lead", Optional.empty())) {
                hires.planOpened("plan-k28-holder");
                running.claim(List.of("/ws/k28/src/held"));
                registered.countDown();
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        }, "k28-holder");
        hire.start();
        try {
            assertTrue(registered.await(10, TimeUnit.SECONDS), "the stand-in hire did not register");

            List<HireRegistry.Held> whileItRuns = hires.heldByRunningHires().stream().filter(held -> held.holder().contains("plan-k28-holder")).toList();
            Optional<String> inside = hires.heldRefusal(List.of(Path.of("/ws/k28/src/held/Theirs.java")));
            Optional<String> beside = hires.heldRefusal(List.of(Path.of("/ws/k28/src/free/Mine.java")));
            int heardWhileItRuns = changes.get();
            release.countDown();
            hire.join(10_000);
            Optional<String> afterwards = hires.heldRefusal(List.of(Path.of("/ws/k28/src/held/Theirs.java")));

            assertAll(
                () -> assertEquals(1, whileItRuns.size(), "what the running hire holds is not listed: " + hires.heldByRunningHires()),
                () -> assertTrue(whileItRuns.get(0).path().endsWith("/ws/k28/src/held"), "the held path: " + whileItRuns),
                () -> assertTrue(inside.orElse("").contains("plan-k28-holder") && inside.orElse("").contains("still running"),
                    "a write into what a running hire holds is not refused naming the holder: " + inside),
                () -> assertTrue(beside.isEmpty(), "CONTROL: a file no hire holds was refused: " + beside),
                () -> assertTrue(afterwards.isEmpty(), "the file is still refused after its hire ended: " + afterwards),
                () -> assertTrue(heardWhileItRuns >= 1, "the watcher did not hear the claim"),
                () -> assertTrue(changes.get() > heardWhileItRuns, "the watcher did not hear that the hire gave the claim up"),
                () -> assertFalse(hires.heldByRunningHires().stream().anyMatch(held -> held.holder().contains("plan-k28-holder")),
                    "the ended hire is still listed as a holder"));
        } finally {
            release.countDown();
            hire.join(10_000);
            unwatch.run();
        }
    }
}
