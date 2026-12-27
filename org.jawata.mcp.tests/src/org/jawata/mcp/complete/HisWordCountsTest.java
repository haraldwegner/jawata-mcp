package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HisWordCountsTest {

    private static final class FakeHisMessages implements HisMessages {
        final List<String> messages = new ArrayList<>();
        long generation = 1;
        int reads;

        FakeHisMessages(List<String> initial) {
            messages.addAll(initial);
        }

        @Override
        public Iterable<String> messages() {
            reads++;
            return List.copyOf(messages);
        }

        @Override
        public long generation() {
            return generation;
        }
    }

    @Test
    void aWordTypedThreeTimesIsOfferedBeforeOneTypedOnce() {
        FakeHisMessages his = new FakeHisMessages(List.of("compose", "compile compile compile"));
        assertEquals(List.of("compile", "compose"), new HisWordCounts(his).candidates("com", 10));
    }

    @Test
    void equalCountsAreOfferedAlphabetically() {
        FakeHisMessages his = new FakeHisMessages(List.of("ant apex"));
        assertEquals(List.of("ant", "apex"), new HisWordCounts(his).candidates("a", 10));
    }

    @Test
    void theExactPrefixIsNotOfferedBack() {
        FakeHisMessages his = new FakeHisMessages(List.of("compile compiler"));
        assertEquals(List.of("compiler"), new HisWordCounts(his).candidates("compile", 10));
    }

    @Test
    void wordsAreLowercasedAndPunctuationIsNotPartOfAWord() {
        FakeHisMessages his = new FakeHisMessages(List.of("Compile, COMPILE! (compile)."));
        assertEquals(List.of("compile"), new HisWordCounts(his).candidates("comp", 10));
    }

    @Test
    void theLimitIsHonoured() {
        FakeHisMessages his = new FakeHisMessages(List.of("aa ab ac"));
        assertEquals(2, new HisWordCounts(his).candidates("a", 2).size());
    }

    @Test
    void theMessagesAreReadAgainOnlyWhenTheGenerationChanged() {
        FakeHisMessages his = new FakeHisMessages(List.of("compile"));
        HisWordCounts counts = new HisWordCounts(his);

        assertEquals(List.of("compile"), counts.candidates("comp", 10));
        assertEquals(1, his.reads);

        assertEquals(List.of("compile"), counts.candidates("comp", 10));
        assertEquals(1, his.reads);

        his.messages.add("compose compose");
        his.generation = 2;
        assertEquals(List.of("compose", "compile"), counts.candidates("comp", 10));
        assertEquals(2, his.reads);
    }

    @Test
    void theEmptyPrefixAnswersEveryWordByCountThenAlphabet() {
        FakeHisMessages his = new FakeHisMessages(List.of("compose compile compile alpha"));
        assertEquals(List.of("compile", "alpha", "compose"), new HisWordCounts(his).candidates("", 10));
    }

    @Test
    void theEmptyPrefixWithLimitTwoAnswersTheTwoMostTypedWords() {
        FakeHisMessages his = new FakeHisMessages(List.of("compose compile compile alpha"));
        assertEquals(List.of("compile", "alpha"), new HisWordCounts(his).candidates("", 2));
    }

    @Test
    void aNullPrefixOrALimitOfZeroAnswersNothingEvenForTheEmptyPrefix() {
        FakeHisMessages his = new FakeHisMessages(List.of("compose compile"));
        assertEquals(List.of(), new HisWordCounts(his).candidates(null, 10));
        assertEquals(List.of(), new HisWordCounts(his).candidates("", 0));
    }

    @Test
    void anInnerApostropheIsPartOfAWordAndOuterApostrophesAreNot() {
        FakeHisMessages his = new FakeHisMessages(List.of("don't 'quoted'"));
        HisWordCounts counts = new HisWordCounts(his);
        assertEquals(List.of("don't"), counts.candidates("don", 10));
        assertEquals(List.of("quoted"), counts.candidates("quo", 10));
    }

    @Test
    void theListIsTheReferenceSortByCountThenWordAndItsShorterLimitsArePrefixes() {
        Map<String, Integer> counts = Map.of("apple", 3, "zebra", 2, "ammo", 1, "alpha", 1, "ant", 1,
            "apricot", 1, "aunt", 1, "axe", 1, "mango", 1);
        FakeHisMessages his = new FakeHisMessages(List.of(
            "apple apple apple zebra zebra ammo alpha ant apricot aunt axe mango"));
        HisWordCounts words = new HisWordCounts(his);
        for (String prefix : List.of("", "a", "ap")) {
            for (int limit : List.of(1, 2, 3, 100)) {
                assertEquals(reference(counts, prefix, limit), words.candidates(prefix, limit),
                    "prefix '" + prefix + "' limit " + limit);
            }
            List<String> full = words.candidates(prefix, 100);
            assertEquals(full.subList(0, Math.min(3, full.size())), words.candidates(prefix, 3));
        }
    }

    private static List<String> reference(Map<String, Integer> counts, String prefix, int limit) {
        List<String> sorted = new ArrayList<>();
        for (String word : counts.keySet()) {
            if (word.startsWith(prefix) && !word.equals(prefix)) {
                sorted.add(word);
            }
        }
        sorted.sort(Comparator.comparing((String w) -> counts.get(w)).reversed().thenComparing(Comparator.naturalOrder()));
        return new ArrayList<>(sorted.subList(0, Math.min(limit, sorted.size())));
    }
}
