package org.jawata.mcp.learn;

import java.time.Instant;

/**
 * The person's one order to release (28i 1.9 (a), I1): the release manager may act only while this order is {@link State#OPEN}. It lives in the
 * {@link ProjectRecord}, which saves it with the record, so it survives the person's next message and a restart. It is given on the person's
 * channel only, either by the view's release button or by his typed release word.
 *
 * @param releaseStage the release stage or tag the order is for; the empty string when the typed word names none
 * @param given        when the order was given
 * @param how          how it was given
 * @param state        how far the order has got
 */
public record ReleaseOrder(String releaseStage, Instant given, How how, State state) {

    /** A typed word that names no stage gives a null stage; the order holds the empty string for it. */
    public ReleaseOrder {
        releaseStage = releaseStage == null ? "" : releaseStage;
    }

    /** How the person gave the order. */
    public enum How { VIEW, TYPED_WORD }

    /**
     * How far the order has got: open while it can be used, used once the release has been published in every repository it ships, ended when a
     * red gate ended it.
     */
    public enum State { OPEN, USED, ENDED }
}
