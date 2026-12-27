package org.jawata.mcp.agent;

import java.util.function.Supplier;

/**
 * Lifecycle slot for the completion model: loaded only while a chat is open. Installing a loader loads nothing; a chat opening
 * loads once; a chat closing closes what is loaded and empties the slot, so the next opening loads again.
 */
public final class CompletionModelSlot {

	private Supplier<AutoCloseable> loader;
	private AutoCloseable loaded;
	private int loads;
	private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CompletionModelSlot.class);

	public CompletionModelSlot() {
	}

	/** Installs the loader; loads nothing. */
	public synchronized void install(Supplier<AutoCloseable> loader) {
		this.loader = loader;
	}

	/**
	 * A chat opened: loads once when a loader is installed and nothing is loaded, then warms a loaded completion model with one
	 * empty request, so a failing warm-up is logged and the model stays loaded.
	 */
	public synchronized void chatOpened() {
		if (loader == null || loaded != null) {
			return;
		}
		loaded = loader.get();
		loads++;
		if (loaded instanceof org.jawata.mcp.complete.CompletionModel) {
			warm((org.jawata.mcp.complete.CompletionModel) loaded);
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

	/** A chat closed: closes what is loaded, swallowing a failing close, and leaves the slot empty. */
	public synchronized void chatClosed() {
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

	public synchronized boolean isLoaded() {
		return loaded != null;
	}

	/** How many times the loader has run. */
	public synchronized int loads() {
		return loads;
	}

    /** The loaded object, or null when nothing is loaded. */
    public synchronized AutoCloseable current() {
        return loaded;
    }
}
