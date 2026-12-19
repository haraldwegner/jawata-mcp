package org.jawata.mcp.engine;

/** Test support: EngineState#reset is package-private, so a test of another package puts the engine's state back through this. */
public final class EngineStateReset {

    private EngineStateReset() {
    }

    /** Puts the process-wide engine state back to what a fresh process holds. */
    public static void reset() {
        EngineState.current().reset();
    }
}
