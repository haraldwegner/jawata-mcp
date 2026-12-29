package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.CompletionModelSlot;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** W4b A1a instruction 3: a chat opening loads the completion model on a background thread; readers of the slot wait for it. */
class CompletionModelSlotBackgroundTest {

    /** A stand-in language model over four words that counts how often it was fed. */
    private static final class FedSource implements LogitSource {
        private static final String[] WORDS = {"the", "actually", "this", "and"};
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public long[] encode(String text) {
            return new long[] {0L};
        }

        @Override
        public long newlineId() {
            return 1L;
        }

        @Override
        public int vocabularySize() {
            return WORDS.length;
        }

        @Override
        public String word(int id) {
            return WORDS[id];
        }

        @Override
        public float[] feed(long[] ids, int start) {
            calls.incrementAndGet();
            return new float[] {0.4f, 0.3f, 0.2f, 0.1f};
        }

        @Override
        public long forwardCalls() {
            return calls.get();
        }
    }

    private final ExecutorService callers = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "slot-test-caller");
        t.setDaemon(true);
        return t;
    });
    private final CountDownLatch loaderStarted = new CountDownLatch(1);
    private final CountDownLatch loaderRelease = new CountDownLatch(1);
    private final AtomicInteger loaderCalls = new AtomicInteger();
    private final AtomicReference<String> loaderThread = new AtomicReference<>();

    @AfterEach
    void letEverythingGo() {
        loaderRelease.countDown();
        callers.shutdownNow();
    }

    /** A loader that announces itself, holds until the test releases it, then answers the given object. */
    private java.util.function.Supplier<AutoCloseable> heldLoader(AutoCloseable loaded) {
        return () -> {
            loaderCalls.incrementAndGet();
            loaderThread.set(Thread.currentThread().getName());
            loaderStarted.countDown();
            try {
                loaderRelease.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return loaded;
        };
    }

    /** Whether the call finished within two seconds; a call still running is left running. */
    private static boolean returnsWithinTwoSeconds(Future<?> call) throws Exception {
        try {
            call.get(2, TimeUnit.SECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        }
    }

    /** A chat opening returns while the loader is held; the model comes from current() only after the load and the warm-up. */
    @Test
    void chatOpenedReturnsWhileLoadingAndCurrentWaitsForTheWarmedModel() throws Exception {
        FedSource source = new FedSource();
        CompletionModel model = new CompletionModel(new ModelWords(source));
        CompletionModelSlot slot = new CompletionModelSlot();
        slot.install(heldLoader(model));

        Future<?> opening = callers.submit(slot::chatOpened);
        assertTrue(returnsWithinTwoSeconds(opening), "chatOpened must return while the loader is still held");
        assertTrue(loaderStarted.await(5, TimeUnit.SECONDS), "the loader must have been started");
        assertEquals(0, source.calls.get());

        Future<AutoCloseable> reading = callers.submit(slot::current);
        Thread.sleep(300);
        assertFalse(reading.isDone(), "current() must wait while the load is held");

        loaderRelease.countDown();

        assertSame(model, reading.get(5, TimeUnit.SECONDS));
        assertEquals(1, source.calls.get(), "the warm-up must have run before current() answered");
        assertEquals("jawata-completion-load", loaderThread.get());
    }

    /** A second chat opening during a held load starts no second load. */
    @Test
    void aSecondChatOpenedDuringTheLoadStartsNoSecondLoad() throws Exception {
        CompletionModel model = new CompletionModel(new ModelWords(new FedSource()));
        CompletionModelSlot slot = new CompletionModelSlot();
        slot.install(heldLoader(model));
        callers.submit(slot::chatOpened);
        assertTrue(loaderStarted.await(5, TimeUnit.SECONDS));

        Future<?> second = callers.submit(slot::chatOpened);
        assertTrue(returnsWithinTwoSeconds(second), "the second chatOpened must return at once");
        loaderRelease.countDown();

        assertEquals(1, slot.loads());
        assertEquals(1, loaderCalls.get());
    }

    /** A loader that throws leaves the slot empty and usable: current() is null and a later chat opening loads. */
    @Test
    void aLoaderThatThrowsLeavesTheSlotEmptyAndUsable() {
        CompletionModelSlot slot = new CompletionModelSlot();
        slot.install(() -> {
            throw new IllegalStateException("stand-in loader refuses");
        });

        slot.chatOpened();

        assertNull(slot.current());
        assertFalse(slot.isLoaded());
        assertEquals(0, slot.loads());

        CompletionModel model = new CompletionModel(new ModelWords(new FedSource()));
        slot.install(() -> model);
        slot.chatOpened();

        assertSame(model, slot.current());
        assertEquals(1, slot.loads());
    }

    /** A chat closing during a held load waits for the load, then closes the loaded object and empties the slot. */
    @Test
    void chatClosedDuringTheLoadWaitsThenClosesTheLoadedModel() throws Exception {
        AtomicBoolean closed = new AtomicBoolean();
        AutoCloseable loaded = () -> closed.set(true);
        CompletionModelSlot slot = new CompletionModelSlot();
        slot.install(heldLoader(loaded));
        Future<?> opening = callers.submit(slot::chatOpened);
        assertTrue(returnsWithinTwoSeconds(opening), "chatOpened must return while the loader is still held");
        assertTrue(loaderStarted.await(5, TimeUnit.SECONDS));

        Future<?> closing = callers.submit(slot::chatClosed);
        Thread.sleep(300);
        assertFalse(closing.isDone(), "chatClosed must wait while the load is held");
        assertFalse(closed.get());

        loaderRelease.countDown();
        closing.get(5, TimeUnit.SECONDS);

        assertTrue(closed.get(), "the loaded object must have been closed");
        assertNull(slot.current());
    }
}
