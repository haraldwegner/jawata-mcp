package org.jawata.mcp.learn;

import java.time.Instant;

/**
 * One order of the person for work an agent must do (28i R1.1 B2 cut, step E5a): the one envelope every order is kept in, in the one list
 * of the {@link ProjectRecord}, saved with the record. An order to release is this envelope around its {@link ReleaseOrder}, which stays
 * the one place that knows a release order's gate, its published repositories and when it lets a run past.
 *
 * <p>
 * Around a release order the envelope holds nothing of its own but the id: what the order is about, how and when it was given and how far
 * it has got are read from the release order whenever an envelope is built, so the two cannot disagree.
 *
 * @param id       the order's name in the record: unique in it and never given twice
 * @param kind     what the order is for
 * @param subject  what the order is about; for an order to release the release stage or tag, the empty string when his typed word names none
 * @param how      how the person gave it
 * @param state    how far it has got
 * @param given    when it was given
 * @param handedAt when it was handed to the agent that works it, which for an order to release is when it was given; null while an order waits
 * @param endedAt  when it was used; null while it is not, and for an order that was ended otherwise, whose end the record's history holds
 * @param reason   why it ended, when something other than its use ended it and the order itself keeps the reason; the empty string otherwise
 * @param release  the release order this envelope is around; null for every other kind
 */
public record Order(String id, Kind kind, String subject, ReleaseOrder.How how, State state, Instant given, Instant handedAt, Instant endedAt,
        String reason, ReleaseOrder release) {

    /** What an order is for. */
    public enum Kind { RELEASE }

    /**
     * How far an order has got: waiting while it is given and not handed on, open while it is in work, used when its work is done, ended when
     * it was withdrawn, refused or ended otherwise. An order to release is open from the moment it is given and never waits.
     */
    public enum State { WAITING, OPEN, USED, ENDED }

    /** An order has an id and a kind; an order to release is kept around its release order and takes everything else from it, and no other kind carries one. */
    public Order {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("an order has an id");
        }
        if (kind == null) {
            throw new IllegalArgumentException("order " + id + " has no kind");
        }
        if ((kind == Kind.RELEASE) != (release != null)) {
            throw new IllegalArgumentException(kind == Kind.RELEASE ? "order " + id + " is an order to release and is kept around its release order"
                : "order " + id + " is no order to release and carries no release order");
        }
        if (release != null) {
            subject = release.releaseStage();
            how = release.how();
            state = State.valueOf(release.state().name());
            given = release.given();
            handedAt = release.given();
            endedAt = release.usedAt();
            reason = "";
        }
        subject = subject == null ? "" : subject;
        reason = reason == null ? "" : reason;
    }

    /**
     * The envelope of an order to release.
     *
     * @param id      the order's name in the record
     * @param release the release order it is around
     * @return the order, whose subject, giving and state are those of the release order
     */
    public static Order ofRelease(String id, ReleaseOrder release) {
        return new Order(id, Kind.RELEASE, null, null, null, null, null, null, null, release);
    }

    /**
     * This order around its release order as that now is, under the same id.
     *
     * @param changed the release order after a change: used, ended, a gate green or red, a repository published
     * @return the order to release with the changed detail
     * @throws IllegalStateException when this is no order to release
     */
    public Order withRelease(ReleaseOrder changed) {
        if (kind != Kind.RELEASE) {
            throw new IllegalStateException("order " + id + " is no order to release");
        }
        return ofRelease(id, changed);
    }
}
