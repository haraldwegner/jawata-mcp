package org.jawata.mcp.learn;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which decisions of a sprint's spec a line of its plan names (28h-bugfixes 2e W17, D13 item 6: every signed decision has an owner in the
 * plan before building starts). A decision the person signed and no step carries is work that will not be done, and nothing in a plan
 * shows it: its steps are numbered and each has a check. This reads both texts and lists the decisions no line of the plan names.
 *
 * <p>A decision is a paragraph of the spec that opens with a bold {@code D} and a number, with a letter after it where the spec numbers so:
 * {@code **D13 Stage 2e ...}, {@code **D6a ...}. A line of the plan names it when it holds that id as a word of its own, so {@code D1}
 * is not named by a line that speaks of {@code D13}. What a line says about the decision is not judged: the reading finds a decision
 * nobody wrote down, not one that is written down and badly planned.</p>
 */
public final class DecisionOwners {

    private static final Pattern DECISION = Pattern.compile("^\\*\\*(D\\d+[a-z]?)\\b(.*)$");

    /** How many of the plan's lines that name a decision are given with it; the count is always the whole. */
    private static final int LINES_SHOWN = 5;

    private DecisionOwners() {
    }

    /**
     * One decision of the spec.
     *
     * @param id        its id, as the spec writes it ({@code D13}, {@code D6a})
     * @param title     the words its paragraph opens with, after the id
     * @param specLine  the line of the spec it opens on, counted from 1
     * @param named     how many lines of the plan name it
     * @param planLines the first of those lines, counted from 1
     */
    public record Decision(String id, String title, int specLine, int named, List<Integer> planLines) {

        /** Whether a line of the plan names it. */
        public boolean owned() {
            return named > 0;
        }
    }

    /**
     * The decisions of a spec, in its order, each with the lines of the plan that name it.
     *
     * @param spec the spec's text
     * @param plan the plan's text
     */
    public static List<Decision> of(String spec, String plan) {
        String[] planLines = plan == null ? new String[0] : plan.split("\\R", -1);
        List<Decision> decisions = new ArrayList<>();
        String[] specLines = spec == null ? new String[0] : spec.split("\\R", -1);
        for (int i = 0; i < specLines.length; i++) {
            Matcher opens = DECISION.matcher(specLines[i]);
            if (!opens.matches()) {
                continue;
            }
            String id = opens.group(1);
            Pattern asAWord = Pattern.compile("(?<![A-Za-z0-9])" + Pattern.quote(id) + "(?![A-Za-z0-9])");
            List<Integer> naming = new ArrayList<>();
            for (int line = 0; line < planLines.length; line++) {
                if (asAWord.matcher(planLines[line]).find()) {
                    naming.add(line + 1);
                }
            }
            decisions.add(new Decision(id, titleOf(opens.group(2)), i + 1, naming.size(),
                List.copyOf(naming.subList(0, Math.min(LINES_SHOWN, naming.size())))));
        }
        return decisions;
    }

    /** The opening words of a decision: up to the end of its bold part or of its first sentence, and no longer than a line of a table holds. */
    private static String titleOf(String afterTheId) {
        String text = afterTheId.strip();
        int bold = text.indexOf("**");
        if (bold >= 0) {
            text = text.substring(0, bold);
        }
        text = text.replaceAll("[\\s:.]+$", "").strip();
        return text.length() > 120 ? text.substring(0, 117) + "..." : text;
    }
}
