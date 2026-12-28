package org.jawata.mcp.execution;

/**
 * How a correction of an ended worker goes on (28h-bugfixes 2f S6 (c), spec D14 item 23): in the worker's own session, in a new session filled
 * from the engine's record of the worker, or not at all. The one place that decides is {@link EndedWork#continuedBy}.
 */
public sealed interface Continuation {

    /**
     * The correction goes on in the session the worker ended in, which is at or below 80 % of its seat's replace-at size.
     *
     * @param session the brain session id of the worker
     * @param name    the name of the worker, which the continuing hire keeps
     */
    record InItsSession(String session, String name) implements Continuation {
    }

    /**
     * The correction starts a new session that is filled from the engine's record of the worker: its task and the correction, the files it
     * changed with their diffs, its checks with their results and its last report.
     *
     * @param text the record the new session starts from
     * @param name the name of the worker, which the continuing hire keeps
     */
    record FromTheRecord(String text, String name) implements Continuation {
    }

    /**
     * The correction is refused: its files share none with the files the worker changed.
     *
     * @param sentence what the hirer is told, naming the fresh hire it can make
     */
    record Refused(String sentence) implements Continuation {
    }
}
