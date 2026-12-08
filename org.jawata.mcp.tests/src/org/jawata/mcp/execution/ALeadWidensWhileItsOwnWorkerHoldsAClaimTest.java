package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * 28hb-58 (M3): a lead's own worker holds files inside what the lead was given, so the worker never refuses the lead's claim. Widening a lead
 * while its worker runs succeeds, and each refusal that must stay has its control: a file a hire of another lead holds still refuses the lead
 * naming that holder, and the worker's own claim of a file its lead holds is admitted as before.
 */
class ALeadWidensWhileItsOwnWorkerHoldsAClaimTest {

    /** A hire registered on a thread of its own (the registry keys a hire by its thread), holding its claims until closed. */
    private static final class Held implements AutoCloseable {
        private final CountDownLatch registered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicReference<Optional<String>> refused = new AtomicReference<>();
        private final Thread thread;

        Held(String planId, String leadId, List<String> claims) throws InterruptedException {
            thread = new Thread(() -> {
                try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "m3 " + planId, "", leadId, Optional.empty())) {
                    HireRegistry.shared().planOpened(planId);
                    refused.set(hire.claim(claims));
                    registered.countDown();
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                }
            }, "m3-" + planId);
            thread.start();
            assertTrue(registered.await(10, TimeUnit.SECONDS), "the stand-in hire did not register");
        }

        @Override
        public void close() throws InterruptedException {
            release.countDown();
            thread.join(10_000);
        }
    }

    @Test
    void aLeadIsWidenedByAFreeFileWhileItsWorkerHoldsOneOfItsFiles() throws Exception {
        try (Held lead = new Held("m3-lead-a", "m3-pm-a", List.of("/m3/a/src/a"));
                Held worker = new Held("m3-worker-a", "m3-lead-a", List.of("/m3/a/src/a/Worker.java"))) {
            Optional<String> widened = HireRegistry.shared().widen("m3-pm-a", "m3-lead-a", List.of("/m3/a/src/b/Free.java"));
            Optional<String> afterwards = HireRegistry.shared().writeRefusal("m3-lead-a", List.of(Path.of("/m3/a/src/b/Free.java")));

            assertAll(
                () -> assertTrue(widened.isEmpty(), "the lead's widening onto a free file was refused by its own worker: " + widened),
                () -> assertTrue(afterwards.isEmpty(), "the widened file is not in the lead's claims: " + afterwards));
        }
    }

    @Test
    void aLeadIsWidenedByTheVeryFileItsWorkerHolds() throws Exception {
        try (Held lead = new Held("m3-lead-b", "m3-pm-b", List.of("/m3/b/src/a"));
                Held worker = new Held("m3-worker-b", "m3-lead-b", List.of("/m3/b/src/a/Worker.java"))) {
            Optional<String> widened = HireRegistry.shared().widen("m3-pm-b", "m3-lead-b", List.of("/m3/b/src/a/Worker.java"));

            assertTrue(widened.isEmpty(), "the lead's widening onto the file its own worker holds was refused: " + widened);
        }
    }

    @Test
    void aFileOfAHireOfAnotherLeadStillRefusesTheWideningNamingTheHolder() throws Exception {
        try (Held lead = new Held("m3-lead-c", "m3-pm-c", List.of("/m3/c/src/a"));
                Held worker = new Held("m3-worker-c", "m3-lead-c", List.of("/m3/c/src/a/Worker.java"));
                Held other = new Held("m3-other-c", "m3-other-lead-c", List.of("/m3/c/src/z/Other.java"))) {
            Optional<String> widened = HireRegistry.shared().widen("m3-pm-c", "m3-lead-c", List.of("/m3/c/src/z/Other.java"));

            assertTrue(widened.orElse("").contains("m3-other-c"),
                "CONTROL: a widening onto a file a hire of another lead holds was not refused naming the holder: " + widened);
        }
    }

    @Test
    void aWorkerStillClaimsAFileItsLeadHolds() throws Exception {
        try (Held lead = new Held("m3-lead-d", "m3-pm-d", List.of("/m3/d/src/a"));
                Held worker = new Held("m3-worker-d", "m3-lead-d", List.of("/m3/d/src/a/Worker.java"))) {
            assertTrue(worker.refused.get().isEmpty(), "CONTROL: the worker's claim of a file its lead holds was refused: " + worker.refused.get());
        }
    }
}
