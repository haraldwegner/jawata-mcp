package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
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
}
