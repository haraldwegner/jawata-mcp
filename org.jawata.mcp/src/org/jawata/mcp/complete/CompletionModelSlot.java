package org.jawata.mcp.complete;

import java.util.function.Supplier;

/**
 * Lifecycle slot for the completion model: loaded only while a chat is open. Installing a loader loads nothing; a chat opening
 * loads once; a chat closing closes what is loaded and empties the slot, so the next opening loads again.
 */
public final class CompletionModelSlot {

	private Supplier<AutoCloseable> loader;
	private AutoCloseable loaded;
	private int loads;
	/** The thread of the load in flight, or null; set and cleared under the monitor. */
	private Thread loading;
	private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CompletionModelSlot.class);

	public CompletionModelSlot() {
	}

	/** Installs the loader; loads nothing. */
	public synchronized void install(Supplier<AutoCloseable> loader) {
		this.loader = loader;
	}

	/**
	 * A chat opened: starts the load on one daemon thread named {@code jawata-completion-load} and returns at once. The
	 * thread runs the loader once, warms a loaded completion model with one empty request (a failing warm-up is logged and
	 * the model stays loaded), then marks the slot loaded and wakes the waiters. Nothing starts when no loader is installed,
	 * a model is loaded, or a load is already in flight. A loader that throws a RuntimeException is logged and leaves the
	 * slot not loaded, so a later opening can try again.
	 */
	public synchronized void chatOpened() {
		if (loader == null || loaded != null || loading != null) {
			return;
		}
		Supplier<AutoCloseable> mine = loader;
		Thread thread = new Thread(() -> load(mine), "jawata-completion-load");
		thread.setDaemon(true);
		loading = thread;
		thread.start();
	}

	/** The body of the load thread: runs the loader and the warm-up outside the monitor, then publishes the result under it. */
	private void load(Supplier<AutoCloseable> source) {
		AutoCloseable made = null;
		boolean ran = false;
		try {
			made = source.get();
			ran = true;
			if (made instanceof org.jawata.mcp.complete.CompletionModel) {
				warm((org.jawata.mcp.complete.CompletionModel) made);
			}
		} catch (RuntimeException e) {
			LOG.warn("completion model load failed", e);
		} finally {
			synchronized (this) {
				if (ran) {
					loaded = made;
					loads++;
				}
				loading = null;
				notifyAll();
			}
		}
	}

	/** Waits, inside a synchronized method, until no load is in flight; an interrupt ends the wait and keeps the flag. */
	private void awaitLoad() {
		while (loading != null) {
			try {
				wait();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	/** Asks the model for candidates of the empty text and empty prefix once; a failure is logged, never thrown. */
	private static void warm(org.jawata.mcp.complete.CompletionModel model) {
		try {
			model.words().candidates("", "", 1);
		} catch (RuntimeException e) {
			LOG.warn("completion model warm-up failed", e);
		}
	}

	/**
	 * A chat closed: waits for a load in flight, then closes what is loaded, swallowing a failing close, and leaves the
	 * slot empty. The completion door also calls it when a request carries {@code useModel} false, to release the model's memory.
	 */
	public synchronized void chatClosed() {
		awaitLoad();
		AutoCloseable held = loaded;
		loaded = null;
		if (held == null) {
			return;
		}
		try {
			held.close();
		} catch (Exception e) {
			// a model that fails to close is dropped all the same
		}
	}

	/** Whether a model is loaded; waits for a load in flight first. */
	public synchronized boolean isLoaded() {
		awaitLoad();
		return loaded != null;
	}

	/** How many times the loader has run to its end; waits for a load in flight first. */
	public synchronized int loads() {
		awaitLoad();
		return loads;
	}

    /**
     * The loaded object, or null when nothing is loaded. Waits for a load in flight, the warm-up included, because the
     * model is not safe to use from two threads at once.
     */
    public synchronized AutoCloseable current() {
        awaitLoad();
        return loaded;
    }
}
