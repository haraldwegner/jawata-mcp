package org.jawata.mcp.agent;

import org.jawata.mcp.execution.Mode;

/**
 * The one line the engine tells the brain's hook about the person's mode and run (sprint 28i, 1.5 part (e), D2a-2): one line, ASCII,
 * separated by {@code ", "}, with no trailing text. {@code M} is {@code Team} or {@code Single}; {@code i} is the 1-based place of the run's
 * current stage among the marked stages, {@code n} the number of marked stages.
 *
 * <ul>
 * <li>no run, or the run is finished: {@code M, no run}</li>
 * <li>run active: {@code Run: stage i of n, M}</li>
 * <li>run paused: {@code Run: stage i of n, M, paused, waits for Run or go on}</li>
 * </ul>
 */
final class EngineLine {

    private EngineLine() {
    }

    /**
     * The line for a mode and a run.
     *
     * @param mode       the session's mode
     * @param holdsRun   whether the chat holds a run
     * @param paused     whether that run is paused
     * @param stageIndex the 1-based place of the run's current stage among the marked stages
     * @param stageCount the number of marked stages
     * @return the line; with no run (no run held, no marked stage, or an index past the count) {@code M, no run}
     */
    static String of(Mode mode, boolean holdsRun, boolean paused, int stageIndex, int stageCount) {
        String name = mode == Mode.TEAM ? "Team" : "Single";
        if (!holdsRun || stageCount <= 0 || stageIndex < 1 || stageIndex > stageCount) {
            return name + ", no run";
        }
        String active = "Run: stage " + stageIndex + " of " + stageCount + ", " + name;
        return paused ? active + ", paused, waits for Run or go on" : active;
    }
}
