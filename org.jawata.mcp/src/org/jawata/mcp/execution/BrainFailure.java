package org.jawata.mcp.execution;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A failure of an agent program's own turn, said to the person in plain words (28h-bugfixes 2e W18, D13 item 7, row 28hb-250). His words:
 * <i>"the point is that we should get a better answer in our display that just resource exhausted"</i>. The Btw panel had answered two
 * questions with nothing but {@code Error: RetriableError: [resource_exhausted] Error}, which is Cursor's agent's own text passed through;
 * Cursor itself showed the same refusal as "High Load ... switch to Auto, another model, or try again in a few moments".
 *
 * <p>The engine is where a brain's failure is relayed and where its program and model are known, so the sentence is made here and every
 * display shows what the engine says: the side panel, the consult, the main conversation, and the card and report of a failed hire. The
 * sentence names the program and the model, says what the failure means where that is known, gives the ways out, and quotes the
 * program's own words, so nothing the program said is lost.</p>
 *
 * <p>A failure arrives in one of two forms, and both are read: as the error a program answers its prompt with ({@link #ofError}), and as
 * an answer that is nothing but the program's own error line ({@link #ofAnswer}). Which of the two Cursor's agent uses for a refused
 * request was not measured (the refusal came from load on Cursor's side and could not be called up again).</p>
 *
 * @param said    the program's own words
 * @param meaning what they mean, where that is known
 */
public record BrainFailure(String said, Meaning meaning) {

    /** What a program's failure means, in words a person can act on; {@link #NOT_KNOWN} has none and the program's words are quoted alone. */
    public enum Meaning {
        /** The provider refused the request: at Cursor this text stood for high load on the chosen model; elsewhere it also stands for a limit. */
        TURNED_AWAY("its provider turned the request away, which means the model is under high load right now or a usage limit of the account is reached",
            "Try again in a moment, choose another model, or choose another agent for this role on the Seats page."),
        /** The program could not reach its own service. */
        NO_CONNECTION("the program lost the connection to its own service",
            "Try again in a moment, or choose another agent for this role on the Seats page."),
        /** A failure whose text says nothing this table knows. */
        NOT_KNOWN("", "Try again, choose another model, or choose another agent for this role on the Seats page.");

        private final String words;
        private final String waysOut;

        Meaning(String words, String waysOut) {
            this.words = words;
            this.waysOut = waysOut;
        }
    }

    /** A program's own error line as its whole answer: an optional "Error: ", a name that ends in "Error", and a code in square brackets. */
    private static final Pattern ERROR_LINE = Pattern.compile("^(?:Error: )?[A-Za-z]*Error: \\[[a-z_]+\\].*$");

    /**
     * The failure a program answered its prompt with: the message of the error. None when the program gave no message, which is a
     * program that ended and not one that said why.
     *
     * @param message the message of the error the prompt was answered with; null or blank when there was none
     */
    public static Optional<BrainFailure> ofError(String message) {
        if (message == null || message.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new BrainFailure(message.strip(), meaningOf(message)));
    }

    /**
     * The failure a program wrote as its answer: only when the whole answer is one line and that line is the program's error line. An
     * answer that speaks about such a line, or quotes it among other text, is an answer.
     *
     * @param answer everything the program said in the turn
     */
    public static Optional<BrainFailure> ofAnswer(String answer) {
        String whole = answer == null ? "" : answer.strip();
        if (whole.isEmpty() || whole.contains("\n") || !ERROR_LINE.matcher(whole).matches()) {
            return Optional.empty();
        }
        return Optional.of(new BrainFailure(whole, meaningOf(whole)));
    }

    private static Meaning meaningOf(String said) {
        String lower = said.toLowerCase(Locale.ROOT);
        if (lower.contains("resource_exhausted")) {
            return Meaning.TURNED_AWAY;
        }
        if (lower.contains("connection lost") || lower.contains("[unavailable]")) {
            return Meaning.NO_CONNECTION;
        }
        return Meaning.NOT_KNOWN;
    }

    /**
     * The sentence for the person: who did not answer, what that means, the ways out, and the program's own words.
     *
     * @param program the program's name as a seat names it ({@code cursor}); empty when it is not known
     * @param model   the name of the model the session is on, when the program offers models
     */
    public String sentence(String program, Optional<String> model) {
        String who = (program == null || program.isBlank() ? "The agent program" : BrainRoster.labelOf(program))
            + model.filter(name -> !name.isBlank()).map(name -> " (model " + name + ")").orElse("");
        String quoted = "\"" + said + "\"";
        if (meaning == Meaning.NOT_KNOWN) {
            return who + " did not answer and gave this reason: " + quoted + ". " + meaning.waysOut;
        }
        return who + " did not answer: " + meaning.words + ". " + meaning.waysOut + " The program's own words: " + quoted + ".";
    }
}
