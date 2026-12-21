package org.jawata.mcp.agent;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What happens when a brain ends its turn (Sprint 28h, S8, D18, D19). The brain's end of turn is a message on the brain channel; the
 * agent passes it on to the host only when no step is waiting for its gate. Not passing it on is how the loop refuses to advance, and
 * it acts before the person has seen anything, which a check that only comments afterwards cannot do.
 *
 * <p>A step that is still pending is never passed over in silence. While the person has granted autonomy nobody is at the keyboard, so
 * the agent resumes the brain on that step and shows the number of the resumption the {@link AttemptLedger} counted. A step the brain
 * was sent back to {@link #RESUMPTIONS_WITHOUT_MOVE} times with no step passed and no hire of its own run in between cannot move by being
 * resumed (28hb-134, his decision of 2026-12-08: one step was resumed at least 756 times): the turn ends and the person is told which step
 * and why. A hire of its own that runs, a step that passes, or the person's word starts the count again. While no grant stands the person
 * is at the keyboard, so the turn ends with the pending step named.</p>
 *
 * <p>It holds no step state: {@link StepLedger} answers whether a step is pending, and the attempt count is the ledger's.</p>
 */
public final class TurnBoundary {

    /** What the agent does with a brain's end of turn. */
    public enum Kind {
        /** No step is waiting: the turn ends and the host is told so. */
        FORWARD,
        /** A step is waiting and the loop may pay for another try: the brain is prompted again with {@link Verdict#text()}. */
        RESUME,
        /** A step is waiting and nobody resumes it: the turn ends and {@link Verdict#text()} tells the person which step and why. */
        REPORT,
        /** One of his orders is handed on (28i R1.1 E6): the brain is prompted again with {@link Verdict#text()}, the order in its own words. */
        HAND_ON
    }

    /**
     * @param kind what to do
     * @param text the prompt to resume with, the order that is handed on, or the report to show; empty when the turn is simply forwarded
     */
    public record Verdict(Kind kind, String text) {
        static final Verdict FORWARD = new Verdict(Kind.FORWARD, "");

        /** Whether the brain is prompted again and the turn goes on: a step is resumed, or one of his orders is handed on. */
        public boolean goesOn() {
            return kind == Kind.RESUME || kind == Kind.HAND_ON;
        }

        /** What the brain is prompted with when the turn goes on: the run's line before a resumed step; for an order, the order's words alone. */
        public String prompt() {
            return kind == Kind.HAND_ON ? text : "[jawata] run: resumed\n" + text;
        }
    }

    /** How many times a step is resumed with nothing moving in between before the turn ends and the person is told (28hb-134). */
    static final int RESUMPTIONS_WITHOUT_MOVE = 2;

    private final StepLedger steps;
    private final AttemptLedger attempts;

    /** The plans a report of "no run is started" was already written for (fix-turnline (c)): such a plan is forwarded from then on. */
    private final java.util.Set<String> reportedPlans = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final java.util.function.Predicate<PrincipalSession> ownHireRuns;
    private final java.util.function.Function<PrincipalSession, java.util.Optional<String>> managerFailed;
    private final java.util.function.Supplier<org.jawata.mcp.learn.ProjectRecord> record;

    /** A boundary that knows of no hire running: the two-argument form means that nothing of the session's own is out. */
    public TurnBoundary(StepLedger steps, AttemptLedger attempts) {
        this(steps, attempts, session -> false);
    }

    /**
     * @param ownHireRuns whether a hire of the session's own is running right now; while one is, and the plan has nothing else that holds the
     *                    lead, the turn is forwarded and nobody is sent back
     */
    public TurnBoundary(StepLedger steps, AttemptLedger attempts, java.util.function.Predicate<PrincipalSession> ownHireRuns) {
        this(steps, attempts, ownHireRuns, session -> java.util.Optional.empty());
    }

    /**
     * @param managerFailed why the last project manager under the session failed or was stopped, when it did; such a failure stops the lead
     *                      (28h-bugfixes 1a, M3)
     */
    public TurnBoundary(StepLedger steps, AttemptLedger attempts, java.util.function.Predicate<PrincipalSession> ownHireRuns,
            java.util.function.Function<PrincipalSession, java.util.Optional<String>> managerFailed) {
        this(steps, attempts, ownHireRuns, managerFailed, () -> null);
    }

    /**
     * @param record the project record that says whether a run can go on (sprint 28i, 1.5 (b2)); a null supplier, or one answering null,
     *               means no run can go on, so a pending step ends the turn with a report
     */
    public TurnBoundary(StepLedger steps, AttemptLedger attempts, java.util.function.Predicate<PrincipalSession> ownHireRuns,
            java.util.function.Function<PrincipalSession, java.util.Optional<String>> managerFailed,
            java.util.function.Supplier<org.jawata.mcp.learn.ProjectRecord> record) {
        this.steps = steps;
        this.attempts = attempts;
        this.ownHireRuns = ownHireRuns;
        this.managerFailed = managerFailed;
        this.record = record;
    }

    /** A boundary that never finds a step pending, for a face with no step state behind it. */
    public static TurnBoundary open() {
        return new TurnBoundary(session -> List.of(), new AttemptLedger());
    }

    /**
     * The person sent a message in {@code session}: the count of the tries of a step of that session starts again. Another session's count
     * stays as it was.
     */
    public void personSpoke(PrincipalSession session) {
        attempts.startAgain(session.id());
    }

    /** Where the plan stands for a session whose autonomy has just been switched on. */
    public enum Standing {
        /** A step is open, and nobody is working on it: {@link Opening#step()} is the next one. */
        STEP,
        /** A plan is known, and no step of it is open. */
        NONE_OPEN,
        /** No plan is known at all. */
        NO_PLAN,
        /** A step is open and a hire is working on it: {@link Opening#step()} is that step. */
        WORKING,
        /** The next step is the person's own: {@link Opening#step()} is the step after it. */
        YOURS,
        /** One of his orders is to be handed on (28i R1.1 E6), which comes before any step of the plan; {@link Opening#step()} is null. */
        ORDER
    }

    /**
     * @param standing where the plan stands
     * @param step     the next open step, or the first one a hire is working on; null unless {@code standing} is {@link Standing#STEP} or
     *                 {@link Standing#WORKING}
     */
    public record Opening(Standing standing, StepLedger.Pending step) {
    }

    /**
     * The next open step of {@code session}'s plan, found the way {@link #atTurnEnd} finds a waiting one (a step whose hire is running is not
     * open), but spending no try and asking nothing of the grant: it is what a turn started by switching autonomy on is told to take.
     */
    public Opening openingOf(PrincipalSession session) {
        org.jawata.mcp.learn.ProjectRecord held = record == null ? null : record.get();
        if (held != null && held.orderToHandOn().isPresent()) {
            // his order comes before the plan's next step; looking hands nothing on
            return new Opening(Standing.ORDER, null);
        }
        List<StepLedger.Pending> pending = steps.pending(session).stream().filter(step -> steps.entered(session, step)).toList();
        if (pending.isEmpty()) {
            return new Opening(steps.planKnown(session) ? Standing.NONE_OPEN : Standing.NO_PLAN, null);
        }
        if (personStep(session).isPresent()) {
            return new Opening(Standing.YOURS, pending.get(0));
        }
        java.util.Optional<StepLedger.Pending> open = ownHireRuns.test(session) ? java.util.Optional.empty()
            : pending.stream().filter(step -> !step.inFlight()).findFirst();
        return open.map(step -> new Opening(Standing.STEP, step)).orElseGet(() -> new Opening(Standing.WORKING, pending.get(0)));
    }

    /**
     * Hands on, in the project record, the oldest of his orders that still needs it, and answers what the chat's agent is told (28i R1.1
     * E6): the order's number and its own words, and for an order for work the sentence of the session's mode, read now and not kept. An
     * order to release he gave with "Release…" is told as the release word, as if he had typed it. This is the one place an order is handed
     * on; {@link #atTurnEnd} calls it when a turn has ended, and the turn the chat starts by itself calls it for an idle chat.
     *
     * @return the text for the agent; empty, with nothing changed, when no hand-on is owed or there is no record
     */
    public java.util.Optional<String> handOnTheNextOrder(PrincipalSession session) {
        org.jawata.mcp.learn.ProjectRecord held = record == null ? null : record.get();
        if (held == null) {
            return java.util.Optional.empty();
        }
        return held.handOnTheNextOrder().map(order -> order.kind() == org.jawata.mcp.learn.Order.Kind.RELEASE
            ? "[jawata] order " + order.id() + ", given by him with Release… in the Project Manager:\n" + order.words()
            : "[jawata] order " + order.id() + ", given by him in the Project Manager:\n" + order.words() + "\n" + session.mode().orderLine(order.id()));
    }

    /** The step of the person that stands before the plan's next step, when one does. */
    public java.util.Optional<String> personStep(PrincipalSession session) {
        return steps.ownPlan(session).map(own -> own.planStanding().path("personStep")).filter(JsonNode::isTextual).map(JsonNode::asText);
    }

    /**
     * Why the project record says {@code session}'s run does not go on, or empty when it does (28i R1.1 E9): the record's own reason, or
     * "no project record" when none is supplied. The only place this class asks the record whether the run stops.
     */
    private java.util.Optional<String> whyTheRunStops(PrincipalSession session) {
        org.jawata.mcp.learn.ProjectRecord held = record == null ? null : record.get();
        return held == null ? java.util.Optional.of("no project record") : held.whyTheRunStops(session.run());
    }

    /**
     * Decides what to do with the end of the turn a brain just made in {@code session}. While the project record says the session's run
     * can go on (no autonomy flag is read, 28i 1.5 (b2)), the lead is sent on only when a
     * step of a plan it or its project manager entered is open, no hire of its own runs, that step is not the person's and the last project
     * manager did not fail (28h-bugfixes 1a, M3). A reached checkpoint alone does not stop it.
     */
    public Verdict atTurnEnd(PrincipalSession session) {
        // his order comes before the run's own step (28i R1.1 E6): the turn that just ended is followed by the order, in the order's own words
        java.util.Optional<String> order = handOnTheNextOrder(session);
        if (order.isPresent()) {
            return new Verdict(Kind.HAND_ON, order.get());
        }
        // A step whose hire is running is waiting because someone is working on it, which is the normal state of a lead with hires out (Stage 24,
        // M11): the turn ends and no try is spent. A plan nobody in the session entered holds nothing.
        List<StepLedger.Pending> waiting = steps.pending(session).stream().filter(step -> !step.inFlight())
            .filter(step -> steps.entered(session, step)).toList();
        if (waiting.isEmpty()) {
            return Verdict.FORWARD;
        }
        StepLedger.Pending step = waiting.get(0);
        String named = "step " + step.index() + " of plan " + step.planId() + " (its gate is " + step.gateTool() + ")";
        // round 2 of fix-turnline: with autonomy off (a Single session with no run) the hire question is not asked, so the Single report stands as at the base
        boolean autonomyOff = session.run() == null && session.mode() == org.jawata.mcp.execution.Mode.SINGLE;
        // a hire of the session's own runs is the normal state of a lead with hires out: nothing is written and no try is spent (fix-turnline (b))
        if (!autonomyOff && ownHireRuns.test(session)) {
            // work moves while a hire of its own runs: a step resumed after it starts its count again (28hb-134)
            attempts.startAgain(session.id());
            return Verdict.FORWARD;
        }
        java.util.Optional<String> stops = whyTheRunStops(session);
        if (stops.isPresent()) {
            // the report for a plan is written once; the next end of turn for the same plan is forwarded (fix-turnline (c))
            if (!autonomyOff && !reportedPlans.add(step.planId())) {
                return Verdict.FORWARD;
            }
            // 4.6.32, his words: "My agent I pay for ... tells me 'do it yourself then!'". The person is never told to do the agent's work: the
            // line says why the agent stopped and how it goes on.
            // Only a Single session with no run is told the mode is the reason: a Team session with no run gets the record's own reason (F8).
            if (autonomyOff) {
                return new Verdict(Kind.REPORT, "The turn ended with " + named + " still open. The mode is Single, so the agent does not go on by"
                    + " itself: tell it to go on, or switch the mode to Team.");
            }
            return new Verdict(Kind.REPORT, "The turn ended with " + named + " still open. The run does not go on by itself: "
                + stops.get() + ". Tell it to go on, or answer what waits for you.");
        }
        java.util.Optional<StepLedger.OwnPlan> own = steps.ownPlan(session);
        java.util.Optional<String> yours = personStep(session);
        if (yours.isPresent()) {
            return new Verdict(Kind.REPORT, org.jawata.mcp.execution.HireReport.standingLine(own.orElseThrow().planStanding())
                + " Your step: " + yours.get() + ".");
        }
        java.util.Optional<String> failed = managerFailed.apply(session);
        if (failed.isPresent()) {
            return new Verdict(Kind.REPORT, "Your project manager did not finish (" + failed.get() + "). Team mode does not send main on"
                + " past that: " + named + " waits for you.");
        }
        String checkpoint = own.map(plan -> plan.planStanding().path("reachedCheckpoint")).filter(JsonNode::isTextual)
            .map(title -> " Checkpoint reached: " + title.asText() + ".").orElse("");
        int used = attempts.admit(session.id(), step.planId() + "#" + step.index());
        if (used > RESUMPTIONS_WITHOUT_MOVE) {
            return new Verdict(Kind.REPORT, "[jawata] " + named + " cannot move: main was sent back to it " + RESUMPTIONS_WITHOUT_MOVE
                + " times and no step passed and no hire ran in between." + checkpoint + " Team mode does not send main back to it"
                + " again: tell main how to go on.");
        }
        return new Verdict(Kind.RESUME, "[jawata] " + named + " has not passed." + checkpoint + " Your project manager is done: give it the next"
            + " task, hiring one if none is left, until " + step.gateTool() + " shows the step passed. This is resumption " + used
            + " of this step.");
    }
}
