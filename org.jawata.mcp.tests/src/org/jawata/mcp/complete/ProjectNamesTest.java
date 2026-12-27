package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProjectNamesTest {

    private static final class FakeNameFeed implements NameFeed {
        final List<String> fed = new ArrayList<>();
        long generation = 1;
        int reads;

        @Override
        public Iterable<String> names() {
            reads++;
            return List.copyOf(fed);
        }

        @Override
        public long generation() {
            return generation;
        }
    }

    @Test
    void namesStartingWithThePrefixAreOfferedWholeInAscendingOrder() {
        FakeNameFeed feed = new FakeNameFeed();
        feed.fed.addAll(List.of("Transfer", "TranscriptStore", "Transient", "Other"));
        ProjectNames names = new ProjectNames(feed);
        assertEquals(List.of("TranscriptStore", "Transfer", "Transient"), names.candidates("Trans", 10));
    }

    @Test
    void thePrefixMatchesCaseInsensitivelyButTheNameIsOfferedAsWritten() {
        FakeNameFeed feed = new FakeNameFeed();
        feed.fed.add("TranscriptStore");
        ProjectNames names = new ProjectNames(feed);
        assertEquals(List.of("TranscriptStore"), names.candidates("trans", 10));
    }

    @Test
    void containsIsTrueForAFedNameAndFalseForAPartOfIt() {
        FakeNameFeed feed = new FakeNameFeed();
        feed.fed.add("TranscriptStore");
        ProjectNames names = new ProjectNames(feed);
        assertTrue(names.contains("TranscriptStore"));
        assertFalse(names.contains("Transcript"));
    }

    @Test
    void theLimitIsHonoured() {
        FakeNameFeed feed = new FakeNameFeed();
        feed.fed.addAll(List.of("Ta1", "Ta2", "Ta3"));
        ProjectNames names = new ProjectNames(feed);
        assertEquals(2, names.candidates("Ta", 2).size());
    }

    @Test
    void theNamesAreReadAgainOnlyWhenTheGenerationChanged() {
        FakeNameFeed feed = new FakeNameFeed();
        feed.fed.add("Alpha1");
        ProjectNames names = new ProjectNames(feed);

        names.candidates("Al", 10);
        assertEquals(1, feed.reads);

        names.candidates("Al", 10);
        assertEquals(1, feed.reads);

        feed.fed.add("Alpha2");
        feed.generation = 2;
        List<String> offered = names.candidates("Al", 10);
        assertEquals(2, feed.reads);
        assertTrue(offered.contains("Alpha2"));
    }
}
