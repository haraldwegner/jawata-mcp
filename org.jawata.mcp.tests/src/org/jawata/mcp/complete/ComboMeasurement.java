package org.jawata.mcp.complete;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The combination measurement, test side only: the list where it has a candidate for the typed letters, else the
 * model's phrase. A port of the measured ComboUse and ComboContext.
 */
final class ComboMeasurement {

    /** A word as the measure finds it: letters, with an apostrophe inside. */
    static final Pattern WORD = Pattern.compile("\\p{L}+(?:'\\p{L}+)*");

    private ComboMeasurement() {
    }

    /** The usage line of the real main. */
    static final String USAGE = "usage: ComboMeasurement <check.jsonl> <tune.jsonl> <names.txt>"
            + " <dictionary: bundled or a words file> <weights folder> <entry count>";

    /** The seed of the draw of the check entries. */
    static final long SEED = 27122026L;

    /** The confidence below which the model's phrase is not shown. */
    static final double THRESHOLD = 1e-6;

    /** How many of the first tune entries feed the list's own word counts, as in the measured program. */
    static final int TUNE_SIZE = 200;

    /**
     * The real main: the list from the tune, names and dictionary files, the model from the bundled pins over the
     * weights folder, the replay over the drawn check entries, then exit 0.
     *
     * @param args check.jsonl, tune.jsonl, names file, dictionary source, weights folder, entry count
     * @throws Exception when the weights or a file cannot be read
     */
    public static void main(String[] args) throws Exception {
        run(args, null, System.out);
        System.exit(0);
    }

    /**
     * Parses the six arguments, builds the list and the model (the override when not null) and replays.
     *
     * @param args check.jsonl, tune.jsonl, names file, dictionary source, weights folder, entry count
     * @param modelOverride a model to use instead of the real one, or null for the real model
     * @param out where the progress and summary lines go
     * @return the figures of the run
     * @throws Exception when the weights or a file cannot be read
     */
    static Figures run(String[] args, BiFunction<String, String, ModelWords.Phrase> modelOverride, PrintStream out)
            throws Exception {
        if (args.length != 6) {
            throw new IllegalArgumentException(USAGE + "; got " + args.length + " argument(s)");
        }
        Path check = Path.of(args[0]);
        Path tune = Path.of(args[1]);
        int count = Integer.parseInt(args[5]);
        Path agents = check.resolveSibling("agent-answers.jsonl");
        if (!java.nio.file.Files.exists(agents)) {
            java.nio.file.Files.writeString(agents, "");
        }
        List<ComboEntries.Entry> tuneAll = ComboEntries.load(tune, agents);
        List<String> tuneTexts = new ArrayList<>();
        for (ComboEntries.Entry entry : tuneAll.subList(0, Math.min(TUNE_SIZE, tuneAll.size()))) {
            tuneTexts.add(entry.text());
        }
        List<String> names = new ArrayList<>();
        for (String line : java.nio.file.Files.readAllLines(Path.of(args[2]))) {
            if (!line.isBlank()) {
                names.add(line.strip());
            }
        }
        Dictionary dictionary;
        if (args[3].equals("bundled")) {
            dictionary = Dictionary.bundled();
        } else {
            java.util.Set<String> known = new java.util.HashSet<>();
            for (String line : java.nio.file.Files.readAllLines(Path.of(args[3]))) {
                if (!line.isBlank()) {
                    known.add(line.strip());
                }
            }
            dictionary = new Dictionary(known);
        }
        Suggester list = listOf(UseMeasurement.wiredWords(tuneTexts, names, dictionary));
        BiFunction<String, String, ModelWords.Phrase> model = modelOverride;
        if (model == null) {
            org.jawata.mcp.embed.CompletionWeights weights = org.jawata.mcp.embed.CompletionWeights.open(
                    Path.of(args[4]), org.jawata.mcp.embed.CompletionWeights.bundledPins());
            ModelWords words = new ModelWords(new Gpt2LogitSource(weights, ByteLevelBpe.read(weights.tokenizerJson())));
            model = words::phraseFrom;
        }
        return replay(check, count, SEED, list, model, THRESHOLD, out);
    }

    /**
     * Adapts the engine's words to the suggester the replay asks.
     *
     * @param words the engine's next words
     * @return the suggester over them
     */
    static Suggester listOf(NextWords words) {
        return Suggester.of(words);
    }

    /** The figures of one run: the characters, the positions where a suggestion is shown, and the saved keys by kind. */
    record Figures(long allKeys, long savedWord, long savedNextWord, long savedSentence, long shown, long shownWrong,
            long taken) {
    }

    /**
     * The replay over the entries: at each word's letters the list is asked first; where it shows no candidate with a
     * saving of three or more keys, the model is asked for a phrase at the typed letters, shown only at or above the
     * threshold.
     */
    static Figures run(List<ComboEntries.Entry> entries, Suggester list,
            BiFunction<String, String, ModelWords.Phrase> model, double threshold) {
        long allKeys = 0;
        long savedWord = 0;
        long savedNextWord = 0;
        long savedSentence = 0;
        long shown = 0;
        long shownWrong = 0;
        long taken = 0;
        for (ComboEntries.Entry entry : entries) {
            String message = entry.text();
            allKeys += message.length();
            String tail = agentTail(entry.agent());
            Matcher match = WORD.matcher(message);
            int jumpTo = 0;
            while (match.find()) {
                String text = match.group();
                int start = match.start();
                String wanted = text.toLowerCase(Locale.ROOT);
                for (int t = 0; t < text.length(); t++) {
                    int abs = start + t;
                    if (abs < jumpTo) {
                        continue;
                    }
                    String prefix = text.substring(0, t);
                    List<String> offered = list.candidates(message.substring(0, abs), prefix, 3);
                    boolean anyShown = false;
                    int wantedSaving = -1;
                    for (int i = 0; i < offered.size(); i++) {
                        int own = (offered.get(i).length() - t) - (i + 1);
                        if (own >= 3) {
                            anyShown = true;
                            if (offered.get(i).toLowerCase(Locale.ROOT).equals(wanted)) {
                                wantedSaving = own;
                            }
                        }
                    }
                    if (anyShown) {
                        shown++;
                        if (wantedSaving >= 3) {
                            taken++;
                            if (t == 0) {
                                savedNextWord += wantedSaving;
                            } else {
                                savedWord += wantedSaving;
                            }
                            jumpTo = start + text.length();
                        }
                        continue;
                    }
                    if (model == null) {
                        continue;
                    }
                    ModelWords.Phrase phrase = model.apply(before(tail, message.substring(0, start)), prefix);
                    if (phrase == null || phrase.words().isEmpty() || phrase.confidence() < threshold) {
                        continue;
                    }
                    shown++;
                    List<String> words = phrase.words();
                    String grey = greyText(words, t);
                    int matched = commonPrefix(grey, message.substring(abs));
                    if (matched == 0) {
                        shownWrong++;
                        continue;
                    }
                    taken++;
                    int firstLen = Math.max(0, words.get(0).length() - t);
                    int firstPart = Math.min(matched, firstLen);
                    int afterSpace = Math.max(0, matched - firstLen);
                    if (t == 0) {
                        savedNextWord += firstPart;
                    } else {
                        savedWord += firstPart;
                    }
                    savedSentence += afterSpace;
                    jumpTo = abs + matched;
                }
            }
        }
        return new Figures(allKeys, savedWord, savedNextWord, savedSentence, shown, shownWrong, taken);
    }

    /**
     * Replays a seeded draw of the check entries through the combination measure and prints the progress and summary.
     *
     * @param checkJsonl the check set file
     * @param entries how many entries to draw
     * @param seed the draw seed
     * @param list the list of candidates
     * @param model the model phrase source
     * @param threshold the model's confidence threshold
     * @param out where progress and summary lines go
     * @return the figures of the run
     */
    public static Figures replay(Path checkJsonl, int entries, long seed, Suggester list,
            BiFunction<String, String, ModelWords.Phrase> model, double threshold, PrintStream out) {
        java.nio.file.Path agents = checkJsonl.resolveSibling("agent-answers.jsonl");
        try {
            if (!java.nio.file.Files.exists(agents)) {
                java.nio.file.Files.writeString(agents, "");
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        List<ComboEntries.Entry> drawn = ComboEntries.drawn(ComboEntries.load(checkJsonl, agents), entries, seed);
        List<Long> times = new ArrayList<>();
        BiFunction<String, String, ModelWords.Phrase> timed = (before, prefix) -> {
            long began = System.nanoTime();
            ModelWords.Phrase phrase = model.apply(before, prefix);
            times.add((System.nanoTime() - began) / 1_000_000L);
            return phrase;
        };
        Figures total = new Figures(0, 0, 0, 0, 0, 0, 0);
        for (int from = 0; from < drawn.size(); from += 10) {
            int to = Math.min(drawn.size(), from + 10);
            Figures f = run(drawn.subList(from, to), list, timed, threshold);
            total = new Figures(total.allKeys() + f.allKeys(), total.savedWord() + f.savedWord(),
                    total.savedNextWord() + f.savedNextWord(), total.savedSentence() + f.savedSentence(),
                    total.shown() + f.shown(), total.shownWrong() + f.shownWrong(), total.taken() + f.taken());
            out.println("ENTRY " + to + " of " + drawn.size());
        }
        for (String line : summary(total)) {
            out.println(line);
        }
        List<Long> sorted = new ArrayList<>(times);
        java.util.Collections.sort(sorted);
        long median = sorted.isEmpty() ? 0 : sorted.get(sorted.size() / 2);
        int slowCount = Math.max(1, (int) Math.ceil(sorted.size() * 0.05));
        double slowMean = 0;
        for (int i = 0; i < Math.min(slowCount, sorted.size()); i++) {
            slowMean += sorted.get(sorted.size() - 1 - i);
        }
        slowMean = sorted.isEmpty() ? 0 : slowMean / Math.min(slowCount, sorted.size());
        out.println("wait median " + median + " ms slowest 5 percent " + Math.round(slowMean) + " ms");
        Runtime rt = Runtime.getRuntime();
        out.println("memory " + (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024) + " MB");
        return total;
    }

    /** The grey text: the phrase's words joined by single spaces, the typed letters removed from the first word. */
    static String greyText(List<String> words, int typed) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (i == 0) {
                word = word.substring(Math.min(typed, word.length()));
            } else {
                out.append(' ');
            }
            out.append(word);
        }
        return out.toString();
    }

    /** The number of leading characters that the two texts share. */
    static int commonPrefix(String a, String b) {
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        return i;
    }

    /**
     * The last 1,000 characters of the agent's answer, cut forward to a word start. An answer of 1,000 characters or
     * fewer is returned whole; null or empty gives the empty string.
     */
    static String agentTail(String agentAnswer) {
        if (agentAnswer == null || agentAnswer.isEmpty()) {
            return "";
        }
        int len = agentAnswer.length();
        int cut = len - 1000;
        if (cut <= 0) {
            return agentAnswer;
        }
        if (!(agentAnswer.charAt(cut - 1) == ' ' || agentAnswer.charAt(cut - 1) == '\n')) {
            while (cut < len && !(agentAnswer.charAt(cut) == ' ' || agentAnswer.charAt(cut) == '\n')) {
                cut++;
            }
            while (cut < len && (agentAnswer.charAt(cut) == ' ' || agentAnswer.charAt(cut) == '\n')) {
                cut++;
            }
        }
        return agentAnswer.substring(cut);
    }

    /** The context before the typed words: the tail, two newlines, then the message before the word. */
    static String before(String agentTail, String messageBefore) {
        if (agentTail == null || agentTail.isEmpty()) {
            return messageBefore;
        }
        return agentTail + "\n\n" + messageBefore;
    }

    /**
     * The summary lines of a run: keys saved by word, by next word and by sentence as percent of all keys, the overall
     * percent, and the shown-but-wrong count.
     */
    static List<String> summary(Figures figures) {
        long all = figures.allKeys();
        long overall = figures.savedWord() + figures.savedNextWord() + figures.savedSentence();
        List<String> lines = new ArrayList<>();
        lines.add("keys saved word " + percent(figures.savedWord(), all) + " percent");
        lines.add("next word " + percent(figures.savedNextWord(), all) + " percent");
        lines.add("sentence " + percent(figures.savedSentence(), all) + " percent");
        lines.add("overall " + percent(overall, all) + " percent");
        lines.add("shown but wrong " + figures.shownWrong());
        return lines;
    }

    /** The part as a percent of the whole, one decimal; zero when the whole is zero. */
    private static String percent(long part, long whole) {
        double value = whole == 0 ? 0.0 : 100.0 * part / whole;
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
