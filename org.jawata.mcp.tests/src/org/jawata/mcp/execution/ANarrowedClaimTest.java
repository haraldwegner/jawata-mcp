package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * 28hb-234 (F1): a lead narrows the claims of a hire under it to the paths given, the other way round from widening. What it drops is freed for
 * other hires; it is refused while a hire under that hire holds a dropped path, when the caller is not above the hire, and when a given path
 * is not inside what the hire holds now, and a refusal changes nothing.
 */
class ANarrowedClaimTest {

    /** A hire registered on a thread of its own (the registry keys a hire by its thread), holding its claims until closed. */
    private static final class Held implements AutoCloseable {
        private final CountDownLatch registered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicReference<Optional<String>> refused = new AtomicReference<>();
        private final Thread thread;

        Held(String planId, String leadId, List<String> claims) throws InterruptedException {
            thread = new Thread(() -> {
                try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "f1 " + planId, "", leadId, Optional.empty())) {
                    HireRegistry.shared().planOpened(planId);
                    refused.set(hire.claim(claims));
                    registered.countDown();
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                }
            }, "f1-" + planId);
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
    void aHireNarrowedToOneOfItsFilesFreesTheOtherForAnotherHire() throws Exception {
        try (Held hire = new Held("f1-hire-a", "f1-pm-a", List.of("/f1/a/src/A.java", "/f1/a/src/B.java"))) {
            Optional<String> narrowed = HireRegistry.shared().narrow("f1-pm-a", "f1-hire-a", List.of("/f1/a/src/A.java"));
            try (Held takesB = new Held("f1-takes-b-a", "f1-other-pm-a", List.of("/f1/a/src/B.java"));
                    Held takesA = new Held("f1-takes-a-a", "f1-other-pm-a", List.of("/f1/a/src/A.java"))) {
                assertAll(
                    () -> assertTrue(narrowed.isEmpty(), "the narrowing was refused: " + narrowed),
                    () -> assertTrue(takesB.refused.get().isEmpty(), "the freed file was still refused to another hire: " + takesB.refused.get()),
                    () -> assertTrue(takesA.refused.get().orElse("").contains("f1-hire-a"),
                        "CONTROL: the kept file was not refused naming the hire: " + takesA.refused.get()));
            }
        }
    }

    @Test
    void aHireUnderTheHireThatHoldsADroppedFileRefusesTheNarrowingNamingItAndChangesNothing() throws Exception {
        try (Held hire = new Held("f1-hire-b", "f1-pm-b", List.of("/f1/b/src/A.java", "/f1/b/src/B.java"));
                Held under = new Held("f1-under-b", "f1-hire-b", List.of("/f1/b/src/B.java"))) {
            Optional<String> narrowed = HireRegistry.shared().narrow("f1-pm-b", "f1-hire-b", List.of("/f1/b/src/A.java"));
            try (Held takesB = new Held("f1-takes-b-b", "f1-other-pm-b", List.of("/f1/b/src/B.java"))) {
                assertAll(
                    () -> assertTrue(narrowed.orElse("").contains("f1-under-b"), "the refusal does not name the holder: " + narrowed),
                    () -> assertEquals(Set.of("/f1/b/src/A.java", "/f1/b/src/B.java"), HireRegistry.shared().claimsOf("f1-hire-b"),
                        "the claims changed on a refusal"),
                    () -> assertTrue(takesB.refused.get().isPresent(), "the file was freed although the narrowing was refused"));
            }
        }
    }

    @Test
    void aCallerThatIsNotAboveTheHireIsRefusedAsWidenRefusesItAndChangesNothing() throws Exception {
        try (Held hire = new Held("f1-hire-c", "f1-pm-c", List.of("/f1/c/src/A.java", "/f1/c/src/B.java"))) {
            Optional<String> narrowed = HireRegistry.shared().narrow("f1-stranger-c", "f1-hire-c", List.of("/f1/c/src/A.java"));
            Optional<String> widened = HireRegistry.shared().widen("f1-stranger-c", "f1-hire-c", List.of("/f1/c/src/C.java"));

            assertAll(
                () -> assertTrue(narrowed.isPresent(), "a caller that is not above the hire narrowed its claims"),
                () -> assertEquals(widened, narrowed, "the refusal is not the one widen gives"),
                () -> assertEquals(Set.of("/f1/c/src/A.java", "/f1/c/src/B.java"), HireRegistry.shared().claimsOf("f1-hire-c"),
                    "the claims changed on a refusal"));
        }
    }

    @Test
    void aGivenPathOutsideTheCurrentClaimsIsRefusedSayingNarrowOnlyShrinksAndChangesNothing() throws Exception {
        try (Held hire = new Held("f1-hire-d", "f1-pm-d", List.of("/f1/d/src/A.java", "/f1/d/src/B.java"))) {
            Optional<String> narrowed = HireRegistry.shared().narrow("f1-pm-d", "f1-hire-d", List.of("/f1/d/src/A.java", "/f1/d/src/Z.java"));

            assertAll(
                () -> assertTrue(narrowed.orElse("").contains("/f1/d/src/Z.java"), "the refusal does not name the path: " + narrowed),
                () -> assertTrue(narrowed.orElse("").contains("only shrinks") && narrowed.orElse("").contains("widen"),
                    "the refusal does not say narrow only shrinks and to use widen: " + narrowed),
                () -> assertEquals(Set.of("/f1/d/src/A.java", "/f1/d/src/B.java"), HireRegistry.shared().claimsOf("f1-hire-d"),
                    "the claims changed on a refusal"));
        }
    }

    @Test
    void aFolderThatCoversAHeldFileKeepsTheFile() throws Exception {
        try (Held hire = new Held("f1-hire-e", "f1-pm-e", List.of("/f1/e/src", "/f1/e/src/Kept.java"))) {
            Optional<String> narrowed = HireRegistry.shared().narrow("f1-pm-e", "f1-hire-e", List.of("/f1/e/src"));
            Optional<String> writing = HireRegistry.shared().writeRefusal("f1-hire-e", List.of(Path.of("/f1/e/src/Kept.java")));

            assertAll(
                () -> assertTrue(narrowed.isEmpty(), "narrowing to the folder over the file was refused: " + narrowed),
                () -> assertTrue(writing.isEmpty(), "the file the folder covers was dropped: " + writing),
                () -> assertTrue(HireRegistry.shared().claimsOf("f1-hire-e").contains("/f1/e/src"), "the folder is not held"));
        }
    }
}
