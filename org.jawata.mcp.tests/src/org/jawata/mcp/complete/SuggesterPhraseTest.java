package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SuggesterPhraseTest {

    private static final class FakeHisMessages implements HisMessages {
        private final List<String> messages;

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

    private static final class FakeNameFeed implements NameFeed {
        @Override
        public Iterable<String> names() {
            return List.of();
        }

        @Override
        public long generation() {
            return 1;
        }
    }

    @Test
    void thePhraseIsTheReferenceChainOverTheFullSortAndItsConfidenceIsWordsOverFive() {
        FakeHisMessages his = new FakeHisMessages(List.of("tea tea coffee coffee milk"));
        NextWords words = new NextWords(List.of(new HisWordCounts(his)), new ProjectNames(new FakeNameFeed()),
            new Dictionary(Set.of("tea", "coffee", "milk")));
        Suggester.Phrase phrase = Suggester.of(words).phrase("we ");
        // The reference chain over the full sort: coffee and tea both have count 2, and coffee comes first by word. The next step asks
        // with the empty prefix again and gets coffee again, so the chain stops with one word, which the phrase must equal.
        List<String> reference = List.of("coffee");
        assertEquals(reference, phrase.words());
        assertEquals(reference.size() / 5.0, phrase.confidence(), 1e-9);
    }
}
