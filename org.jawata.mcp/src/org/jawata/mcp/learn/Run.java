package org.jawata.mcp.learn;

/**
 * One run of the marked stages (sprint 28i, 1.5 (b1)): started by the host command "Run the marked stages". Whether it is paused is a
 * fact of the run.
 */
public final class Run {

    private volatile boolean paused;

    private final java.time.Clock clock;

    private volatile java.time.Instant startedAt;

    /** A run that reads its start from the system clock. */
    public Run() {
        this(java.time.Clock.systemUTC());
    }

    /** A run that reads its start from the given clock. */
    Run(java.time.Clock clock) {
        this.clock = clock;
        this.startedAt = clock.instant();
    }

    /** The instant this run was made, or last resumed. */
    public java.time.Instant startedAt() {
        return startedAt;
    }

    /** Whether the run is paused; a paused run is not resumable. A new run is not paused. */
    public boolean paused() {
        return paused;
    }

    /** Pauses the run. */
    public void pause() {
        paused = true;
    }

    /** Ends the pause: the run reads as not paused again. */
    public void resume() {
        paused = false;
        startedAt = clock.instant();
    }
}
