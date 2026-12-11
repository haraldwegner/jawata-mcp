package org.jawata.mcp.learn;

import java.time.Instant;
import java.util.List;

/**
 * The person's one order to release (28i 1.9 (a), I1): the release manager may act only while this order is {@link State#OPEN}. It lives in the
 * {@link ProjectRecord}, which saves it with the record, so it survives the person's next message and a restart. It is given on the person's
 * channel only, either by the view's release button or by his typed release word. The record binds the order to a sprint and a stage: the
 * stage whose release barrier it lifts.
 *
 * @param sprint       the sprint of the stage the record bound the order to; the empty string for an unbound order
 * @param stage        the id of the stage the record bound the order to; the empty string for an unbound order
 * @param releaseStage the release stage or tag the order is for; the empty string when the typed word names none
 * @param given        when the order was given
 * @param how          how it was given
 * @param state        how far the order has got
 * @param gateGreenAt  the commit this order's release gate ended green on; the empty string when no gate of this order has ended green
 * @param published    the repositories of the stage the release has been published in so far, each as the absolute normalized path of its folder; empty when none
 */
public record ReleaseOrder(String sprint, String stage, String releaseStage, Instant given, How how, State state, String gateGreenAt,
        List<String> published) {

    /** A missing sprint, stage, tag or gate commit is the empty string, and a missing list of published repositories is empty, never null. */
    public ReleaseOrder {
        sprint = sprint == null ? "" : sprint;
        stage = stage == null ? "" : stage;
        releaseStage = releaseStage == null ? "" : releaseStage;
        gateGreenAt = gateGreenAt == null ? "" : gateGreenAt;
        published = published == null ? List.of() : List.copyOf(published);
    }

    /** An order with no repository published yet. */
    public ReleaseOrder(String sprint, String stage, String releaseStage, Instant given, How how, State state, String gateGreenAt) {
        this(sprint, stage, releaseStage, given, how, state, gateGreenAt, List.of());
    }

    /** An order whose gate has not ended green: {@code gateGreenAt} is the empty string. */
    public ReleaseOrder(String sprint, String stage, String releaseStage, Instant given, How how, State state) {
        this(sprint, stage, releaseStage, given, how, state, "");
    }

    /** An order bound to no stage: the sprint and the stage are the empty string. */
    public ReleaseOrder(String releaseStage, Instant given, How how, State state) {
        this("", "", releaseStage, given, how, state);
    }

    /** How the person gave the order. */
    public enum How { VIEW, TYPED_WORD }

    /**
     * How far the order has got: open while it can be used, used once the release has been published in every repository it ships, ended when a
     * red gate ended it.
     */
    public enum State { OPEN, USED, ENDED }
}
