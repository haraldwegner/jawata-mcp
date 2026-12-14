package org.jawata.mcp.execution;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.jawata.core.host.HostProcesses;

/**
 * Times one prompt through a brain's own program, run after run (28h z93), so a lead can learn how fast a model answers without a shell: the
 * engine starts the program and asks it. Kept running, the program is started once before the first run and each run is timed from its
 * prompt; the conversation then carries the earlier runs, as a program kept running does. Otherwise each run starts a program of its own and
 * its start is part of its time. The brain is given no tools and may use none of its own.
 */
final class TimedProbe {

    private static final int MOST_RUNS = 20;
    private static final Duration LIMIT = Duration.ofSeconds(120);

    /** The one sentence of the test of a seat's model; the test on a program's command line sends the same one. */
    static final String MODEL_TEST_PROMPT = "Reply with the single word OK.";

    private TimedProbe() {
    }

    /**
     * The test of the model a seat names, made the way a hire goes (28h-bugfixes 2e W20c, ledger row 28hb-100): the program is started with
     * its agent protocol, a session is opened and moved to the model by the name the seat stores, the one sentence is sent, and the answer
     * says which models the program ran the turn on.
     *
     * <p>Why not the program's command line, which the test used before: the two are different programs with their own reading of a model's
     * short value. Measured 2026-12-14: Claude's adapter 0.106.0 lists "Fable 5.2" with the value {@code fable} and ran a session on it on
     * {@code claude-fable-5-2}; the installed command line 2.1.304 ran {@code --model fable} on {@code claude-fable-5-1}. A hire goes through
     * the adapter, so the test through the command line refused a choice whose hire would have run on exactly the chosen model.</p>
     *
     * <p>The session is asked to carry as little as its program allows ({@link AcpAdapter#modelTestOptions}) and is closed after its one
     * turn. It is no hire: it has no plan, no claims and no report.</p>
     *
     * @param program the program the registry names for the brain
     * @param brain   the brain, as a seat names it
     * @param model   the model the seat names, as a Brain list shows it; null or blank for the program's own
     * @return what the run showed: {@code ok} when the program answered, with the models it named for the turn (none for a program that
     *         names none); comparing those with the chosen model is the reader's
     */
    static BrainRoster.Probe modelTest(AcpBrainSession.Program program, String brain, String model) {
        long started = System.nanoTime();
        String login = SeatHire.Brain.named(brain).map(known -> known.program().login()).orElse("");
        Optional<String> asked = Optional.ofNullable(model).map(String::strip).filter(named -> !named.isEmpty());
        String why;
        try {
            AcpBrainSession.Conversation session = AcpBrainSession.Conversation.startForAModelTest(HostProcesses.system(), program,
                HireSite.in(AcpBrainSession.listingFolder()), HiredBrain.Ceilings.of(LIMIT), MODEL_TEST_PROMPT);
            try {
                if (!session.refusal().isEmpty()) {
                    why = session.refusal();
                } else if (asked.isPresent() && !session.selectModel(asked.get())) {
                    why = BrainRoster.labelOf(brain) + " offers no model \"" + asked.get() + "\" in its session.";
                } else {
                    Map<String, Object> row = timed(session, MODEL_TEST_PROMPT, 1, started);
                    String answer = row.get("answer") == null ? "" : row.get("answer").toString().strip();
                    Optional<String> error = Optional.ofNullable((String) row.get("error"))
                        .or(() -> answer.isEmpty() ? Optional.of("the program answered nothing") : Optional.empty());
                    return new BrainRoster.Probe(brain, asked, error.isEmpty(), Optional.of(answer).filter(said -> !said.isEmpty()),
                        session.modelsOfTurn(), Optional.ofNullable((Double) row.get("costUsd")), (Double) row.get("seconds"), error, login);
                }
            } finally {
                session.close();
            }
        } catch (FailedAfterStart failed) {
            why = BrainRoster.labelOf(brain) + "'s agent program failed after it had started: " + failed.getMessage();
        } catch (IOException notStarted) {
            why = BrainRoster.labelOf(brain) + "'s agent program could not be started: " + notStarted.getMessage();
        }
        return new BrainRoster.Probe(brain, asked, false, Optional.empty(), List.of(), Optional.empty(), (System.nanoTime() - started) / 1e9,
            Optional.of(why), login);
    }

    /**
     * One row per run, in order: {@code run}, {@code seconds}, {@code secondsToFirstText}, {@code answer}, {@code outputTokens},
     * {@code thinkingTokens} and {@code costUsd}, each of the last three null when the brain published no figure, and {@code error} when the
     * run did not answer.
     */
    static List<Map<String, Object>> run(AcpBrainSession.Program program, String model, String prompt, int repeat, boolean keepRunning) throws IOException {
        if (repeat < 1 || repeat > MOST_RUNS) {
            throw new IllegalArgumentException("repeat must be 1 to " + MOST_RUNS + ", not " + repeat);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        AcpBrainSession.Conversation kept = keepRunning ? open(program, model) : null;
        // 28h z165: a program reports what its session has cost so far, so a run of a kept program costs the total after it less the total
        // before it, and none where either figure is missing.
        Double spentBefore = 0.0;
        try {
            for (int run = 1; run <= repeat; run++) {
                long started = System.nanoTime();
                AcpBrainSession.Conversation session = kept != null ? kept : open(program, model);
                try {
                    Map<String, Object> row = timed(session, prompt, run, started);
                    if (kept != null) {
                        Double total = (Double) row.get("costUsd");
                        row.put("costUsd", total == null || spentBefore == null ? null : total - spentBefore);
                        spentBefore = total;
                    }
                    rows.add(row);
                } finally {
                    if (kept == null) {
                        session.close();
                    }
                }
            }
        } finally {
            if (kept != null) {
                kept.close();
            }
        }
        return rows;
    }

    private static AcpBrainSession.Conversation open(AcpBrainSession.Program program, String model) throws IOException {
        AcpBrainSession.Conversation session = AcpBrainSession.Conversation.start(HostProcesses.system(), program,
            HireSite.in(AcpBrainSession.listingFolder()), null, List.of(), Optional.empty(), HiredBrain.Ceilings.of(LIMIT),
            AcpBrainSession.OwnTools.WITHHELD);
        if (model != null && !model.isBlank() && !session.selectModel(model)) {
            session.close();
            throw new IllegalArgumentException("the brain offers no model \"" + model + "\"");
        }
        return session;
    }

    /**
     * A run that failed after its program had started (28h-bugfixes K9, z169). It is told apart from a program that could not be started,
     * which is what every failure of a timed run was called before: a kept program that had died was reported as "could not be started".
     */
    static final class FailedAfterStart extends IOException {

        private static final long serialVersionUID = 1L;

        FailedAfterStart(IOException cause) {
            super(cause.getMessage(), cause);
        }
    }

    private static Map<String, Object> timed(AcpBrainSession.Conversation session, String prompt, int run, long started) throws FailedAfterStart {
        AtomicLong firstText = new AtomicLong();
        HiredBrain.Outcome outcome;
        try {
            outcome = session.prompt(prompt, List.of(), HiredBrain.Ceilings.of(LIMIT),
                text -> firstText.compareAndSet(0, System.nanoTime()), update -> { }, update -> { });
        } catch (IOException failed) {
            throw new FailedAfterStart(failed);
        }
        long ended = System.nanoTime();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("run", run);
        row.put("seconds", (ended - started) / 1e9);
        row.put("secondsToFirstText", firstText.get() == 0 ? null : (firstText.get() - started) / 1e9);
        row.put("answer", outcome.text());
        row.put("outputTokens", outcome.tokens().map(TokenUsage::output).orElse(null));
        // A brain that reports no thinking part is not a brain that did no thinking: zero is not published as a figure.
        row.put("thinkingTokens", outcome.tokens().map(TokenUsage::reasoning).filter(tokens -> tokens > 0).orElse(null));
        row.put("costUsd", outcome.costUsd().isPresent() ? outcome.costUsd().getAsDouble() : null);
        if (outcome.stoppedBy().isPresent() || outcome.timedOut()) {
            row.put("error", outcome.stoppedBy().orElse("the run passed " + LIMIT.toSeconds() + " seconds"));
        } else if (session.endedUnanswered()) {
            // 28h-bugfixes K9 (z169): a program that ended under the prompt left a row with no error, which read as a run that answered.
            row.put("error", "the program ended after it had started, before it answered the prompt"
                + (outcome.exitCode().isPresent() ? ", with exit status " + outcome.exitCode().getAsInt() : "")
                + (outcome.stderrTail().isBlank() ? "" : "; it last wrote: " + outcome.stderrTail().strip()));
        }
        return row;
    }
}
