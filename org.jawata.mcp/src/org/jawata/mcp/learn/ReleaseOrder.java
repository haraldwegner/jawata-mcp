package org.jawata.mcp.learn;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * @param gateGreen    the commit each repository's release gate ended green on, keyed by the absolute normalized path of its folder; empty when no gate has ended green
 */
public record ReleaseOrder(String sprint, String stage, String releaseStage, Instant given, How how, State state, String gateGreenAt,
        List<String> published, Map<String, String> gateGreen) {

    /** A missing sprint, stage, tag or gate commit is the empty string, and a missing list of published repositories or map of green gates is empty, never null. */
    public ReleaseOrder {
        sprint = sprint == null ? "" : sprint;
        stage = stage == null ? "" : stage;
        releaseStage = releaseStage == null ? "" : releaseStage;
        gateGreenAt = gateGreenAt == null ? "" : gateGreenAt;
        published = published == null ? List.of() : List.copyOf(published);
        gateGreen = gateGreen == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(gateGreen));
    }

    /** An order with no repository published yet and no gate green. */
    public ReleaseOrder(String sprint, String stage, String releaseStage, Instant given, How how, State state, String gateGreenAt) {
        this(sprint, stage, releaseStage, given, how, state, gateGreenAt, List.of(), Map.of());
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

    /** Whether the gate of this repository (the absolute normalized path of its folder) ended green on exactly this commit, and on no other repository's. */
    public boolean greenAt(String repository, String commit) {
        return !commit.isEmpty() && commit.equals(gateGreen.get(repository));
    }

    /** This order with the repository's gate noted green on the commit, which is also its latest green commit {@code gateGreenAt}; the other repositories' gates are kept. */
    public ReleaseOrder withGreen(String repository, String commit) {
        Map<String, String> kept = new LinkedHashMap<>(gateGreen);
        kept.put(repository, commit);
        return new ReleaseOrder(sprint, stage, releaseStage, given, how, state, commit, published, kept);
    }
}
