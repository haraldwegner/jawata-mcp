package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UseMeasurementTest {

    private static final List<String> WORDS = List.of("compile", "compose", "it");
    private static final List<String> CHECK = List.of("compile compile it", "compile it");

    /** Candidates: the words of WORDS that start with the prefix, never the prefix itself, at most limit. */
    private static Suggester fake() {
        return new Suggester() {
            @Override
            public List<String> candidates(String before, String prefix, int limit) {
                String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
                List<String> out = new ArrayList<>();
                for (String w : WORDS) {
                    String lower = w.toLowerCase(Locale.ROOT);
                    if (lower.startsWith(p) && !lower.equals(p)) {
                        out.add(w);
                        if (out.size() == limit) {
                            break;
                        }
                    }
                }
                return out;
            }

            @Override
            public Suggester.Phrase phrase(String before) {
                if (before != null && before.strip().equals("compile")) {
                    return new Suggester.Phrase(List.of("compile", "it"), 0.9);
                }
                return null;
            }
        };
    }

    @Test
    void wordUseSavesFiveKeysPerCompileAndTakesThreeOfThreeShown() {
        UseMeasurement.Figures f = UseMeasurement.word(fake(), CHECK, 3, 1);
        assertEquals(15, f.savedKeys());
        assertEquals(28, f.allKeys());
        assertEquals(20, f.savableKeys());
        assertEquals(3, f.shown());
        assertEquals(3, f.taken());
        assertEquals(53.57, f.allKeysPercent(), 0.005);
        assertEquals(75.00, f.savableKeysPercent(), 0.005);
        assertEquals(0.00, f.shownNotTakenPercent(), 0.005);
    }

    @Test
    void nextWordUseSavesSixKeysPerCompileAndShowsNothingAtIt() {
        UseMeasurement.Figures f = UseMeasurement.nextWord(fake(), CHECK, 3, 1);
        assertEquals(18, f.savedKeys());
        assertEquals(5, f.shown());
        assertEquals(3, f.taken());
        assertEquals(64.29, f.allKeysPercent(), 0.005);
        assertEquals(90.00, f.savableKeysPercent(), 0.005);
        assertEquals(40.00, f.shownNotTakenPercent(), 0.005);
    }

    @Test
    void phraseUseTakesTheMatchedPhraseAndCountsTheUnmatchedOneAsShownNotTaken() {
        UseMeasurement.Figures f = UseMeasurement.phrase(fake(), CHECK, 0.5);
        assertEquals(9, f.savedKeys());
        assertEquals(2, f.shown());
        assertEquals(1, f.taken());
        assertEquals(32.14, f.allKeysPercent(), 0.005);
        assertEquals(45.00, f.savableKeysPercent(), 0.005);
        assertEquals(50.00, f.shownNotTakenPercent(), 0.005);
    }

    @Test
    void phraseAboveEveryConfidenceShowsNothing() {
        UseMeasurement.Figures f = UseMeasurement.phrase(fake(), CHECK, 0.95);
        assertEquals(0, f.savedKeys());
        assertEquals(0, f.shown());
        assertEquals(0.00, f.shownNotTakenPercent(), 0.005);
    }

    @Test
    void noCandidateSavesSixKeysSoNothingIsShownAtSixAndNothingIsSaved() {
        UseMeasurement.Figures f = UseMeasurement.word(fake(), CHECK, 3, 6);
        assertEquals(0, f.savedKeys());
        assertEquals(0, f.shown());
    }

    @Test
    void chooseNTakesTheLargestNStillAtNinetyFivePercentOfTheSavingAtOne() {
        assertEquals(2, UseMeasurement.chooseN(new int[] {100, 97, 90, 50}));
        assertEquals(1, UseMeasurement.chooseN(new int[] {100, 94, 90, 50}));
        assertEquals(4, UseMeasurement.chooseN(new int[] {100, 100, 100, 100}));
    }

    @Test
    void chooseThresholdTakesTheLargestKeysSavedMinusWrongAndTiesToTheLarger() {
        assertEquals(0.5, UseMeasurement.chooseThreshold(
            new double[] {0.0, 0.5, 0.9}, new int[] {10, 10, 6}, new int[] {4, 1, 0}), 1e-9);
        assertEquals(0.9, UseMeasurement.chooseThreshold(
            new double[] {0.0, 0.5, 0.9}, new int[] {10, 10, 10}, new int[] {0, 0, 0}), 1e-9);
    }

    @TempDir
    Path dir;

    @Test
    void runReturnsSixLinesInTheStatedShapeAndTheSameListTwice() throws Exception {
        Path tune = dir.resolve("tune.jsonl");
        Path check = dir.resolve("check.jsonl");
        Path names = dir.resolve("names.txt");
        Files.writeString(tune, String.join("\n",
            "compile it", "compile it now", "the code compiles", "it works", "compile it again", "a new test", ""),
            StandardCharsets.UTF_8);
        Files.writeString(check, String.join("\n",
            "compile it", "the code compiles it", "it compiles", "a compile test", "compile it now", "it works", ""),
            StandardCharsets.UTF_8);
        Files.writeString(names, "alpha\nbeta\n", StandardCharsets.UTF_8);

        List<String> out = UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3);
        assertEquals(6, out.size());
        assertTrue(out.get(0).startsWith("N "));
        assertEquals("LIMIT 3", out.get(1));
        assertTrue(out.get(2).startsWith("PHRASE-THRESHOLD "));
        Pattern figure = Pattern.compile(
            "FIGURES list (word|nextword|phrase) \\| all-keys \\d+\\.\\d\\d% \\| savable-keys \\d+\\.\\d\\d% \\| shown-not-taken \\d+\\.\\d\\d%");
        for (int i = 3; i < 6; i++) {
            assertTrue(figure.matcher(out.get(i)).matches(), out.get(i));
        }
        assertEquals(out, UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3));
    }

    /** The text of exactly {@code length} characters: the phrase "compile it now " repeated, cut at the length. */
    private static String repeated(int length) {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < length) {
            sb.append("compile it now ");
        }
        sb.setLength(length);
        return sb.toString();
    }

    /** One message of 400000 generated characters in each file, with a short line: the run finishes within 60 seconds and returns its report. */
    @Test
    void aVeryLongMessageFinishesWithinSixtySecondsAndReturnsItsReport() throws Exception {
        Path tune = dir.resolve("long-tune.jsonl");
        Path check = dir.resolve("long-check.jsonl");
        Path names = dir.resolve("long-names.txt");
        String longLine = repeated(400000);
        Files.writeString(tune, "compile it\n" + longLine + "\n", StandardCharsets.UTF_8);
        Files.writeString(check, "compile it\n" + longLine + "\n", StandardCharsets.UTF_8);
        Files.writeString(names, "alpha\nbeta\n", StandardCharsets.UTF_8);

        List<String> out = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
            java.time.Duration.ofSeconds(60),
            () -> UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3));
        assertTrue(out.size() >= 6, out.toString());
        assertTrue(out.get(0).startsWith("N "), out.get(0));
    }

    /** Messages longer than 2000 characters are counted in a TRUNCATED line (2001, 5000 and 2500 count, 2000 does not); with short messages only there is no such line. */
    @Test
    void messagesLongerThanTheCapAreCountedInTheReport() throws Exception {
        Path tune = dir.resolve("cap-tune.jsonl");
        Path check = dir.resolve("cap-check.jsonl");
        Path names = dir.resolve("cap-names.txt");
        Files.writeString(tune, String.join("\n",
            "compile it", repeated(2001), repeated(5000), "it works", ""), StandardCharsets.UTF_8);
        Files.writeString(check, String.join("\n",
            "compile it", repeated(2500), repeated(2000), "the code compiles it", ""), StandardCharsets.UTF_8);
        Files.writeString(names, "alpha\nbeta\n", StandardCharsets.UTF_8);

        List<String> out = UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3);
        assertEquals("TRUNCATED 3 messages longer than 2000 characters", out.get(out.size() - 1), out.toString());

        Path shortTune = dir.resolve("short-tune.jsonl");
        Path shortCheck = dir.resolve("short-check.jsonl");
        Files.writeString(shortTune, "compile it\nit works\n", StandardCharsets.UTF_8);
        Files.writeString(shortCheck, "compile it\nthe code compiles it\n", StandardCharsets.UTF_8);
        List<String> plain = UseMeasurement.run(shortTune, shortCheck, names, Dictionary.bundled(), 3);
        assertEquals(6, plain.size(), plain.toString());
        assertFalse(plain.stream().anyMatch(line -> line.startsWith("TRUNCATED")), plain.toString());
    }

    private static final int TUNE_COUNT = 1100;
    private static final int CHECK_COUNT = 600;

    /** Writes 1100 tune messages and 600 check messages from the small vocabulary, so every pass has more than 1000 messages. */
    private static void writeBigFiles(Path tune, Path check, Path names) throws Exception {
        List<String> tuneLines = new ArrayList<>();
        for (int i = 0; i < TUNE_COUNT; i++) {
            tuneLines.add("compile it " + WORDS.get(i % WORDS.size()));
        }
        List<String> checkLines = new ArrayList<>();
        for (int i = 0; i < CHECK_COUNT; i++) {
            checkLines.add("the code " + WORDS.get(i % WORDS.size()) + " it");
        }
        Files.writeString(tune, String.join("\n", tuneLines) + "\n", StandardCharsets.UTF_8);
        Files.writeString(check, String.join("\n", checkLines) + "\n", StandardCharsets.UTF_8);
        Files.writeString(names, "alpha\nbeta\n", StandardCharsets.UTF_8);
    }

    /** The 21 pass names of a run, in the order of the run. */
    private static List<String> passNames() {
        List<String> names = new ArrayList<>();
        for (int n = 1; n <= 4; n++) {
            names.add("tune-word-n" + n);
        }
        for (int n = 1; n <= 4; n++) {
            names.add("tune-nextword-n" + n);
        }
        for (int t = 0; t <= 9; t++) {
            names.add(String.format(Locale.ROOT, "tune-phrase-t%.1f", t / 10.0));
        }
        names.add("check-word");
        names.add("check-nextword");
        names.add("check-phrase");
        return names;
    }

    /** A print stream that counts its flushes. */
    private static final class CountingStream extends PrintStream {
        int flushes;

        CountingStream(OutputStream out) {
            super(out, false, StandardCharsets.UTF_8);
        }

        @Override
        public void flush() {
            flushes++;
            super.flush();
        }
    }

    /** A suggester that counts its questions and answers as the fake suggester does. */
    private static final class Counting implements Suggester {
        private final Suggester inner;
        int candidateQuestions;
        int phraseQuestions;

        Counting(Suggester inner) {
            this.inner = inner;
        }

        @Override
        public List<String> candidates(String before, String prefix, int limit) {
            candidateQuestions++;
            return inner.candidates(before, prefix, limit);
        }

        @Override
        public Suggester.Phrase phrase(String before) {
            phraseQuestions++;
            return inner.phrase(before);
        }
    }

    @Test
    void theProgressStreamGetsALineAtFiveHundredAndAtTheEndOfEveryPass() throws Exception {
        Path tune = dir.resolve("big-tune.jsonl");
        Path check = dir.resolve("big-check.jsonl");
        Path names = dir.resolve("big-names.txt");
        writeBigFiles(tune, check, names);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CountingStream progress = new CountingStream(bytes);

        UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3, progress, 0, () -> 0L);

        List<String> lines = bytes.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(List.of(
            "PROGRESS pass=tune-word-n1 done=500 of=1100 elapsed=0s",
            "PROGRESS pass=tune-word-n1 done=1000 of=1100 elapsed=0s",
            "PROGRESS pass=tune-word-n1 done=1100 of=1100 elapsed=0s"),
            lines.subList(0, 3));
        for (String pass : passNames()) {
            String of = pass.startsWith("check-") ? "600" : "1100";
            String end = "PROGRESS pass=" + pass + " done=" + of + " of=" + of + " elapsed=0s";
            assertTrue(lines.contains(end), end);
        }
        assertTrue(progress.flushes >= lines.size(), "flushes " + progress.flushes + " lines " + lines.size());
    }

    @Test
    void aRunPastItsTimeLimitStopsAtOnceAndEveryLineOfItSaysPartial() throws Exception {
        Path tune = dir.resolve("big-tune.jsonl");
        Path check = dir.resolve("big-check.jsonl");
        Path names = dir.resolve("big-names.txt");
        writeBigFiles(tune, check, names);
        AtomicLong clock = new AtomicLong();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CountingStream progress = new CountingStream(bytes);

        List<String> out = UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3, progress, 3,
            () -> clock.addAndGet(1_000_000_000L));

        assertFalse(out.isEmpty());
        for (String line : out) {
            assertTrue(line.endsWith(" PARTIAL"), line);
        }
        assertEquals("LIMIT 3 PARTIAL", out.get(0));
        String last = out.get(out.size() - 1);
        assertTrue(last.startsWith("FIGURES list tune-") || last.startsWith("FIGURES list check-"), last);
        long passes = bytes.toString(StandardCharsets.UTF_8).lines()
            .filter(line -> line.startsWith("PROGRESS "))
            .map(line -> line.split(" ")[1])
            .distinct()
            .count();
        assertTrue(passes < 21, "passes named in the progress stream: " + passes);
    }

    @Test
    void withNoLimitTheListIsTheOldRunsAndNoLineSaysPartial() throws Exception {
        Path tune = dir.resolve("big-tune.jsonl");
        Path check = dir.resolve("big-check.jsonl");
        Path names = dir.resolve("big-names.txt");
        writeBigFiles(tune, check, names);

        List<String> old = UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3);

        assertEquals(old, UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3, null, 0, () -> 0L));
        assertEquals(old, UseMeasurement.run(tune, check, names, Dictionary.bundled(), 3, null, 1000000, () -> 0L));
        for (String line : old) {
            assertFalse(line.contains("PARTIAL"), line);
        }
    }

    @Test
    void aRememberedCandidatesOrPhraseQuestionIsAskedOfTheInnerOnce() {
        Counting inner = new Counting(fake());
        Suggester memo = UseMeasurement.cached(inner, 100);
        List<String> first = memo.candidates("compile", "co", 3);
        assertEquals(fake().candidates("compile", "co", 3), first);
        assertEquals(first, memo.candidates("compile", "co", 3));
        assertEquals(first, memo.candidates("compile", "co", 3));
        assertEquals(1, inner.candidateQuestions);

        Counting nulls = new Counting(fake());
        Suggester memoNulls = UseMeasurement.cached(nulls, 100);
        assertNull(memoNulls.phrase("it"));
        assertNull(memoNulls.phrase("it"));
        assertNull(memoNulls.phrase("it"));
        assertEquals(1, nulls.phraseQuestions);
    }

    @Test
    void aFullMemoIsClearedAndItsAnswersStillEqualTheInnersAnswers() {
        Suggester memo = UseMeasurement.cached(fake(), 2);
        Suggester inner = fake();
        assertEquals(inner.candidates("it", "co", 3), memo.candidates("it", "co", 3));
        assertEquals(inner.candidates("it", "c", 3), memo.candidates("it", "c", 3));
        assertEquals(inner.candidates("it", "", 3), memo.candidates("it", "", 3));
        assertEquals(inner.candidates("it", "co", 3), memo.candidates("it", "co", 3));
        assertEquals(inner.phrase("compile").words(), memo.phrase("compile").words());
    }

    @Test
    void aTimeLimitThatIsNotWholeSecondsIsRefusedBeforeAnyFileIsRead() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> UseMeasurement.main(new String[] {"no-tune.jsonl", "no-check.jsonl", "no-names.txt", "abc"}));
        assertEquals("the time limit is not a whole number of seconds: abc", e.getMessage());
    }
}
