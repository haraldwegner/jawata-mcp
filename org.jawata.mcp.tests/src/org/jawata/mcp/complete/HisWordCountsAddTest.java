package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** W4b A1a instruction 2: {@link HisWordCounts#addMessage} adds one message to built counts without reading the lane again. */
class HisWordCountsAddTest {

    /** A stand-in lane that counts how often its messages were read. */
    private static final class CountingLane implements HisMessages {
        final List<String> messages = new ArrayList<>();
        long generation = 1;
        int reads;

        CountingLane(List<String> initial) {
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

    /** After the build a message adds its words to the counts and the lane is not read again. */
    @Test
    void anAddedMessageRaisesTheCountsAndTheLaneIsNotReadAgain() {
        CountingLane lane = new CountingLane(List.of("zorbal"));
        HisWordCounts counts = new HisWordCounts(lane);
        assertEquals(1, counts.counts().get("zorbal"));
        assertEquals(1, lane.reads);

        counts.addMessage("zorbal zorbal");

        assertEquals(3, counts.counts().get("zorbal"));
        assertEquals(1, lane.reads);
    }

    /** A word added twice is offered before a word added once, though alphabetical order alone would put the other first. */
    @Test
    void aWordAddedTwiceRanksBeforeAWordAddedOnce() {
        CountingLane lane = new CountingLane(List.of("alpha"));
        HisWordCounts counts = new HisWordCounts(lane);
        counts.candidates("zor", 10);

        counts.addMessage("zorbal zorbak zorbal");

        assertEquals(List.of("zorbal", "zorbak"), counts.candidates("zor", 10));
    }

    /** A message added before the first build changes nothing: the later build counts the lane's messages only. */
    @Test
    void aMessageAddedBeforeTheFirstBuildIsIgnored() {
        CountingLane lane = new CountingLane(List.of("alpha"));
        HisWordCounts counts = new HisWordCounts(lane);

        counts.addMessage("zorbal zorbal");

        assertEquals(0, lane.reads);
        assertFalse(counts.counts().containsKey("zorbal"));
        assertEquals(1, counts.counts().get("alpha"));
        assertEquals(1, lane.reads);
    }

    /** A new generation rebuilds from the lane and drops the words that were only added. */
    @Test
    void aNewGenerationRebuildsFromTheLaneAndDropsAddedWords() {
        CountingLane lane = new CountingLane(List.of("alpha"));
        HisWordCounts counts = new HisWordCounts(lane);
        counts.counts();
        counts.addMessage("zorbal zorbal");
        assertEquals(2, counts.counts().get("zorbal"));

        lane.generation = 2;

        assertFalse(counts.counts().containsKey("zorbal"));
        assertEquals(1, counts.counts().get("alpha"));
        assertEquals(2, lane.reads);
    }
}
