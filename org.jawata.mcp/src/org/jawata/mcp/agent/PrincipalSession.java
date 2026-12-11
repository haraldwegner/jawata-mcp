package org.jawata.mcp.agent;

import java.util.Objects;

import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.learn.Run;
import org.jawata.mcp.models.CallerIdentity;

/**
 * One ACP session of the agent (Sprint 28h, D1, seam S3). Its identity is the ACP session id the agent minted, supplied back by the
 * host on every request, so every per-session check of the engine sees this session as its own and never as a share of an anonymous
 * bucket (D30).
 *
 * <p>It also holds the session's grant of autonomy (S8, D19): whether the person has said the agent may carry on without asking at each
 * turn. The grant is a fact of the session, changed only by a message on the {@link Channel#HOST} channel; the same call from the
 * {@link Channel#BRAIN} channel is refused and changes nothing.</p>
 */
public final class PrincipalSession {

    private final String id;
    private final String cwd;
    private final boolean side;
    private final boolean consult;
    private volatile boolean autonomy;
    private volatile Mode mode = Mode.SINGLE;
    private volatile Run run;

    /**
     * @param id  the ACP session id
     * @param cwd the working directory the host named when it opened the session
     * @param side whether the host opened it as a side thread: a question put to the agent beside the main conversation, answered
     *             without touching the main conversation's steps, tries or recording
     */
    public PrincipalSession(String id, String cwd, boolean side) {
        this(id, cwd, side, false);
    }

    /** As above, for a side thread that is a consult: answered by the consultant's brain (28h-bugfixes 1a M7). */
    PrincipalSession(String id, String cwd, boolean side, boolean consult) {
        this.consult = consult;
        this.id = Objects.requireNonNull(id, "a session with no id is not a session");
        this.cwd = Objects.requireNonNull(cwd, "a session with no working directory");
        this.side = side;
    }

    /** Whether this is a side thread (the host's second window onto the agent) and not the main conversation. */
    public boolean side() {
        return side;
    }

    /** Whether this side thread is a consult. */
    boolean consult() {
        return consult;
    }

    /** The ACP session id. */
    public String id() {
        return id;
    }

    /** The working directory the host named when it opened the session. */
    public String cwd() {
        return cwd;
    }

    /** Who this session is to the engine's per-session ledgers. */
    public CallerIdentity identity() {
        return CallerIdentity.supplied(id);
    }

    /** Whether the person has granted the agent autonomy in this session. */
    public boolean autonomy() {
        return autonomy;
    }

    /**
     * Sets or ends the grant. Only the person's channel may: a message from a hired agent is refused and the grant stays as it was.
     *
     * @return whether the call was accepted
     */
    public boolean setAutonomy(Channel from, boolean granted) {
        if (from != Channel.HOST) {
            return false;
        }
        autonomy = granted;
        return true;
    }

    /**
     * Sets the mode of the chat. Only the person's channel may: a call from a hired agent is refused and the mode stays as it was.
     * The mode holds until the person sets it again.
     *
     * @return whether the call was accepted
     */
    public boolean setMode(Channel from, Mode mode) {
        if (from != Channel.HOST) {
            return false;
        }
        this.mode = Objects.requireNonNull(mode, "a chat with no mode");
        return true;
    }

    /** The mode of the chat; a new session is in Single, the mode that matches the autonomy flag's default (off). */
    public Mode mode() {
        return mode;
    }

    /** The run of the marked stages the person started in this chat, or null when none is held. */
    public Run run() {
        return run;
    }

    /**
     * Starts a run owned by this chat's session id and holds it, replacing any run held before: the new run is not paused whatever the
     * old one was. Not restricted by channel here; the host command that calls it is the person's.
     *
     * @return the new run
     */
    public Run startRun() {
        Run started = new Run(id);
        run = started;
        return started;
    }

    /** Ends the chat's run: {@link #run()} answers null afterwards. */
    public void endRun() {
        run = null;
    }
}
