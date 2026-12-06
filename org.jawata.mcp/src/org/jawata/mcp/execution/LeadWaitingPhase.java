package org.jawata.mcp.execution;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The waiting phase of a hired lead's run (28h-bugfixes Stage 2b, piece B, row 2): what {@link AcpBrainSession#runAsLead} does between two of its
 * turns while hires of the lead are still out or a report is unread. It puts the lead's upward message to the lead above, gives each question put
 * to the waiting lead an answer-only turn, waits for the reports of its hires, and turns the answer of the lead above into text for the lead's next turn.
 * One instance serves one run: it keeps the upward question that is open and the last message that went up, from one wait to the next.
 */
final class LeadWaitingPhase {

    /** 28h-bugfixes Stage 2b, piece B, row 4 (28hb-15): how long a lead may wait with a hire still working and nothing sent before it is given an interim report; fixed, no setting. */
    static final long INTERIM_AFTER_MILLIS = 600_000L;

    private final AcpBrainSession.Conversation brain;
    private final HireRegistry.Inbox inbox;
    private final HiredBrain.Ceilings ceilings;
    private final String leadId;
    private final Consumer<String> onText;
    private final Consumer<JsonNode> toolUpdates;
    private final Consumer<JsonNode> onThinking;
    private final List<HiredBrain.Outcome> answering;
    /** The time in milliseconds: a stand-in in tests, so the ten quiet minutes of the interim report are moved and not waited for. */
    private final LongSupplier clock;
    /** The upward message this lead put to the lead above it, until its answer has been given to it as a turn. */
    private Optional<HireRegistry.Question> upward = Optional.empty();
    /** The last upward message that went up: the same one again is not sent, so two leads do not trade one question and its answer. */
    private String sentUpward = "";

    LeadWaitingPhase(AcpBrainSession.Conversation brain, HireRegistry.Inbox inbox, HiredBrain.Ceilings ceilings, String leadId,
            Consumer<String> onText, Consumer<JsonNode> toolUpdates, Consumer<JsonNode> onThinking, List<HiredBrain.Outcome> answering, LongSupplier clock) {
        this.brain = brain;
        this.inbox = inbox;
        this.ceilings = ceilings;
        this.leadId = leadId;
        this.onText = onText;
        this.toolUpdates = toolUpdates;
        this.onThinking = onThinking;
        this.answering = answering;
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
            Optional<HireRegistry.Question> asked = HireRegistry.shared().askLeadAbove(leadId, message.get());
            if (asked.isPresent()) {
                upward = asked;
                sentUpward = message.get();
            }
        }
        Optional<HireRegistry.Question> open = upward;
        // row 4: the quiet time counts from the moment this wait begins, so it starts afresh after each turn the lead is given, an interim report included
        long waitStart = clock.getAsLong();
        List<HireRegistry.Event> reports = List.of();
        Optional<String> answerStopped;
        HireRegistry.shared().nowWaiting();
        inbox.pausing(true);
        try {
            while (true) {
                // Phase 1b H4: a question put to the waiting lead is given an answer-only turn; the lead answers in its own words and
                // goes on waiting, its plan, its hires and their reports untouched
                answerStopped = AcpBrainSession.answerQuestions(brain, inbox, ceilings, stepsSoFar + AcpBrainSession.stepsOf(answering), answering,
                    onText, toolUpdates, onThinking);
                if (answerStopped.isPresent()) {
                    break;
                }
                reports = inbox.awaitWhileOut(
                    ceilings.wallClock() == null ? AcpBrainSession.DEATH_CHECK_MILLIS
                        : Math.min(ceilings.wallClock().toMillis(), AcpBrainSession.DEATH_CHECK_MILLIS),
                    () -> !brain.lost() && !HireRegistry.shared().runningNamesFor(leadId).isEmpty() && !inbox.hasQuestion()
                        && open.map(question -> !question.settled()).orElse(true) && clock.getAsLong() - waitStart < INTERIM_AFTER_MILLIS);
                if (!reports.isEmpty() || brain.lost() || !inbox.hasQuestion()) {
                    break;
                }
            }
        } finally {
            inbox.pausing(false);
            HireRegistry.shared().nowWorking();
        }
        // the answer of the lead above, once there is one, goes to this lead with its next turn, ahead of any report that came with it
        String fromAbove = fromAbove(upward);
        if (!fromAbove.isEmpty()) {
            upward = Optional.empty();
        }
        boolean nothingCame = reports.isEmpty() && fromAbove.isEmpty() && answerStopped.isEmpty() && !brain.lost();
        return new Result(reports, fromAbove, answerStopped, nothingCame ? interimSince(waitStart) : "");
    }

    /**
     * The interim report for a wait that began at {@code waitStart} and brought nothing: empty before ten quiet minutes have passed and when no hire of
     * this lead still runs, otherwise one line for each running hire with the facts the engine holds of it.
     */
    private String interimSince(long waitStart) {
        long quietMillis = clock.getAsLong() - waitStart;
        List<String> running = HireRegistry.shared().runningWithPlansFor(leadId);
        if (quietMillis < INTERIM_AFTER_MILLIS || running.isEmpty()) {
            return "";
        }
        List<String> lines = new java.util.ArrayList<>();
        for (String hire : running) {
            // runningWithPlansFor gives "name · seat (plan id)"; the plan id is the key of the hire's facts
            String planId = hire.substring(hire.lastIndexOf('(') + 1, hire.lastIndexOf(')'));
            java.util.StringJoiner facts = new java.util.StringJoiner("; ");
            HireRegistry.shared().factsOf(planId).ifPresent(held -> held.forEach((key, value) -> facts.add(key + ": " + value)));
            lines.add(hire + " — " + facts);
        }
        return interimText(lines, quietMillis / 60_000L);
    }

    /** The interim report: how long the hires have been quiet, and one line of facts for each. */
    static String interimText(List<String> hireLines, long quietMinutes) {
        return "[jawata] Interim report: your hire(s) are still working and have sent you nothing for " + quietMinutes + " minutes. Their facts now:\n"
            + String.join("\n", hireLines);
    }
}
