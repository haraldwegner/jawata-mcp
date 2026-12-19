package org.jawata.mcp.engine;

/**
 * The test hook of the engine's state for tests of another package: stands a loading state in without booting an engine, and puts the
 * JVM back to no engine. {@link EngineState#set} and {@link EngineState#reset} are package-private, and this is their reach.
 */
public final class EngineStateStandIn {

    private EngineStateStandIn() {
    }

    /** The engine is in the given state, with the given error text. */
    public static void stand(ProjectLoadingState state, String error) {
        EngineState.current().set(state, error);
    }

    /** A JVM with no engine again. */
    public static void reset() {
        EngineState.current().reset();
    }
}
