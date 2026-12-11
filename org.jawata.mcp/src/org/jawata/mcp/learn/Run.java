package org.jawata.mcp.learn;

import java.util.Objects;

/**
 * One run of the marked stages (sprint 28i, 1.5 (b1)): started by the host command "Run the marked stages" and belonging to the chat it
 * was started in. Whether it is paused is a fact of the run.
 */
public final class Run {

    private final String ownerChatId;
    private volatile boolean paused;

    /**
     * @param ownerChatId the id of the chat the run was started in
     */
    public Run(String ownerChatId) {
        this.ownerChatId = Objects.requireNonNull(ownerChatId, "a run with no owner chat");
    }

    /** The id of the chat the run was started in; a run belongs to that chat and to no other. */
    public String ownerChatId() {
        return ownerChatId;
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
    }
}
