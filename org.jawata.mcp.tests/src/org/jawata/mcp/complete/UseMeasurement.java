package org.jawata.mcp.complete;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Measures the three uses of word completion on the check part: the word being typed, the next word, and the phrase.
 * A word-use popup is shown only when the wanted word would save at least N keys at its rank; a popup is then taken.
 */
public final class UseMeasurement {

    private static final Pattern WORD = Pattern.compile("\\p{L}+(?:'\\p{L}+)*");

    private UseMeasurement() {
    }

    public record Figures(int allKeys, int savedKeys, int savableKeys, int shown, int taken) {
        public double allKeysPercent() {
            return allKeys == 0 ? 0.0 : 100.0 * savedKeys / allKeys;
        }

        public double savableKeysPercent() {
            return savableKeys == 0 ? 0.0 : 100.0 * savedKeys / savableKeys;
        }

        public double shownNotTakenPercent() {
            return shown == 0 ? 0.0 : 100.0 * (shown - taken) / shown;
        }
    }

    /** The word being typed: a candidate list at 1 or more typed letters of each word. */
    public static Figures word(Suggester suggester, List<String> messages, int limit, int n) {
        return typedUse(suggester, messages, limit, n, true);
    }

    /** The next word: a candidate list at the start of each word, where no letter is typed yet. */
    public static Figures nextWord(Suggester suggester, List<String> messages, int limit, int n) {
        return typedUse(suggester, messages, limit, n, false);
    }

    /** The phrase: at the start of each word the suggester's phrase, shown at or above the threshold and taken when all its words match. */
    public static Figures phrase(Suggester suggester, List<String> messages, double threshold) {
        int allKeys = 0;
        int saved = 0;
        int savable = 0;
        int shown = 0;
        int taken = 0;
        for (String message : messages) {
            allKeys += message.length();
            List<String> texts = new ArrayList<>();
            List<Integer> starts = new ArrayList<>();
            Matcher match = WORD.matcher(message);
            while (match.find()) {
                texts.add(match.group());
                starts.add(match.start());
                savable += match.group().length() - 1;
            }
            int i = 0;
            while (i < texts.size()) {
                Suggester.Phrase phrase = suggester.phrase(message.substring(0, starts.get(i)));
                if (phrase != null && !phrase.words().isEmpty() && phrase.confidence() >= threshold) {
                    shown++;
                    int size = phrase.words().size();
                    if (phraseMatches(phrase.words(), texts, i)) {
                        taken++;
                        int gain = String.join(" ", phrase.words()).length() - 1;
                        if (gain > 0) {
                            saved += gain;
                        }
                        i += size;
                        continue;
                    }
                }
                i++;
            }
        }
        return new Figures(allKeys, saved, savable, shown, taken);
    }

    /** The N of the popup: the largest N in 1..4 whose keys saved are at least 95 percent of the keys saved at N=1. */
    public static int chooseN(int[] savedAtN) {
        int best = 1;
        for (int n = 1; n <= 4; n++) {
            if (100L * savedAtN[n - 1] >= 95L * savedAtN[0]) {
                best = n;
            }
        }
        return best;
    }

    /** The phrase threshold: the one with the largest keys saved minus phrases shown and not taken; ties go to the larger. */
    public static double chooseThreshold(double[] thresholds, int[] saved, int[] wrong) {
        double best = thresholds[0];
        int bestScore = saved[0] - wrong[0];
        for (int i = 1; i < thresholds.length; i++) {
            int score = saved[i] - wrong[i];
            if (score >= bestScore) {
                bestScore = score;
                best = thresholds[i];
            }
        }
        return best;
    }

    /** Tunes N and the threshold on the tune messages, measures the check messages, and returns the report lines. */
    public static List<String> run(Path tune, Path check, Path names, Dictionary dictionary, int limit) {
        List<String> tuneMessages = ReplayHarness.readMessages(tune);
        List<String> checkMessages = ReplayHarness.readMessages(check);
        Suggester suggester = Suggester.of(wiredWords(tuneMessages, readNames(names), dictionary));

        int[] savedAtN = new int[4];
        for (int n = 1; n <= 4; n++) {
            savedAtN[n - 1] = word(suggester, tuneMessages, limit, n).savedKeys()
                + nextWord(suggester, tuneMessages, limit, n).savedKeys();
        }
        int bestN = chooseN(savedAtN);

        double[] grid = {0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9};
        int[] saved = new int[grid.length];
        int[] wrong = new int[grid.length];
        for (int i = 0; i < grid.length; i++) {
            Figures f = phrase(suggester, tuneMessages, grid[i]);
            saved[i] = f.savedKeys();
            wrong[i] = f.shown() - f.taken();
        }
        double threshold = chooseThreshold(grid, saved, wrong);

        List<String> lines = new ArrayList<>();
        lines.add("N " + bestN);
        lines.add("LIMIT " + limit);
        lines.add(String.format(Locale.ROOT, "PHRASE-THRESHOLD %.1f", threshold));
        lines.add(figureLine("word", word(suggester, checkMessages, limit, bestN)));
        lines.add(figureLine("nextword", nextWord(suggester, checkMessages, limit, bestN)));
        lines.add(figureLine("phrase", phrase(suggester, checkMessages, threshold)));
        return List.copyOf(lines);
    }

    public static void main(String[] args) {
        if (args.length < 3) {
            throw new IllegalArgumentException(
                "usage: UseMeasurement <tune.jsonl> <check.jsonl> <names.txt>; got " + args.length + " argument(s)");
        }
        for (String line : run(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), Dictionary.bundled(), 3)) {
            System.out.println(line);
        }
    }

    private static Figures typedUse(Suggester suggester, List<String> messages, int limit, int n, boolean typedLetters) {
        int allKeys = 0;
        int saved = 0;
        int savable = 0;
        int shown = 0;
        int taken = 0;
        for (String message : messages) {
            allKeys += message.length();
            Matcher match = WORD.matcher(message);
            while (match.find()) {
                String text = match.group();
                int start = match.start();
                savable += text.length() - 1;
                String wanted = text.toLowerCase(Locale.ROOT);
                int from = typedLetters ? 1 : 0;
                int to = typedLetters ? text.length() - 1 : 0;
                for (int t = from; t <= to; t++) {
                    String before = message.substring(0, start + t);
                    List<String> offered = suggester.candidates(before, text.substring(0, t), limit);
                    boolean anyShown = false;
                    int wantedSaving = -1;
                    for (int i = 0; i < offered.size(); i++) {
                        int own = (offered.get(i).length() - t) - (i + 1);
                        if (own >= n) {
                            anyShown = true;
                            if (offered.get(i).toLowerCase(Locale.ROOT).equals(wanted)) {
                                wantedSaving = own;
                            }
                        }
                    }
                    if (!anyShown) {
                        continue;
                    }
                    shown++;
                    if (wantedSaving >= n) {
                        taken++;
                        saved += wantedSaving;
                        break;
                    }
                }
            }
        }
        return new Figures(allKeys, saved, savable, shown, taken);
    }

    private static int rankOf(List<String> offered, String wanted) {
        for (int i = 0; i < offered.size(); i++) {
            if (offered.get(i).toLowerCase(Locale.ROOT).equals(wanted)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean phraseMatches(List<String> phrase, List<String> texts, int from) {
        if (from + phrase.size() > texts.size()) {
            return false;
        }
        for (int j = 0; j < phrase.size(); j++) {
            if (!texts.get(from + j).toLowerCase(Locale.ROOT).equals(phrase.get(j).toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    private static String figureLine(String label, Figures f) {
        return String.format(Locale.ROOT,
            "FIGURES list %s | all-keys %.2f%% | savable-keys %.2f%% | shown-not-taken %.2f%%",
            label, f.allKeysPercent(), f.savableKeysPercent(), f.shownNotTakenPercent());
    }

    private static NextWords wiredWords(List<String> tuneMessages, List<String> nameList, Dictionary dictionary) {
        NameFeed feed = new NameFeed() {
            @Override
            public Iterable<String> names() {
                return List.copyOf(nameList);
            }

            @Override
            public long generation() {
                return 1;
            }
        };
        HisMessages his = new HisMessages() {
            @Override
            public Iterable<String> messages() {
                return List.copyOf(tuneMessages);
            }

            @Override
            public long generation() {
                return 1;
            }
        };
        ProjectNames known = new ProjectNames(feed);
        return new NextWords(List.<WordSource>of(new HisWordCounts(his), known, RankedWords.bundled()), known, dictionary);
    }

    private static List<String> readNames(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("the names file cannot be read: " + file, e);
        }
        List<String> names = new ArrayList<>();
        for (String line : lines) {
            if (!line.isBlank()) {
                names.add(line.strip());
            }
        }
        return names;
    }
}
