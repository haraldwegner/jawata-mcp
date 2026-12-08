package org.jawata.mcp.agent;

import java.util.HashMap;
import java.util.Map;

/**
 * How many times the loop has paid for another try at one slice of work (Sprint 28h, S8, D12). It counts and refuses nothing itself: the
 * count is shown, and {@link TurnBoundary} ends a run of resumptions of a step that nothing moves (28hb-134, his decision of 2026-12-08).
 */
public final class AttemptLedger {

    private final Map<String, Map<String, Integer>> used = new HashMap<>();

    /** Counts one more attempt of {@code slice} made in {@code session} and answers how many it has now had there. */
    public synchronized int admit(String session, String slice) {
        return used.computeIfAbsent(session, key -> new HashMap<>()).merge(slice, 1, Integer::sum);
    }

    /**
     * Every slice of {@code session} starts its count again, because the work moved there: the person spoke, or a hire of the session's own
     * ran. No other session's count moves.
     */
    public synchronized void startAgain(String session) {
        used.remove(session);
    }
}
