package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NextWordsTest {

    private static final class FakeNameFeed implements NameFeed {
        final List<String> fed = new ArrayList<>();

        @Override
        public Iterable<String> names() {
            return List.copyOf(fed);
        }

        @Override
        public long generation() {
            return 1;
        }
    }

    private static final class FakeHisMessages implements HisMessages {
        final List<String> messages;

        FakeHisMessages(List<String> messages) {
            this.messages = messages;
        }

        @Override
        public Iterable<String> messages() {
            return List.copyOf(messages);
        }

        @Override
        public long generation() {
            return 1;
        }
    }

    private static ProjectNames namesOf(String... names) {
        FakeNameFeed feed = new FakeNameFeed();
        feed.fed.addAll(List.of(names));
        return new ProjectNames(feed);
    }

    @Test
    void theFirstSourcesWordsComeFirstAndAWordBothOfferAppearsOnceAtTheFirstPlace() {
        WordSource first = (prefix, limit) -> List.of("alpha", "beta");
        WordSource second = (prefix, limit) -> List.of("beta", "gamma");
        NextWords words = new NextWords(List.of(first, second), namesOf(),
            new Dictionary(Set.of("alpha", "beta", "gamma")));
        assertEquals(List.of("alpha", "beta", "gamma"), words.complete("go", null, 10));
    }

    @Test
    void aWordInNeitherTheDictionaryNorTheNamesIsNeverOffered() {
        WordSource source = (prefix, limit) -> List.of("zqxv");
        NextWords refused = new NextWords(List.of(source), namesOf(),
            new Dictionary(Set.of("compile")));
        assertEquals(List.of(), refused.complete("go", null, 10));

        NextWords accepted = new NextWords(List.of(source), namesOf(),
            new Dictionary(Set.of("zqxv")));
        assertEquals(List.of("zqxv"), accepted.complete("go", null, 10));
    }

    @Test
    void aProjectNameIsOfferedEvenWhenTheDictionaryDoesNotHoldIt() {
        WordSource source = (prefix, limit) -> List.of("TranscriptStore");
        NextWords words = new NextWords(List.of(source), namesOf("TranscriptStore"),
            new Dictionary(Set.of("transcript")));
        assertEquals(List.of("TranscriptStore"), words.complete("go", null, 10));
    }

    @Test
    void aWordTypedOnlyByAnAgentIsNeverOffered() {
        FakeHisMessages his = new FakeHisMessages(
            List.of("compile the refactoring tool", "the compile step"));
        // The agent's words sit in the dictionary (an English list holds them), so only the
        // sources decide what is offered. The agent's text is never handed to NextWords or to
        // any source; his words are the only feed.
        Set<String> dictionaryWords = Set.of("compile", "the", "refactoring", "tool", "step",
            "agentonlyword", "zzagent", "quuxagent");
        NextWords words = new NextWords(List.of(new HisWordCounts(his)), namesOf(),
            new Dictionary(dictionaryWords));
        Set<String> hisWords = Set.of("compile", "the", "refactoring", "tool", "step");

        assertEquals(List.of("compile"), words.complete("comp", null, 50));
        for (String prefix : List.of("a", "c", "co", "com", "comp", "r", "re", "t", "th",
                "s", "st", "z", "q", "qu", "agent")) {
            for (String offered : words.complete(prefix, null, 50)) {
                assertTrue(hisWords.contains(offered),
                    "offered a word that is not his: " + offered + " for prefix " + prefix);
            }
        }
    }

    @Test
    void anEmptyPrefixAndANullBeforeAnswerAnEmptyList() {
        WordSource source = (prefix, limit) -> List.of("alpha");
        NextWords words = new NextWords(List.of(source), namesOf(),
            new Dictionary(Set.of("alpha")));
        assertEquals(List.of("alpha"), words.complete("", null, 10));
        assertEquals(List.of(), words.complete(null, null, 10));
        assertEquals(List.of("alpha"), words.complete("This is ", null, 10));
    }

    @Test
    void hisWordsAfterASpaceAreOfferedByCountThenAlphabet() {
        FakeHisMessages his = new FakeHisMessages(List.of("compile compile compose alpha"));
        NextWords words = new NextWords(List.of(new HisWordCounts(his)), namesOf(),
            new Dictionary(Set.of("compile", "compose", "alpha")));
        assertEquals(List.of("compile", "alpha", "compose"), words.complete("go on ", null, 10));
    }

    @Test
    void anExplicitPrefixOverridesTheLastWordOfBefore() {
        FakeHisMessages his = new FakeHisMessages(List.of("compile compile compose alpha"));
        NextWords words = new NextWords(List.of(new HisWordCounts(his)), namesOf(),
            new Dictionary(Set.of("compile", "compose", "alpha")));
        assertEquals(List.of("compile", "compose"), words.complete("go on ", "com", 10));
        assertEquals(List.of("alpha"), words.complete("go on com", "alp", 10));
    }

    @Test
    void aTypoOfHisOwnIsNotOfferedAfterASpace() {
        FakeHisMessages his = new FakeHisMessages(List.of("zqxv zqxv compile"));
        NextWords words = new NextWords(List.of(new HisWordCounts(his)), namesOf(),
            new Dictionary(Set.of("compile")));
        assertEquals(List.of("compile"), words.complete("go on ", null, 10));
    }

    @Test
    void theLimitCutsAfterTheTypoGuard() {
        FakeHisMessages his = new FakeHisMessages(List.of("typoa typoa typoa typob typob typoc valid"));
        NextWords words = new NextWords(List.of(new HisWordCounts(his)), namesOf(),
            new Dictionary(Set.of("valid")));
        assertEquals(List.of("valid"), words.complete("go on ", null, 2));
    }

    @Test
    void theLastWordOfBeforeIsThePrefix() {
        WordSource source = (prefix, limit) -> prefix.equals("ac") ? List.of("accept") : List.of();
        NextWords words = new NextWords(List.of(source), namesOf(),
            new Dictionary(Set.of("accept")));
        assertEquals(List.of("accept"), words.complete("This is ac", null, 10));
    }

    private static final class RecordingSource implements WordSource {
        final List<String> words;
        final List<Integer> limits = new ArrayList<>();

        RecordingSource(List<String> words) {
            this.words = words;
        }

        @Override
        public List<String> candidates(String prefix, int limit) {
            limits.add(limit);
            return words.subList(0, Math.min(limit, words.size()));
        }
    }

    @Test
    void theSourceIsAskedForAGrowingNumberWhileTheAnswerIsNotFull() {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            all.add("junk" + i);
        }
        all.addAll(List.of("good1", "good2", "good3"));
        RecordingSource source = new RecordingSource(all);
        NextWords next = new NextWords(List.of(source), namesOf(), new Dictionary(Set.of("good1", "good2", "good3")));
        assertEquals(List.of("good1", "good2"), next.complete("go", "", 2));
        assertTrue(source.limits.size() > 1, "the source was asked again: " + source.limits);
        assertTrue(source.limits.stream().allMatch(l -> l < Integer.MAX_VALUE), "no call asked for everything: " + source.limits);
        assertTrue(source.limits.stream().anyMatch(l -> l > 8), "a call asked for more than 8: " + source.limits);
    }

    @Test
    void aSourceWhoseFirstWordsPassIsAskedOnceWithEightWhenOneIsWanted() {
        RecordingSource source = new RecordingSource(List.of("good1", "good2", "good3"));
        NextWords next = new NextWords(List.of(source), namesOf(), new Dictionary(Set.of("good1", "good2", "good3")));
        assertEquals(List.of("good1"), next.complete("go", "", 1));
        assertEquals(List.of(8), source.limits);
    }

    @Test
    void theAnswerIsTheWalkOfAllCandidatesAfterTheGuardForLimitsOneToSix() {
        List<String> words = new ArrayList<>();
        Set<String> known = new HashSet<>();
        for (int i = 0; i < 25; i++) {
            String word = "w" + i;
            words.add(word);
            if (i % 3 != 0) {
                known.add(word);
            }
        }
        NextWords next = new NextWords(List.of(new RecordingSource(words)), namesOf(), new Dictionary(known));
        for (int limit = 1; limit <= 6; limit++) {
            List<String> expected = new ArrayList<>();
            for (String word : words) {
                if (known.contains(word)) {
                    expected.add(word);
                    if (expected.size() >= limit) {
                        break;
                    }
                }
            }
            assertEquals(expected, next.complete("go", "", limit), "limit " + limit);
        }
    }

    @Test
    void rankedWordsAnswerInTheirOriginalCaseInRankedOrder() {
        RankedWords ranked = new RankedWords(List.of("Apple", "apricot", "Banana"));
        assertEquals(List.of("Apple", "apricot"), ranked.candidates("a", 10));
        assertEquals(List.of("Apple", "apricot"), ranked.candidates("A", 10));
        assertEquals(List.of("Apple", "apricot"), ranked.candidates("ap", 10));
        assertEquals(List.of("Banana"), ranked.candidates("b", 10));
    }
}
