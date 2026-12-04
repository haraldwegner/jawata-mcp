package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h z191: a read of the store is bounded. One limit, in one place, and an error that says it
 * ran out, never an empty result that reads as "nothing found".
 */
class StoreReadLimitTest {

    @Test
    @DisplayName("28h z191: a read that answers returns its value")
    void aReadThatAnswersReturnsItsValue() {
        assertEquals("answer", StoreReadLimit.run(() -> "answer", 2));
    }

    @Test
    @DisplayName("28h z191: a read that never answers throws the store-not-answering error after the limit")
    void aReadThatNeverAnswersThrowsAfterTheLimit() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        try {
            long started = System.nanoTime();
            StoreNotAnsweringException e = assertThrows(StoreNotAnsweringException.class,
                () -> StoreReadLimit.run(() -> {
                    never.await();
                    return "late";
                }, 2));
            long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertEquals("the store did not answer within 2 seconds", e.getMessage());
            assertTrue(millis >= 1_500 && millis <= 8_000,
                "the wait is about the limit, was " + millis + "ms");
        } finally {
            never.countDown();
        }
    }

    @Test
    @DisplayName("28h z191: a RuntimeException the read throws is rethrown as the same instance")
    void aRuntimeExceptionIsRethrownUnchanged() {
        IllegalArgumentException boom = new IllegalArgumentException("boom");
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
            () -> StoreReadLimit.run(() -> {
                throw boom;
            }, 2));
        assertSame(boom, thrown);
    }

    @Test
    @DisplayName("28h z191: a checked exception the read throws is wrapped in IllegalStateException")
    void aCheckedExceptionIsWrapped() {
        java.io.IOException checked = new java.io.IOException("disk");
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
            () -> StoreReadLimit.run(() -> {
                throw checked;
            }, 2));
        assertSame(checked, thrown.getCause());
    }

    @Test
    @DisplayName("28h z191: with all eight pool threads held by stuck reads a ninth read is refused at once")
    void aNinthReadIsRefusedAtOnce() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch holding = new CountDownLatch(8);
        List<Thread> holders = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                Thread holder = new Thread(() -> {
                    // an earlier test's thread may still be leaving the pool: try again until in
                    long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    while (System.nanoTime() < giveUp) {
                        try {
                            StoreReadLimit.run(() -> {
                                holding.countDown();
                                release.await();
                                return null;
                            }, 60);
                            return;
                        } catch (StoreNotAnsweringException refused) {
                            sleepQuietly(50);
                        }
                    }
                }, "holder-" + i);
                holder.setDaemon(true);
                holders.add(holder);
                holder.start();
            }
            assertTrue(holding.await(15, TimeUnit.SECONDS), "eight reads are inside the pool");

            long started = System.nanoTime();
            StoreNotAnsweringException e = assertThrows(StoreNotAnsweringException.class,
                () -> StoreReadLimit.run(() -> "ninth", 30));
            long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertTrue(millis < 1_000, "refused at once, was " + millis + "ms");
            assertEquals("the store did not answer within 30 seconds", e.getMessage());
        } finally {
            release.countDown();
            for (Thread holder : holders) {
                holder.join(5_000);
            }
        }
    }

    @Test
    @DisplayName("28h z191: a read started from inside a read runs on the same thread")
    void aReadInsideAReadRunsOnTheSameThread() {
        Thread test = Thread.currentThread();
        AtomicReference<Thread> outer = new AtomicReference<>();
        AtomicReference<Thread> inner = new AtomicReference<>();
        StoreReadLimit.run(() -> {
            outer.set(Thread.currentThread());
            return StoreReadLimit.run(() -> {
                inner.set(Thread.currentThread());
                return "inner";
            }, 2);
        }, 2);
        assertTrue(outer.get() != test, "the outer read ran on the pool, not on the caller");
        assertSame(outer.get(), inner.get());
    }

    @Test
    @DisplayName("28h z191: the limit is 10 seconds and the error names whole seconds or milliseconds")
    void theLimitAndItsWording() {
        assertEquals(10, StoreReadLimit.SECONDS);
        assertEquals("the store did not answer within 10 seconds", StoreReadLimit.notAnswering(10_000));
        assertEquals("the store did not answer within 200ms", StoreReadLimit.notAnswering(200));
    }

    @Test
    @DisplayName("28h z191: the retrieval budget is the one constant, in milliseconds")
    void theRetrievalBudgetIsTheOneConstant() {
        assertEquals(StoreReadLimit.SECONDS * 1000, ExperienceRetrieval.RETRIEVAL_BUDGET_MILLIS);
    }

    @Test
    @DisplayName("28h z191: a read nested in a read returns its value from both calls, and throws its exception unchanged or wrapped")
    void aNestedReadReturnsItsValueAndItsException() {
        AtomicReference<String> innerResult = new AtomicReference<>();
        String outerResult = StoreReadLimit.run(() -> {
            String value = StoreReadLimit.run(() -> "inner", 2);
            innerResult.set(value);
            return value;
        }, 2);
        assertEquals("inner", innerResult.get(), "the inner read returns its value");
        assertEquals("inner", outerResult, "the outer read returns the inner value");

        RuntimeException boom = new IllegalArgumentException("boom");
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
            () -> StoreReadLimit.run(() -> StoreReadLimit.run(() -> {
                throw boom;
            }, 2), 2));
        assertSame(boom, thrown, "a nested RuntimeException is rethrown as the same instance");

        java.io.IOException checked = new java.io.IOException("disk");
        IllegalStateException wrapped = assertThrows(IllegalStateException.class,
            () -> StoreReadLimit.run(() -> StoreReadLimit.run(() -> {
                throw checked;
            }, 2), 2));
        assertSame(checked, wrapped.getCause(), "a nested checked exception is wrapped in IllegalStateException");
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
