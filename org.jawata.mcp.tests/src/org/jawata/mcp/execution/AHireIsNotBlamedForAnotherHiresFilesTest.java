package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28hb-191 (M2): the test-first check of a hired developer names a changed file as unseen only when that file lies inside the hire's own
 * claims. A shell call makes the check unable to read the worker's writes, so every changed file of the folder was blamed on the worker,
 * including the files another running hire changed in the same folder.
 */
class AHireIsNotBlamedForAnotherHiresFilesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A hire registered on a thread of its own (the registry keys a hire by its thread), holding its claims until closed. */
    private static final class Held implements AutoCloseable {
        private final CountDownLatch registered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final Thread thread;

        Held(String planId, String leadId, List<String> claims) throws InterruptedException {
            thread = new Thread(() -> {
                try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "m2 " + planId, "", leadId, Optional.empty())) {
                    HireRegistry.shared().planOpened(planId);
                    hire.claim(claims);
                    registered.countDown();
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                }
            }, "m2-" + planId);
            thread.start();
            assertTrue(registered.await(10, TimeUnit.SECONDS), "the stand-in hire did not register");
        }

        @Override
        public void close() throws InterruptedException {
            release.countDown();
            thread.join(10_000);
        }
    }

    /** The worker made one shell call and nothing else, so its own editor names no file. */
    private static List<ToolCall> oneShellCall() throws Exception {
        return List.of(new ToolCall("Bash", JSON.readTree("{\"command\":\"echo ran\"}")));
    }

    /** The census of the folder: one file inside the claim, one outside it. */
    private static Optional<List<String>> census() {
        return Optional.of(List.of("src/a/Mine.java", "src/b/Theirs.java"));
    }

    private static final Function<String, Optional<Boolean>> SAYS_NOTHING = name -> Optional.empty();

    @Test
    void withTheClaimHeldOnlyTheFileInsideItIsNamed() throws Exception {
        try (Held hire = new Held("plan-m2-a", "lead-m2-a", List.of("/ws/app/src/a"))) {
            List<String> named = HiredRun.unseenWritesOf("plan-m2-a", oneShellCall(), census(), Path.of("/ws/app"), SAYS_NOTHING, SAYS_NOTHING);
            assertAll(
                () -> assertTrue(named.stream().anyMatch(s -> s.startsWith("src/a/Mine.java")),
                    "the file inside the hire's claim was not named: " + named),
                () -> assertTrue(named.stream().noneMatch(s -> s.startsWith("src/b/Theirs.java")),
                    "a file another hire wrote, outside this hire's claim, was blamed on this hire: " + named));
        }
    }

    @Test
    void aPlanIdThatIsNoRunningHireNamesBothFiles() throws Exception {
        List<String> named = HiredRun.unseenWritesOf("plan-m2-none", oneShellCall(), census(), Path.of("/ws/app"), SAYS_NOTHING, SAYS_NOTHING);
        assertAll(
            () -> assertTrue(named.stream().anyMatch(s -> s.startsWith("src/a/Mine.java")), "CONTROL: the first file was not named: " + named),
            () -> assertTrue(named.stream().anyMatch(s -> s.startsWith("src/b/Theirs.java")), "CONTROL: the second file was not named: " + named));
    }

    @Test
    void aHireThatClaimedNoFileNamesBothFiles() throws Exception {
        try (Held hire = new Held("plan-m2-c", "lead-m2-c", List.of())) {
            List<String> named = HiredRun.unseenWritesOf("plan-m2-c", oneShellCall(), census(), Path.of("/ws/app"), SAYS_NOTHING, SAYS_NOTHING);
            assertAll(
                () -> assertTrue(named.stream().anyMatch(s -> s.startsWith("src/a/Mine.java")), "CONTROL: the first file was not named: " + named),
                () -> assertTrue(named.stream().anyMatch(s -> s.startsWith("src/b/Theirs.java")), "CONTROL: the second file was not named: " + named));
        }
    }

    @Test
    void withNoCensusNothingIsNamed() throws Exception {
        List<String> named = HiredRun.unseenWritesOf("plan-m2-none", oneShellCall(), Optional.empty(), Path.of("/ws/app"), SAYS_NOTHING, SAYS_NOTHING);
        assertTrue(named.isEmpty(), "CONTROL: with no census something was named: " + named);
    }
}
