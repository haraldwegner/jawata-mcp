package org.jawata.mcp.complete;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The typo rules at the space after a typed word (step 3.6 W29), ported from the measured replay (TypoWords and
 * TypoReplay of the typo evidence). Rule one changes an unknown word to the one known word one keystroke away when
 * that word is common in his messages. Rule two changes a known word to a one-keystroke neighbour when the model
 * makes the neighbour at least {@link #THRESHOLD} times more likely. Project names are never changed; a word is
 * checked only when it is made of letters.
 */
public final class TypoCorrection {

    /** The change of a known word needs the model to make the neighbour this many times more likely. */
    public static final int THRESHOLD = 10000;

    /** The least count in his messages of a word for rule one, and the count that makes a word known. */
    private static final int MIN_COUNT = 3;

    /** A word of letters, with apostrophes only between letters (the same form as HisWordCounts). */
    private static final Pattern WORD = Pattern.compile("\\p{L}+(?:'\\p{L}+)*");

    /** The letters a keystroke can add or change to. */
    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyz";

    /** The scores of the model that rule two reads: first and second token probabilities of a word. */
    public interface Scorer {
        /** The first token piece of a word. */
        String firstPiece(String word);

        /** Whether the word has a second token. */
        boolean hasSecondPiece(String word);

        /** The probability of the word's first token after the context. */
        double firstProbability(String context, String word);

        /** The probability of the word's second token after the context and the first token. */
        double secondProbability(String context, String word);
    }

    private final Predicate<String> bundled;
    private final Map<String, Integer> counts;
    private final Predicate<String> projects;
    private int extraSteps;

    /**
     * Creates the rules over the known words, his counts and the project names.
     *
     * @param dictionary the bundled words
     * @param counts his counts of words, lower-cased
     * @param projectNames the project names, compared ignoring case
     */
    public TypoCorrection(Set<String> dictionary, Map<String, Integer> counts, Set<String> projectNames) {
        this(lowerCased(dictionary)::contains, counts, lowerCased(projectNames)::contains);
    }

    /**
     * Creates the rules over predicates, for a holder of the bundled words and of the project names that answers for
     * itself. The bundled predicate is given lower-cased words; the project-name predicate compares ignoring case.
     *
     * @param bundled whether a lower-cased word is in the bundled dictionary
     * @param counts his counts of words, lower-cased
     * @param projectName whether a word is a project name, compared ignoring case
     */
    public TypoCorrection(Predicate<String> bundled, Map<String, Integer> counts, Predicate<String> projectName) {
        this.bundled = bundled;
        this.counts = counts;
        this.projects = projectName;
    }

    /**
     * The word to use at the space after a typed word.
     *
     * @param typed the word as typed
     * @param textBefore the text before the word
     * @param scorer the model's scores, or null when no model is loaded (rule two is then not applied)
     * @return the replacement, or typed when nothing changes
     */
    public String correct(String typed, String textBefore, Scorer scorer) {
        if (typed == null || !WORD.matcher(typed).matches()) {
            return typed;
        }
        String lower = typed.toLowerCase(Locale.ROOT);
        if (projects.test(lower)) {
            return typed;
        }
        if (!known(lower)) {
            return ruleOne(typed, lower);
        }
        if (scorer == null) {
            return typed;
        }
        return ruleTwo(typed, textBefore, scorer);
    }

    /**
     * The extra model steps rule two has taken so far.
     *
     * @return the count
     */
    public int extraModelSteps() {
        return extraSteps;
    }

    /** The lower-cased words of a collection, as a set. */
    private static Set<String> lowerCased(Set<String> words) {
        Set<String> out = new HashSet<>();
        for (String w : words) {
            out.add(w.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** Whether a lower-cased word is known: in the bundled dictionary or typed at least three times by him. */
    private boolean known(String lower) {
        return bundled.test(lower) || counts.getOrDefault(lower, 0) >= MIN_COUNT;
    }

    /** Rule one: the one known neighbour of an unknown word, when it is common in his messages. */
    private String ruleOne(String typed, String lower) {
        List<String> near = new ArrayList<>();
        for (String s : knownNeighbours(lower)) {
            if (counts.getOrDefault(s, 0) >= MIN_COUNT) {
                near.add(s);
            }
        }
        if (near.size() != 1) {
            return typed;
        }
        return caseLike(typed, near.get(0));
    }

    /**
     * Rule two: the known neighbour the model makes at least THRESHOLD times more likely. A candidate sharing the
     * typed word's first piece is decided by the second pieces, which costs one extra model step; a candidate whose
     * second piece is missing is undecided.
     */
    private String ruleTwo(String typed, String textBefore, Scorer scorer) {
        String basePiece = scorer.firstPiece(typed);
        double baseFirst = scorer.firstProbability(textBefore, typed);
        double baseSecond = scorer.hasSecondPiece(typed) ? scorer.secondProbability(textBefore, typed) : 0;
        String best = null;
        double bestRatio = 0;
        boolean stepTaken = false;
        for (String c : knownNeighbours(typed.toLowerCase(Locale.ROOT))) {
            String cs = caseLike(typed, c);
            double ratio;
            if (!scorer.firstPiece(cs).equals(basePiece)) {
                ratio = quotient(scorer.firstProbability(textBefore, cs), baseFirst);
            } else {
                if (!stepTaken) {
                    extraSteps++;
                    stepTaken = true;
                }
                if (!scorer.hasSecondPiece(cs) || !scorer.hasSecondPiece(typed)) {
                    continue;
                }
                ratio = quotient(scorer.secondProbability(textBefore, cs), baseSecond);
            }
            if (Double.isNaN(ratio)) {
                continue;
            }
            if (best == null || ratio > bestRatio) {
                best = cs;
                bestRatio = ratio;
            }
        }
        if (best != null && bestRatio >= THRESHOLD) {
            return best;
        }
        return typed;
    }

    /** The known one-keystroke neighbours of a lower-cased word, in neighbour order, excluding project names. */
    private List<String> knownNeighbours(String lower) {
        List<String> out = new ArrayList<>();
        for (String s : neighbours(lower)) {
            if (known(s) && !projects.test(s)) {
                out.add(s);
            }
        }
        return out;
    }

    /** The word forms one keystroke away: swaps, insertions, deletions and replacements; the word itself is left out. */
    private static Set<String> neighbours(String word) {
        Set<String> out = new LinkedHashSet<>();
        int n = word.length();
        for (int i = 0; i + 1 < n; i++) {
            if (word.charAt(i) != word.charAt(i + 1)) {
                out.add(word.substring(0, i) + word.charAt(i + 1) + word.charAt(i) + word.substring(i + 2));
            }
        }
        for (int i = 0; i <= n; i++) {
            for (char c : LETTERS.toCharArray()) {
                out.add(word.substring(0, i) + c + word.substring(i));
            }
        }
        for (int i = 0; i < n; i++) {
            out.add(word.substring(0, i) + word.substring(i + 1));
        }
        for (int i = 0; i < n; i++) {
            for (char c : LETTERS.toCharArray()) {
                if (c != word.charAt(i)) {
                    out.add(word.substring(0, i) + c + word.substring(i + 1));
                }
            }
        }
        out.remove(word);
        out.removeIf(s -> !WORD.matcher(s).matches());
        return out;
    }

    /** The candidate's probability over the base's; a base of probability 0 gives 1e12 for any candidate probability. */
    private static double quotient(double candidate, double base) {
        if (base <= 0) {
            return candidate > 0 ? 1.0e12 : 0.0;
        }
        return candidate / base;
    }

    /**
     * The word in the letter case of the typed surface: an all-capitals surface of two or more letters upper-cases
     * the word; a capital first letter with lower-case rest capitalises it; anything else keeps the word.
     */
    private static String caseLike(String surface, String word) {
        int letters = 0;
        boolean allUpper = true;
        for (char ch : surface.toCharArray()) {
            if (Character.isLetter(ch)) {
                letters++;
                if (!Character.isUpperCase(ch)) {
                    allUpper = false;
                }
            }
        }
        if (letters >= 2 && allUpper) {
            return word.toUpperCase(Locale.ROOT);
        }
        boolean restAllUpper = true;
        for (char ch : surface.substring(Math.min(1, surface.length())).toCharArray()) {
            if (Character.isLetter(ch) && !Character.isUpperCase(ch)) {
                restAllUpper = false;
            }
        }
        if (!surface.isEmpty() && Character.isUpperCase(surface.charAt(0)) && !restAllUpper) {
            return Character.toUpperCase(word.charAt(0)) + word.substring(1);
        }
        return word;
    }
}
