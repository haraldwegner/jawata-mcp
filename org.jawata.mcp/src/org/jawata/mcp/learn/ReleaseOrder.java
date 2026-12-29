package org.jawata.mcp.learn;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
        List<String> published, Map<String, String> gateGreen, java.time.Instant usedAt) {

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

    /** The words every refusal that says no order is held, or the held one does not serve, begins with. */
    public static final String NEEDED = "a release order is needed";

    /** A refusal of a release: its code (NO_RELEASE_WORD or NO_GATE_RUN) and its sentence. */
    public record Refusal(String code, String text) {
    }

    /**
     * Whether the tag a release word or a release order named fits the tag a release asks for: one leading v is ignored on both, and a word or order
     * that named no tag (null or empty) fits any tag.
     */
    static boolean namedTagFits(String named, String tag) {
        return named == null || named.isEmpty() || withoutV(named).equals(withoutV(tag));
    }

    private static String withoutV(String tag) {
        return tag.startsWith("v") ? tag.substring(1) : tag;
    }

    /** Why this order does not serve a release or a gate for the tag; empty when it is open and its stage fits the tag. */
    Optional<String> notOpenFor(String tag) {
        if (state != State.OPEN) {
            return Optional.of(NEEDED + ", and the chat's order is " + state);
        }
        if (!namedTagFits(releaseStage, tag)) {
            return Optional.of(NEEDED + " for this tag, and the chat's open order is for " + releaseStage);
        }
        return Optional.empty();
    }

    /** The first reason this order does not let the repository release at the commit; empty when it does. */
    public Optional<Refusal> refusalFor(String repository, String head, String tag, List<String> shipped) {
        Optional<String> notOpen = notOpenFor(tag);
        if (notOpen.isPresent()) {
            return Optional.of(new Refusal("NO_RELEASE_WORD", notOpen.get()));
        }
        if (shipsSeveral(shipped) && !shipped.contains(repository)) {
            return Optional.of(new Refusal("NO_RELEASE_WORD", "the stage of this release order ships " + shipped + ", and " + repository + " is not one of them"));
        }
        if (published.contains(repository)) {
            return Optional.of(new Refusal("NO_RELEASE_WORD", "this release order was already published in " + repository));
        }
        if (!greenAt(repository, head)) {
            return Optional.of(new Refusal("NO_GATE_RUN", "this order's release gate has not ended green at this commit (" + head
                + "): run publish action=gate first, and release when it ends green"));
        }
        return Optional.empty();
    }

    /** Whether the stage ships several repositories, so that its release is published in each of them. */
    public boolean shipsSeveral(List<String> shipped) {
        return shipped.size() > 1;
    }

    /**
     * How the person gave the order, or the override of an audit. {@link #CHAT} is his sign-off typed in the chat, entered by main; it belongs to
     * a sign-off and the override it brings with it, and an order to release never takes it.
     */
    public enum How {
        /** His click in the dashboard. */
        VIEW,
        /** The word he typed. */
        TYPED_WORD,
        /** His sign-off typed in the chat, entered by main. */
        CHAT,
        /** His sign-off as imported from a document by the Import order; an order never takes it, like {@link #CHAT}. */
        IMPORT
    }

    /**
     * How far the order has got: open while it can be used, used once the release has been published in every repository it ships, ended when
     * something ended it that is not his to wait out, such as a commit that names an AI agent as author. A RED RELEASE GATE DOES NOT END IT
     * (2026-12-15, after the engine had ended his order at each of three red gates since 28i step 1.9; he had given the release command
     * once, in his words "AND THIS MEANS THAT YOU FIX UNTIL IT RELEASE"): the failing test is fixed, the gate is started again under the same
     * order, and until a gate is green on the commit to be released the release is refused NO_GATE_RUN.
     */
    public enum State {
        /** The order can be used. */
        OPEN,
        /** The release has been published in every repository it ships. */
        USED,
        /** Something ended the order that is not his to wait out, such as a commit that names an AI agent as author; a red release gate does not end it. */
        ENDED;

        /** The order state of this release state: the same meaning under the order's own name, with no default, so a new state must be mapped. */
        public Order.State orderState() {
            return switch (this) {
                case OPEN -> Order.State.OPEN;
                case USED -> Order.State.USED;
                case ENDED -> Order.State.ENDED;
            };
        }
    }

    /** Whether the gate of this repository (the absolute normalized path of its folder) ended green on exactly this commit, and on no other repository's. */
    public boolean greenAt(String repository, String commit) {
        return !commit.isEmpty() && commit.equals(gateGreen.get(repository));
    }

    /** This order with the repository's gate noted green on the commit, which is also its latest green commit {@code gateGreenAt}; the other repositories' gates are kept. */
    public ReleaseOrder withGreen(String repository, String commit) {
        Map<String, String> kept = new LinkedHashMap<>(gateGreen);
        kept.put(repository, commit);
        return new ReleaseOrder(sprint, stage, releaseStage, given, how, state, commit, published, kept, usedAt);
    }

    /** This order in the state USED, used at the instant; every other component is kept. */
    public ReleaseOrder used(Instant at) {
        return new ReleaseOrder(sprint, stage, releaseStage, given, how, State.USED, gateGreenAt, published, gateGreen, at);
    }

    /** This order itself when the repository is already among the published ones, else this order with the repository appended to them; every other component is kept. */
    public ReleaseOrder publishedIn(String repository) {
        if (published.contains(repository)) {
            return this;
        }
        List<String> appended = new java.util.ArrayList<>(published);
        appended.add(repository);
        return new ReleaseOrder(sprint, stage, releaseStage, given, how, state, gateGreenAt, appended, gateGreen, usedAt);
    }

    /**
     * This order with the repository's green gate taken back, because a later gate of that repository ended red: the last gate run is the
     * one that counts, so a commit that was green and then red is not released. The other repositories' gates are kept, and so is the order's
     * state: a red gate does not end an order.
     */
    public ReleaseOrder withoutGreen(String repository) {
        Map<String, String> kept = new LinkedHashMap<>(gateGreen);
        String was = kept.remove(repository);
        return new ReleaseOrder(sprint, stage, releaseStage, given, how, state, was != null && was.equals(gateGreenAt) ? "" : gateGreenAt, published, kept,
            usedAt);
    }

    /** An order not yet used: {@code usedAt} is null. */
    public ReleaseOrder(String sprint, String stage, String releaseStage, Instant given, How how, State state, String gateGreenAt, List<String> published, Map<String,String> gateGreen) {
        this(sprint, stage, releaseStage, given, how, state, gateGreenAt, published, gateGreen, null);
    }

    /** Whether this order lets a run that started at the instant go on: it is USED, and was used before the run started (or carries no use instant). */
    public boolean letsTheRunPast(Instant runStartedAt) {
        return state == State.USED && (usedAt == null || usedAt.isBefore(runStartedAt));
    }

    /**
     * Why the hire of the release manager is refused: unless the chat holds an open release order. The order is the project record's
     * {@code ReleaseOrder} of the learn package, not the nested one of {@code ProjectRecord}.
     *
     * @param held the release order the chat holds, if any
     * @return empty when {@code held} is an open order; otherwise the reason, which names the order's state and how the person gives one
     */
    public static Optional<String> refusesHire(Optional<ReleaseOrder> held) {
        if (held.filter(order -> order.state() == State.OPEN).isPresent()) {
            return Optional.empty();
        }
        String state = held.map(order -> "the chat's order is " + order.state()).orElse("none is held");
        return Optional.of("a release order is needed and " + state + ": the release manager is hired only while the chat holds an open release order; "
            + "the person gives the order by typing the release word or in the release view");
    }
}
