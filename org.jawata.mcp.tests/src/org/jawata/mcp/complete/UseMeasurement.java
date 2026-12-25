package org.jawata.mcp.complete;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;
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
        Pace pace = Pace.current();
        for (int m = 0; m < messages.size(); m++) {
            if (pace.beforeMessage(m, messages.size())) {
                break;
            }
            String message = messages.get(m);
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
        pace.finish(messages.size(), messages.size());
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

    /** The answers of the suggester to one question are remembered up to this many entries per kind of question. */
    private static final int MEMO_ENTRIES = 500_000;
    private static final String PARTIAL = " PARTIAL";

    /** A message longer than this many characters is measured on its first MESSAGE_LIMIT characters only; a surrogate pair is never split. */
    private static final int MESSAGE_LIMIT = 2000;

    /** The messages with each one longer than MESSAGE_LIMIT cut to its first MESSAGE_LIMIT characters. */
    private static List<String> capped(List<String> messages) {
        List<String> out = new ArrayList<>(messages.size());
        for (String message : messages) {
            out.add(message.length() > MESSAGE_LIMIT ? cut(message) : message);
        }
        return out;
    }

    /** The first MESSAGE_LIMIT characters of a message, one character fewer when the cut would split a surrogate pair. */
    private static String cut(String message) {
        int end = MESSAGE_LIMIT;
        if (Character.isHighSurrogate(message.charAt(end - 1))) {
            end--;
        }
        return message.substring(0, end);
    }

    /** The number of messages of both files that are longer than MESSAGE_LIMIT characters. */
    private static int countLonger(Path tune, Path check) {
        int count = 0;
        for (String message : ReplayHarness.readMessages(tune)) {
            if (message.length() > MESSAGE_LIMIT) {
                count++;
            }
        }
        for (String message : ReplayHarness.readMessages(check)) {
            if (message.length() > MESSAGE_LIMIT) {
                count++;
            }
        }
        return count;
    }

    /** The report with its TRUNCATED line added as the last line when count is above 0; the line ends in PARTIAL when the report is interrupted. */
    private static List<String> withTruncated(List<String> report, int count) {
        if (count == 0) {
            return report;
        }
        boolean partial = report.stream().anyMatch(line -> line.endsWith(PARTIAL));
        List<String> out = new ArrayList<>(report);
        out.add("TRUNCATED " + count + " messages longer than " + MESSAGE_LIMIT + " characters" + (partial ? PARTIAL : ""));
        return out;
    }

    /** Tunes N and the threshold on the tune messages, measures the check messages, and returns the report lines. */
    public static List<String> run(Path tune, Path check, Path names, Dictionary dictionary, int limit) {
        return run(tune, check, names, dictionary, limit, null, 0, System::nanoTime);
    }

    /**
     * The report of {@link #run(Path, Path, Path, Dictionary, int)}, with progress and a time limit. With a progress
     * stream, a PROGRESS line is printed after every 500 messages of a pass and at its end; a null stream prints nothing.
     * With limitSeconds above 0, the run stops before the next message once that many whole seconds have passed on the
     * clock since the start; it then returns the lines already complete and the figures of the interrupted pass, each
     * line ending in PARTIAL. A limit of 0 or less means no limit. A message longer than MESSAGE_LIMIT characters is measured
     * on its first MESSAGE_LIMIT characters only; when any message was cut, the report ends with the line
     * {@code TRUNCATED <n> messages longer than 2000 characters} (ending in PARTIAL when the report is interrupted).
     */
    public static List<String> run(Path tune, Path check, Path names, Dictionary dictionary, int limit,
            PrintStream progress, long limitSeconds, LongSupplier nanoClock) {
        return withTruncated(measure(tune, check, names, dictionary, limit, progress, limitSeconds, nanoClock),
            countLonger(tune, check));
    }

    /** The report of {@link #run(Path, Path, Path, Dictionary, int, PrintStream, long, LongSupplier)} without its TRUNCATED line. */
    private static List<String> measure(Path tune, Path check, Path names, Dictionary dictionary, int limit,
            PrintStream progress, long limitSeconds, LongSupplier nanoClock) {
        Pace pace = new Pace(progress, nanoClock, limitSeconds);
        Pace.install(pace);
        try {
        List<String> tuneMessages = capped(ReplayHarness.readMessages(tune));
        List<String> checkMessages = capped(ReplayHarness.readMessages(check));
        Remembering memo = new Remembering(Suggester.of(wiredWords(tuneMessages, readNames(names), dictionary)), MEMO_ENTRIES);
        Suggester suggester = memo;

            List<String> complete = new ArrayList<>();
            int[] savedAtN = new int[4];
            for (int n = 1; n <= 4; n++) {
                pace.begin("tune-word-n" + n);
                Figures w = word(suggester, tuneMessages, limit, n);
                if (pace.stopped()) {
                    return interrupted(limit, complete, pace.pass(), w);
                }
                pace.begin("tune-nextword-n" + n);
                Figures nw = nextWord(suggester, tuneMessages, limit, n);
                if (pace.stopped()) {
                    return interrupted(limit, complete, pace.pass(), nw);
                }
                savedAtN[n - 1] = w.savedKeys() + nw.savedKeys();
            }
            int bestN = chooseN(savedAtN);
            complete.add("N " + bestN);

            double[] grid = {0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9};
            int[] saved = new int[grid.length];
            int[] wrong = new int[grid.length];
            for (int i = 0; i < grid.length; i++) {
                pace.begin(String.format(Locale.ROOT, "tune-phrase-t%.1f", grid[i]));
                Figures f = phrase(suggester, tuneMessages, grid[i]);
                if (pace.stopped()) {
                    return interrupted(limit, complete, pace.pass(), f);
                }
                saved[i] = f.savedKeys();
                wrong[i] = f.shown() - f.taken();
            }
            double threshold = chooseThreshold(grid, saved, wrong);
            complete.add(String.format(Locale.ROOT, "PHRASE-THRESHOLD %.1f", threshold));

            memo.forget();
            pace.begin("check-word");
            Figures cw = word(suggester, checkMessages, limit, bestN);
            if (pace.stopped()) {
                return interrupted(limit, complete, pace.pass(), cw);
            }
            complete.add(figureLine("word", cw));
            pace.begin("check-nextword");
            Figures cn = nextWord(suggester, checkMessages, limit, bestN);
            if (pace.stopped()) {
                return interrupted(limit, complete, pace.pass(), cn);
            }
            complete.add(figureLine("nextword", cn));
            pace.begin("check-phrase");
            Figures cp = phrase(suggester, checkMessages, threshold);
            if (pace.stopped()) {
                return interrupted(limit, complete, pace.pass(), cp);
            }
            complete.add(figureLine("phrase", cp));
            List<String> lines = new ArrayList<>(complete);
            lines.add(1, "LIMIT " + limit);
            return List.copyOf(lines);
        } finally {
            Pace.uninstall();
        }
    }

    /**
     * Runs the measurement on the three files and prints the report. The optional fourth argument is a time limit in whole
     * seconds; with none the run has no limit. Progress lines go to standard output.
     */
    public static void main(String[] args) {
        if (args.length < 3) {
            throw new IllegalArgumentException("usage: UseMeasurement <tune.jsonl> <check.jsonl> <names.txt> [limit-seconds];"
                + " got " + args.length + " argument(s)");
        }
        long limitSeconds = 0;
        if (args.length == 4) {
            try {
                limitSeconds = Long.parseLong(args[3]);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("the time limit is not a whole number of seconds: " + args[3], e);
            }
        }
        for (String line : run(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), Dictionary.bundled(), 3,
                System.out, limitSeconds, System::nanoTime)) {
            System.out.println(line);
        }
    }

    /** A suggester that answers as the inner one does and remembers each answer; see {@link Remembering}. */
    static Suggester cached(Suggester inner, int maxEntries) {
        return new Remembering(inner, maxEntries);
    }

    /** The partial report: LIMIT first, then the complete lines, then the figures of the interrupted pass; each ends in PARTIAL. */
    private static List<String> interrupted(int limit, List<String> complete, String pass, Figures figures) {
        List<String> lines = new ArrayList<>();
        lines.add("LIMIT " + limit + PARTIAL);
        for (String line : complete) {
            lines.add(line + PARTIAL);
        }
        lines.add(figureLine(pass, figures) + PARTIAL);
        return List.copyOf(lines);
    }

    /** The progress lines, the time limit and the stop of one run; the run installs its pace for the passes it calls. */
    static final class Pace {
        private static final ThreadLocal<Pace> CURRENT = ThreadLocal.withInitial(Pace::unlimited);
        private final PrintStream out;
        private final LongSupplier clock;
        private final long start;
        private final long limitNanos;
        private String pass = "";
        private int lastDone = -1;
        private boolean stopped;

        private Pace(PrintStream out, LongSupplier clock, long limitSeconds) {
            this.out = out;
            this.clock = clock;
            this.start = clock.getAsLong();
            this.limitNanos = limitSeconds > 0 ? limitSeconds * 1_000_000_000L : 0;
        }

        /** A pace with no progress stream and no limit. */
        static Pace unlimited() {
            return new Pace(null, System::nanoTime, 0);
        }

        static Pace current() {
            return CURRENT.get();
        }

        static void install(Pace pace) {
            CURRENT.set(pace);
        }

        static void uninstall() {
            CURRENT.remove();
        }

        void begin(String name) {
            pass = name;
            lastDone = -1;
        }

        String pass() {
            return pass;
        }

        boolean stopped() {
            return stopped;
        }

        /** Reports the messages done so far, then tells whether the run must stop before the next message. */
        boolean beforeMessage(int done, int of) {
            if (done > 0) {
                report(done, of, false);
            }
            if (limitNanos > 0 && clock.getAsLong() - start >= limitNanos) {
                stopped = true;
                report(done, of, true);
                return true;
            }
            return false;
        }

        /** Reports the end of a pass that was not stopped. */
        void finish(int done, int of) {
            if (!stopped) {
                report(done, of, false);
            }
        }

        private void report(int done, int of, boolean force) {
            if (out == null || done == lastDone || (!force && done % 500 != 0 && done != of)) {
                return;
            }
            long seconds = (clock.getAsLong() - start) / 1_000_000_000L;
            out.print(String.format(Locale.ROOT, "PROGRESS pass=%s done=%d of=%d elapsed=%ds%n", pass, done, of, seconds));
            out.flush();
            lastDone = done;
        }
    }

    /** Remembers the answers of an inner suggester to each question; a kind of question is cleared whole when it would exceed its entries. */
    private static final class Remembering implements Suggester {
        private record Question(String before, String prefix, int limit) {
        }

        private final Suggester inner;
        private final int maxEntries;
        private final Map<Question, List<String>> words = new HashMap<>();
        private final Map<String, Optional<Suggester.Phrase>> phrases = new HashMap<>();

        Remembering(Suggester inner, int maxEntries) {
            this.inner = inner;
            this.maxEntries = maxEntries;
        }

        @Override
        public List<String> candidates(String before, String prefix, int limit) {
            Question key = new Question(before, prefix, limit);
            if (!words.containsKey(key)) {
                List<String> answer = inner.candidates(before, prefix, limit);
                if (words.size() >= maxEntries) {
                    words.clear();
                }
                words.put(key, answer);
            }
            return words.get(key);
        }

        @Override
        public Suggester.Phrase phrase(String before) {
            if (!phrases.containsKey(before)) {
                Suggester.Phrase answer = inner.phrase(before);
                if (phrases.size() >= maxEntries) {
                    phrases.clear();
                }
                phrases.put(before, Optional.ofNullable(answer));
            }
            return phrases.get(before).orElse(null);
        }

        /** Forgets every remembered answer. */
        void forget() {
            words.clear();
            phrases.clear();
        }
    }

    private static Figures typedUse(Suggester suggester, List<String> messages, int limit, int n, boolean typedLetters) {
        int allKeys = 0;
        int saved = 0;
        int savable = 0;
        int shown = 0;
        int taken = 0;
        Pace pace = Pace.current();
        for (int m = 0; m < messages.size(); m++) {
            if (pace.beforeMessage(m, messages.size())) {
                break;
            }
            String message = messages.get(m);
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
        pace.finish(messages.size(), messages.size());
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
