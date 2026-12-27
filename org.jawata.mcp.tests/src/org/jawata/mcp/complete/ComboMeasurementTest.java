package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The combination measurement port: the replay, the agent tail, the draw and the summary (test side only). */
class ComboMeasurementTest {

    /** The draw of 200 of 1,817 entries with seed 27122026, as the measured EntryLoader.draw gives it (ascending). */
    private static final List<Integer> EXPECTED_DRAW = List.of(
            6, 12, 16, 33, 42, 57, 63, 82, 83, 84, 85, 89, 94, 127, 128, 137, 143, 147, 149, 159,
            167, 170, 201, 203, 205, 219, 222, 228, 229, 256, 269, 287, 308, 316, 325, 329, 340, 349, 387, 394,
            402, 403, 427, 429, 440, 448, 464, 465, 471, 476, 486, 517, 518, 521, 524, 526, 536, 543, 545, 555,
            572, 573, 584, 587, 592, 593, 607, 610, 621, 632, 646, 649, 654, 704, 706, 710, 712, 713, 737, 740,
            755, 763, 780, 782, 803, 821, 828, 831, 901, 914, 928, 933, 949, 961, 972, 980, 982, 988, 995, 998,
            1006, 1007, 1013, 1015, 1021, 1023, 1027, 1038, 1042, 1061, 1064, 1073, 1074, 1100, 1124, 1135, 1152,
            1159, 1164, 1170, 1171, 1172, 1181, 1182, 1188, 1192, 1195, 1198, 1199, 1210, 1217, 1220, 1232, 1241,
            1249, 1260, 1264, 1265, 1281, 1291, 1295, 1302, 1322, 1323, 1324, 1327, 1350, 1355, 1358, 1367, 1372,
            1385, 1391, 1401, 1403, 1421, 1430, 1433, 1438, 1440, 1443, 1454, 1458, 1460, 1475, 1500, 1507, 1514,
            1537, 1545, 1548, 1555, 1557, 1560, 1562, 1604, 1608, 1611, 1621, 1639, 1643, 1645, 1651, 1661, 1664,
            1676, 1709, 1710, 1712, 1723, 1724, 1728, 1762, 1770, 1775, 1779, 1792, 1794, 1799, 1809);

    /** A list that offers the same candidates at every position. */
    private static Suggester list(List<String> candidates) {
        return new Suggester() {
            @Override
            public List<String> candidates(String before, String prefix, int limit) {
                return candidates;
            }

            @Override
            public Phrase phrase(String before) {
                return null;
            }
        };
    }

    /** A model that counts its questions and answers the same phrase to each. */
    private static BiFunction<String, String, ModelWords.Phrase> model(AtomicInteger asked,
            ModelWords.Phrase answer) {
        return (before, prefix) -> {
            asked.incrementAndGet();
            return answer;
        };
    }

    /** The numbers of a stand-in entry's text, "entry N". */
    private static List<Integer> numbers(List<ComboEntries.Entry> entries) {
        List<Integer> out = new ArrayList<>();
        for (ComboEntries.Entry entry : entries) {
            out.add(Integer.parseInt(entry.text().substring("entry ".length())));
        }
        return out;
    }

    /** The replay prints the progress, the wait and memory lines and the summary over five stand-in entries. */
    @Test
    void replayPrintsTheSummaryOnStandIns(@TempDir Path dir) throws IOException {
        Path set = dir.resolve("check.jsonl");
        StringBuilder rows = new StringBuilder();
        for (int i = 1; i <= 5; i++) {
            rows.append("{\"session\":\"s").append(i).append("\",\"turnNo\":1,\"text\":\"entry ").append(i)
                    .append("\"}\n");
        }
        Files.writeString(set, rows.toString());
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        java.io.PrintStream out = new java.io.PrintStream(bytes, true, "UTF-8");
        ComboMeasurement.Figures f = ComboMeasurement.replay(set, 5, 27122026L, list(List.of()),
                (before, prefix) -> new ModelWords.Phrase(List.of("entry"), 0.5), 0.1, out);
        String text = bytes.toString("UTF-8");
        assertTrue(f.taken() > 0, "taken " + f.taken());
        assertTrue(text.contains("wait median"), text);
        assertTrue(text.contains("memory"), text);
        assertTrue(text.contains("ENTRY 5 of 5"), text);
    }

    /** A list that shows a candidate with a saving of three or more keys is never asked of the model. */
    @Test
    void aPositionWhereTheListShowsASavingOfThreeKeysIsNeverAskedOfTheModel() {
        AtomicInteger asked = new AtomicInteger();
        List<ComboEntries.Entry> entries = List.of(new ComboEntries.Entry("compile", ""));
        ComboMeasurement.Figures f = ComboMeasurement.run(entries, list(List.of("compile")),
                model(asked, new ModelWords.Phrase(List.of("x"), 0.9)), 0.1);
        assertEquals(0, asked.get());
        assertEquals(1, f.taken());
        assertEquals(6, f.savedNextWord());
    }

    /** A phrase whose confidence is below the threshold is not shown and saves nothing. */
    @Test
    void aPhraseBelowTheThresholdIsNotShownAndSavesNothing() {
        AtomicInteger asked = new AtomicInteger();
        List<ComboEntries.Entry> entries = List.of(new ComboEntries.Entry("I want", ""));
        ComboMeasurement.Figures f = ComboMeasurement.run(entries, list(List.of()),
                model(asked, new ModelWords.Phrase(List.of("be"), 0.05)), 0.1);
        assertTrue(asked.get() > 0, "the model is asked where the list shows nothing");
        assertEquals(0, f.shown());
        assertEquals(0, f.taken());
        assertEquals(0, f.savedNextWord());
        assertEquals(0, f.savedWord());
        assertEquals(0, f.savedSentence());
    }

    /** A shown phrase whose grey text shares no first character with what follows counts as shown-but-wrong. */
    @Test
    void aShownPhraseWithNoSharedFirstCharacterIsShownButWrongAndSavesNothing() {
        AtomicInteger asked = new AtomicInteger();
        List<ComboEntries.Entry> entries = List.of(new ComboEntries.Entry("I want", ""));
        ComboMeasurement.Figures f = ComboMeasurement.run(entries, list(List.of()),
                model(asked, new ModelWords.Phrase(List.of("zebra"), 0.9)), 0.1);
        assertTrue(f.shownWrong() >= 1, "shown-but-wrong " + f.shownWrong());
        assertEquals(0, f.taken());
        assertEquals(0, f.savedNextWord());
        assertEquals(0, f.savedWord());
        assertEquals(0, f.savedSentence());
    }

    /** CheckCombo n1: the tail of a long answer is its last 1,000 characters cut forward to a word start. */
    @Test
    void aLongAnswerGivesTheLastCharactersCutForwardToAWordStart() {
        String words = "lorem ipsum dolor ".repeat(140);
        String tail = ComboMeasurement.agentTail(words);
        assertEquals(words.substring(1524), tail);
        assertTrue(tail.length() <= 1000, "tail length " + tail.length());
    }

    /** CheckCombo n2: an answer of 800 characters is returned whole. */
    @Test
    void anAnswerOf800CharactersIsReturnedWhole() {
        String short800 = "abc ".repeat(200);
        assertEquals(short800, ComboMeasurement.agentTail(short800));
    }

    /** CheckCombo n3: a null answer and an empty answer give the empty string. */
    @Test
    void aNullOrEmptyAnswerGivesTheEmptyString() {
        assertEquals("", ComboMeasurement.agentTail(null));
        assertEquals("", ComboMeasurement.agentTail(""));
    }

    /** CheckCombo n4: the same answer gives the same tail on each call. */
    @Test
    void theSameAnswerGivesTheSameTail() {
        String words = "lorem ipsum dolor ".repeat(140);
        assertEquals(ComboMeasurement.agentTail(words), ComboMeasurement.agentTail(words));
    }

    /** CheckCombo c5: with an empty tail the context before is the message before the word. */
    @Test
    void aContextWithAnEmptyTailIsTheMessageBeforeTheWord() {
        assertEquals("I want", ComboMeasurement.before("", "I want"));
    }

    /** CheckCombo c6: a tail is joined to the message before the word with two newlines. */
    @Test
    void aContextWithATailJoinsItWithTwoNewlines() {
        assertEquals("It works.\n\nI want", ComboMeasurement.before("It works.", "I want"));
    }

    /** The summary states the overall percent: 100 + 50 + 160 of 1,000 keys is 31.0 percent. */
    @Test
    void theSummaryPrintsTheOverallPercent() {
        List<String> lines = ComboMeasurement.summary(new ComboMeasurement.Figures(1000, 100, 50, 160, 0, 0, 0));
        assertTrue(lines.contains("overall 31.0 percent"), "lines " + lines);
    }

    /** A stand-in set of 1,817 numbered entries gives 200 entries, the expected numbers, and the same on each call. */
    @Test
    void theDrawOfTwoHundredWithTheSeedIsTheMeasuredOneAndRepeats(@TempDir Path dir) throws IOException {
        StringBuilder set = new StringBuilder();
        for (int i = 0; i < 1817; i++) {
            set.append("{\"session\":\"s1\",\"turnNo\":").append(i).append(",\"text\":\"entry ").append(i)
                    .append("\"}\n");
        }
        Path setFile = dir.resolve("set.jsonl");
        Path agents = dir.resolve("agents.jsonl");
        Files.writeString(setFile, set.toString());
        Files.writeString(agents, "");
        List<ComboEntries.Entry> all = ComboEntries.load(setFile, agents);
        assertEquals(1817, all.size());
        List<ComboEntries.Entry> first = ComboEntries.drawn(all, 200, 27122026L);
        assertEquals(200, first.size());
        assertEquals(EXPECTED_DRAW, numbers(first));
        assertEquals(EXPECTED_DRAW, numbers(ComboEntries.drawn(all, 200, 27122026L)));
    }

    /** The loader cuts a message to its first 2,000 characters and takes its agent from the agent file. */
    @Test
    void theLoaderCutsTheTextTo2000AndJoinsTheAgentAnswer(@TempDir Path dir) throws IOException {
        Path setFile = dir.resolve("set.jsonl");
        Path agents = dir.resolve("agents.jsonl");
        Files.writeString(setFile, "{\"session\":\"s1\",\"turnNo\":0,\"text\":\"" + "x".repeat(2500) + "\"}\n");
        Files.writeString(agents, "{\"session\":\"s1\",\"turnNo\":0,\"agent\":\"agentA\"}\n");
        List<ComboEntries.Entry> loaded = ComboEntries.load(setFile, agents);
        assertEquals(1, loaded.size());
        assertEquals(2000, loaded.get(0).text().length());
        assertEquals("agentA", loaded.get(0).agent());
    }

    /** One stand-in line of a set file, as the loader reads it. */
    private static String setLine(int number, String text) {
        return "{\"session\":\"s" + number + "\",\"turnNo\":1,\"text\":\"" + text + "\"}\n";
    }

    /** The main's six arguments are read, the list is built from the tune, names and dictionary, and the summary is printed. */
    @Test
    void mainParsesItsArgumentsAndRunsOnStandIns(@TempDir Path dir) throws Exception {
        StringBuilder check = new StringBuilder();
        StringBuilder tune = new StringBuilder();
        for (int i = 1; i <= 5; i++) {
            check.append(setLine(i, "please compile the code now " + i));
            tune.append(setLine(i, "compile the code and run the tests " + i));
        }
        Path checkFile = dir.resolve("check.jsonl");
        Path tuneFile = dir.resolve("tune.jsonl");
        Path namesFile = dir.resolve("names.txt");
        Files.writeString(checkFile, check.toString());
        Files.writeString(tuneFile, tune.toString());
        Files.writeString(namesFile, "alpha\nbeta\n");
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        java.io.PrintStream out = new java.io.PrintStream(bytes, true, "UTF-8");
        String[] args = {checkFile.toString(), tuneFile.toString(), namesFile.toString(), "bundled",
            dir.toString(), "5"};
        ComboMeasurement.Figures f = ComboMeasurement.run(args, (before, prefix) -> null, out);
        String text = bytes.toString("UTF-8");
        assertTrue(f.allKeys() > 0, "allKeys " + f.allKeys());
        assertTrue(text.contains("overall"), text);
        assertTrue(text.contains("memory"), text);
        assertTrue(text.contains("ENTRY 5 of 5"), text);
    }

    /** A NextWords over one stand-in source answers through the suggester with that source's words. */
    @Test
    void listOfAdaptsNextWordsToTheSuggesterInterface() {
        WordSource source = (prefix, limit) -> List.of("compile", "code", "compare");
        ProjectNames none = new ProjectNames(new NameFeed() {
            @Override
            public Iterable<String> names() {
                return List.of();
            }

            @Override
            public long generation() {
                return 1;
            }
        });
        NextWords words = new NextWords(List.of(source), none,
                new Dictionary(java.util.Set.of("compile", "code", "compare")));
        Suggester suggester = ComboMeasurement.listOf(words);
        assertEquals(List.of("compile", "code", "compare"), suggester.candidates("please", "co", 3));
    }
}
