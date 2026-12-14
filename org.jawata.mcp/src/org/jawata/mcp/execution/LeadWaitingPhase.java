package org.jawata.mcp.execution;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * The waiting phase of a hired lead's run (28h-bugfixes Stage 2b, piece B, row 2): what a lead's run does between two of its
 * turns while hires of the lead are still out or a report is unread. It puts the lead's upward message to the lead above, gives each question put
 * to the waiting lead an answer-only turn, waits for the reports of its hires, and turns the answer of the lead above into text for the lead's next turn.
 * One instance serves one run: it keeps the upward question that is open and the last message that went up, from one wait to the next.
 *
 * <p>28hb-69 (K17): it is handed what it works with, and knows neither the brain's session nor the engine's one registry. The registry it asks,
 * the answer-only turn, whether the brain is gone and how long one slice of the wait lasts are given by whoever runs the lead, so the wait is
 * run in a test with no brain behind it.</p>
 */
final class LeadWaitingPhase {

    /** 28h-bugfixes Stage 2b, piece B, row 4 (28hb-15): how long a lead may wait with a hire still working and nothing sent before it is given an interim report; fixed, no setting. */
    static final long INTERIM_AFTER_MILLIS = 600_000L;

    /**
     * 28h-bugfixes 2e W20 (row 28hb-215 (b)): how often the quiet time before an interim report doubles. Each interim report is a whole turn
     * of the lead, which reads its whole context again, and a lead that waited on one long quiet hire was given one every ten minutes without
     * end (2e.2a: 240 such turns). So the first comes after ten quiet minutes, the next after twenty, then after forty and no longer; a
     * report from a hire is news, and brings it back to ten.
     */
    static final int INTERIM_DOUBLINGS = 2;

    /** The answer-only turns a waiting lead gives the questions put to it (Phase 1b H4), as the lead's run gives them. */
    @FunctionalInterface
    interface Answering {

        /**
         * Answers every question that waits, each in a turn of its own.
         *
         * @param stepsSoFar the tool steps the run has taken, without those of the answer-only turns
         * @return why the run must end, when an answer reached a ceiling or the clock; empty otherwise
         */
        Optional<String> answerWaiting(int stepsSoFar) throws IOException, InterruptedException;
    }

    private final HireRegistry registry;
    private final HireRegistry.Inbox inbox;
    private final String leadId;
    private final Answering answering;
    /** Whether the lead's brain is gone: a brain that died is never prompted again, so nothing is waited for on its behalf. */
    private final BooleanSupplier brainLost;
    /** How long one slice of the wait lasts, in milliseconds; after each the wait asks again whether the brain lives. */
    private final long sliceMillis;
    /** The time in milliseconds: a stand-in in tests, so the ten quiet minutes of the interim report are moved and not waited for. */
    private final LongSupplier clock;
    /** The upward message this lead put to the lead above it, until its answer has been given to it as a turn. */
    private Optional<HireRegistry.Question> upward = Optional.empty();
    /** The last upward message that went up: the same one again is not sent, so two leads do not trade one question and its answer. */
    private String sentUpward = "";
    /** How many interim reports this lead was given since a hire of it last reported (2e W20); the next one waits longer for each. */
    private int interimsSinceAReport;

    LeadWaitingPhase(HireRegistry registry, HireRegistry.Inbox inbox, String leadId, Answering answering, BooleanSupplier brainLost, long sliceMillis,
            LongSupplier clock) {
        this.registry = registry;
        this.inbox = inbox;
        this.leadId = leadId;
        this.answering = answering;
        this.brainLost = brainLost;
        this.sliceMillis = sliceMillis;
        this.clock = clock;
    }

    /**
     * What one wait brought: the reports that came, the text of the answer of the lead above (empty when there is none), and why the run must end when
     * an answer to a question reached a ceiling or the clock.
     */
    record Result(List<HireRegistry.Event> reports, String fromAbove, Optional<String> answerStopped, String interim) {

        /**
         * The next turn's text: the answer of the lead above, then the interim report, then the reports, those that exist joined by two newlines.
         * Row 4: the interim report is empty unless a hire of the lead stayed quiet for ten minutes.
         */
        String nextPrompt(List<String> stillRunning) {
            return java.util.stream.Stream.of(fromAbove, interim, reports.isEmpty() ? "" : HireReport.ofAll(reports, stillRunning))
                .filter(part -> !part.isEmpty())
                .collect(java.util.stream.Collectors.joining("\n\n"));
        }
    }

    /** Whether an upward message goes up: one equal to the last one sent does not, so two leads do not trade one question and its answer. */
    static boolean sendsUp(String message, String sentUpward) {
        return !message.equals(sentUpward);
    }

    /** The text that gives this lead the answer of the lead above, once there is one; empty while there is none. */
    static String fromAbove(Optional<HireRegistry.Question> upward) {
        if (upward.isPresent() && upward.get().settled()) {
            return "[jawata] Your lead answered your Upward message: \""
                + upward.get().answerGiven().orElse("(it ended without an answer)") + "\"";
        }
        return "";
    }

    /**
     * Waits, between two turns of the lead, for the reports of its hires. Waits only while the lead's brain lives: a brain that died (an exit 137)
     * is never prompted again, so waiting on would leave the lead running with nobody to read the reports (28h-C27-15). The wait is cut in slices
     * of a second, after each of which it asks again whether the brain lives, so a brain that dies with a long hire out ends the lead within a second.
     * Phase 1b H3: the engine keeps that this lead waits, and for whom, until its next turn begins.
     * 28h-bugfixes H10: a turn that ends with an upward message while the lead waits puts it to the lead that hired this one, so a lead that needs its
     * own lead is not left waiting for its hires while its lead waits for it (the 2026-12-04 standoff).
     *
     * @param lastText   the text of the lead's last turn, where its upward message is looked for
     * @param stepsSoFar the tool steps the run has taken, without those of the answer-only turns, which are added here
     */
    Result await(String lastText, int stepsSoFar) throws IOException, InterruptedException {
        Optional<String> message = UpwardMessageGate.messageIn(lastText);
        if (message.isPresent() && sendsUp(message.get(), sentUpward)) {
            Optional<HireRegistry.Question> asked = registry.askLeadAbove(leadId, message.get());
            if (asked.isPresent()) {
                upward = asked;
                sentUpward = message.get();
            }
        }
        Optional<HireRegistry.Question> open = upward;
        // row 4: the quiet time counts from the moment this wait begins, so it starts afresh after each turn the lead is given, an interim report included
        long waitStart = clock.getAsLong();
        // 2e W20: how long this wait stays quiet before the lead is told: longer for each interim report no hire's report followed
        long quietLimit = quietMillisBeforeInterim(interimsSinceAReport);
        List<HireRegistry.Event> reports = List.of();
        Optional<String> answerStopped;
        registry.nowWaiting();
        inbox.pausing(true);
        try {
            while (true) {
                // Phase 1b H4: a question put to the waiting lead is given an answer-only turn; the lead answers in its own words and
                // goes on waiting, its plan, its hires and their reports untouched
                answerStopped = answering.answerWaiting(stepsSoFar);
                if (answerStopped.isPresent()) {
                    break;
                }
                reports = inbox.awaitWhileOut(sliceMillis,
                    () -> !brainLost.getAsBoolean() && !registry.runningNamesFor(leadId).isEmpty() && !inbox.hasQuestion()
                        && open.map(question -> !question.settled()).orElse(true) && clock.getAsLong() - waitStart < quietLimit);
                if (!reports.isEmpty() || brainLost.getAsBoolean() || !inbox.hasQuestion()) {
                    break;
                }
            }
        } finally {
            inbox.pausing(false);
            registry.nowWorking();
        }
        // the answer of the lead above, once there is one, goes to this lead with its next turn, ahead of any report that came with it
        String fromAbove = fromAbove(upward);
        if (!fromAbove.isEmpty()) {
            upward = Optional.empty();
        }
        boolean nothingCame = reports.isEmpty() && fromAbove.isEmpty() && answerStopped.isEmpty() && !brainLost.getAsBoolean();
        String interim = nothingCame ? interimSince(waitStart, quietLimit) : "";
        // 2e W20: a report from a hire is news, so the next quiet stretch is told of after ten minutes again; an interim report that no
        // report followed makes the next one wait longer
        if (!reports.isEmpty()) {
            interimsSinceAReport = 0;
        } else if (!interim.isEmpty()) {
            interimsSinceAReport++;
        }
        return new Result(reports, fromAbove, answerStopped, interim);
    }

    /**
     * How long a lead waits in quiet before it is given an interim report (2e W20): ten minutes, twenty after one interim report that no
     * hire's report followed, forty after two, and forty from then on.
     *
     * @param interimsSinceAReport how many interim reports the lead was given since a hire of it last reported
     */
    static long quietMillisBeforeInterim(int interimsSinceAReport) {
        return INTERIM_AFTER_MILLIS << Math.min(Math.max(0, interimsSinceAReport), INTERIM_DOUBLINGS);
    }

    /**
     * The interim report for a wait that began at {@code waitStart} and brought nothing: empty before the quiet time of this wait has passed and
     * when no hire of this lead still runs, otherwise one line for each running hire with the facts the engine holds of it, and when the next
     * one comes.
     */
    private String interimSince(long waitStart, long quietLimit) {
        long quietMillis = clock.getAsLong() - waitStart;
        List<HireRegistry.RunningHire> running = registry.runningHiresOf(leadId);
        if (quietMillis < quietLimit || running.isEmpty()) {
            return "";
        }
        List<String> lines = new java.util.ArrayList<>();
        for (HireRegistry.RunningHire hire : running) {
            // the plan id is the key of the hire's facts; the registry gives it as a value, beside the line a person reads
            java.util.StringJoiner facts = new java.util.StringJoiner("; ");
            registry.factsOf(hire.planId()).ifPresent(held -> held.forEach((key, value) -> facts.add(key + ": " + value)));
            lines.add(hire.line() + " — " + facts);
        }
        // the lead is told when it hears next, so it does not ask in between what it will be told anyway
        return interimText(lines, quietMillis / 60_000L) + "\nIf they stay quiet, your next interim report comes after "
            + quietMillisBeforeInterim(interimsSinceAReport + 1) / 60_000L + " more minutes; a report from a hire comes at once.";
    }

    /** The interim report: how long the hires have been quiet, and one line of facts for each. */
    static String interimText(List<String> hireLines, long quietMinutes) {
        return "[jawata] Interim report: your hire(s) are still working and have sent you nothing for " + quietMinutes + " minutes. Their facts now:\n"
            + String.join("\n", hireLines);
    }
}
