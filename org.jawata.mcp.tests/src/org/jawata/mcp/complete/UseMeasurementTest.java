package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
}
