package org.jawata.mcp.knowledge;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 28h z191: the one limit on a read of the store, and the one place it is applied.
 *
 * <p>A store that stops answering must not hang the engine. A read can wait on the database, or on
 * the store's monitor held by a writer that itself waits on the database, and neither has a
 * deadline of its own. {@link #run(Callable)} gives the read one: the caller is released after
 * {@link #SECONDS} with {@link StoreNotAnsweringException}, an error that says the store did not
 * answer, never an empty result that would read as "nothing found".</p>
 *
 * <p>The read is NEVER cancelled with an interrupt. The reader may be inside the database's file
 * channel, and a Java file channel closes for good when its thread is interrupted: the database
 * then closes for every resident. The deadline releases the CALLER; the abandoned read finishes
 * on its own thread and its late answer is discarded.</p>
 *
 * <p>The reads run on a small bounded daemon pool. When all of its threads are held by reads
 * that have not returned, a new read is refused at once with the same error: waiting for a free
 * thread would be the hang this class exists to end.</p>
 */
public final class StoreReadLimit {

    /** The limit, in seconds, on every read of the store: the one constant. */
    public static final long SECONDS = 10;

    /** The pool bound. */
    private static final int MAX_CONCURRENT_READS = 8;

    /** A thread of this class's own pool, so a read started from inside a read can be told. */
    private static final class ReadThread extends Thread {
        ReadThread(Runnable task) {
            super(task, "jawata-store-read");
            setDaemon(true);
        }
    }

    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(0, MAX_CONCURRENT_READS,
        30L, TimeUnit.SECONDS, new SynchronousQueue<>(), ReadThread::new);

    /** Thrown when a read of the store does not answer within the limit, or cannot be started. */
    public static class StoreNotAnsweringException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public StoreNotAnsweringException(String message) {
            super(message);
        }
    }

    private StoreReadLimit() {
    }

    /**
     * The words for a read that ran out: whole seconds when {@code millis} is a whole number of
     * seconds, else milliseconds.
     */
    public static String notAnswering(long millis) {
        return millis % 1000 == 0
            ? "the store did not answer within " + (millis / 1000) + " seconds"
            : "the store did not answer within " + millis + "ms";
    }

    /** Runs {@code read} with the limit of {@link #SECONDS}. */
    public static <T> T run(Callable<T> read) {
        return run(read, SECONDS);
    }

    /**
     * Runs {@code read} on the pool and waits at most {@code seconds} for it.
     *
     * @throws StoreNotAnsweringException on the deadline, or when every pool thread is held
     * @throws RuntimeException the read's own, unchanged; a checked exception arrives wrapped in
     *     an {@link IllegalStateException}
     */
    static <T> T run(Callable<T> read, long seconds) {
        if (Thread.currentThread() instanceof ReadThread) {
            // a read nested in a read costs no second thread, and cannot wait on its own pool
            try {
                return read.call();
            } catch (Exception e) {
                throw asRuntime(e);
            }
        }
        Future<T> task;
        try {
            task = POOL.submit(read);
        } catch (RejectedExecutionException e) {
            throw new StoreNotAnsweringException(notAnswering(seconds * 1000));
        }
        try {
            return task.get(seconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            // NEVER cancel(true): see the class comment.
            task.cancel(false);
            throw new StoreNotAnsweringException(notAnswering(seconds * 1000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the store", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error err) {
                throw err;
            }
            throw asRuntime(cause == null ? e : cause);
        }
    }

    private static RuntimeException asRuntime(Throwable failure) {
        if (failure instanceof RuntimeException re) {
            return re;
        }
        return new IllegalStateException(failure);
    }
}
