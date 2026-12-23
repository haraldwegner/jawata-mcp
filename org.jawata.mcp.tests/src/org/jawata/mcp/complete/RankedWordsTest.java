package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class RankedWordsTest {

    private static RankedWords sample() {
        return new RankedWords(List.of("the", "of", "and", "to", "thing", "then"));
    }

    @Test
    void thePrefixGivesTheMatchesInRankOrder() {
        assertEquals(List.of("the", "thing", "then"), sample().candidates("th", 10));
    }

    @Test
    void theLimitCutsTheAnswer() {
        assertEquals(List.of("the", "thing"), sample().candidates("th", 2));
    }

    @Test
    void thePrefixItselfIsNeverOffered() {
        assertEquals(List.of("then"), sample().candidates("the", 10));
    }

    @Test
    void theEmptyPrefixGivesTheTopRankedWords() {
        assertEquals(List.of("the", "of", "and"), sample().candidates("", 3));
    }

    @Test
    void aNullPrefixBehavesAsTheEmptyPrefix() {
        assertEquals(List.of("the", "of", "and"), sample().candidates(null, 3));
    }

    @Test
    void aPrefixWithCapitalsIsComparedLowercased() {
        assertEquals(sample().candidates("th", 10), sample().candidates("TH", 10));
    }

    @Test
    void aLimitOfZeroGivesAnEmptyList() {
        assertEquals(List.of(), sample().candidates("th", 0));
    }

    @Test
    void theBundledListIsReadFromTheClassPath() {
        List<String> answer = RankedWords.bundled().candidates("comp", 5);
        assertFalse(answer.isEmpty());
        for (String word : answer) {
            assertTrue(word.startsWith("comp"), word);
        }
    }

    @Test
    void everyWordOfTheBundledListIsHeldByTheDictionary() {
        Dictionary dictionary = Dictionary.bundled();
        for (String word : RankedWords.bundled().candidates("", Integer.MAX_VALUE)) {
            assertTrue(dictionary.contains(word), word);
        }
    }

    @Test
    void theBundledListRanksTheBeforeCompile() {
        List<String> all = RankedWords.bundled().candidates("", Integer.MAX_VALUE);
        int the = all.indexOf("the");
        int compile = all.indexOf("compile");
        assertTrue(the >= 0, "the is in the bundled list");
        assertTrue(compile >= 0, "compile is in the bundled list");
        assertTrue(the < compile, "the ranks before compile");
    }

    @Test
    void theNoticeNamesTheSource() throws Exception {
        try (InputStream in = RankedWordsTest.class.getResourceAsStream("/complete/NOTICE-words.txt")) {
            assertNotNull(in, "the notice is on the class path: /complete/NOTICE-words.txt");
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(text.contains("SCOWL size tiers"), "the notice names the SCOWL size tiers");
        }
    }
}
