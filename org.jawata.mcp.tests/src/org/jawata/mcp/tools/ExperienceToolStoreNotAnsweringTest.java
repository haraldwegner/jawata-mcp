package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.models.ErrorInfo;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.SourceUnits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h z191 part 3, the caller: a read of the store that does not answer within the limit throws
 * {@code StoreReadLimit.StoreNotAnsweringException}. The experience tool must answer that as an
 * error that says nothing was established, never let it escape, and never answer an empty list or
 * a zero count in its place.
 */
class ExperienceToolStoreNotAnsweringTest {

    private H2ExperienceStore store;

    @BeforeEach
    void setUp() throws Exception {
        store = H2ExperienceStore.openMemory();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
    }

    /** A loaded workspace that holds no source file: describe next reaches the store at once. */
    private static final class NoFiles implements SourceUnits {
        @Override
        public List<Path> files() {
            return List.of();
        }

        @Override
        public Optional<SourceFacts> facts(Path file) {
            return Optional.empty();
        }

        @Override
        public Optional<List<MemberAt>> methods(Path file, boolean withLines) {
            return Optional.empty();
        }
    }

    @Test
    @DisplayName("28h z191 part 3: describe next on a store that does not answer within 10 seconds answers an error that says the store was not consulted, not an empty queue")
    void describeNextOnAStuckStoreAnswersAnErrorNotAnAbsence() throws Exception {
        ExperienceTool tool = new ExperienceTool(NoFiles::new, store);
        var args = new ObjectMapper().createObjectNode().put("kind", "describe").put("action", "next");
        // One call on the healthy store first, so the class loading of a cold JVM is not spent inside
        // the 14 seconds the stalled call is given.
        assertTrue(tool.execute(args).isSuccess(), "on a healthy store the queue is answered");
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            synchronized (store) {
                holding.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "store-monitor-holder");
        holder.setDaemon(true);
        holder.start();
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the store's monitor is held");
            FutureTask<ToolResponse> call = new FutureTask<>(() -> tool.execute(args));
            Thread caller = new Thread(call, "experience-tool-caller");
            caller.setDaemon(true);
            caller.start();

            ToolResponse response;
            try {
                response = call.get(14, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                throw new AssertionError("the tool let the store's failure escape instead of answering it: "
                    + e.getCause(), e.getCause());
            } catch (TimeoutException e) {
                fail("the tool was still waiting after 14 seconds: nothing bounds the read; the caller is at "
                    + java.util.Arrays.toString(caller.getStackTrace()));
                return;
            }

            assertFalse(response.isSuccess(), "a store that did not answer is not a success");
            assertNull(response.getData(), "no data stands for the unanswered read");
            ErrorInfo error = response.getError();
            assertNotNull(error, "an error is answered");
            assertEquals("STORE_NOT_ANSWERING", error.getCode());
            assertTrue(error.getMessage().contains("this is not an absence"),
                () -> "the message says it is not an absence: " + error.getMessage());
            assertTrue(error.getMessage().contains("the store did not answer within 10 seconds"),
                () -> "the message says how long the store was given: " + error.getMessage());
            assertNotNull(error.getHint(), "the hint says what to do");
            assertFalse(error.getHint().isBlank(), "the hint says what to do");

            caller.join(5_000);
            assertFalse(caller.isAlive(), "the calling thread finished");
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }
}
