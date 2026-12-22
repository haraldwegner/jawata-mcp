package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayHarnessTest {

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

    private static NextWords wordsTunedOn(String tune, Set<String> dictionary) {
        HisWordCounts counts = new HisWordCounts(new FakeHisMessages(List.of(tune)));
        return new NextWords(List.of(counts), new ProjectNames(new FakeNameFeed()),
            new Dictionary(dictionary));
    }

    @Test
    void replayCountsTypedKeysAndSavedKeysOverTwoMessages() {
        NextWords words = wordsTunedOn("compile compile compose", Set.of("compile", "compose", "it"));
        ReplayHarness.Result result = ReplayHarness.replay(words, List.of("compose", "compile it"), 5);
        assertEquals(2, result.messages());
        assertEquals(17, result.typed());
        assertEquals(12, result.saved());
        assertEquals(6.0, result.savedPerMessage());
    }

    @Test
    void withLimitOneOnlyTheTopWordIsOfferedSoSavedIsSeven() {
        NextWords words = wordsTunedOn("compile compile compose", Set.of("compile", "compose", "it"));
        ReplayHarness.Result result = ReplayHarness.replay(words, List.of("compose", "compile it"), 1);
        assertEquals(7, result.saved());
        assertEquals(3.5, result.savedPerMessage());
    }

    @Test
    void anAcceptanceThatSavesNothingIsNotCounted() {
        NextWords words = wordsTunedOn("a a", Set.of("a"));
        ReplayHarness.Result result = ReplayHarness.replay(words, List.of("a"), 5);
        assertEquals(1, result.messages());
        assertEquals(1, result.typed());
        assertEquals(0, result.saved());
    }

    @Test
    void aWordTypedInAnotherCaseIsStillFound() {
        NextWords words = wordsTunedOn("compile", Set.of("compile"));
        ReplayHarness.Result result = ReplayHarness.replay(words, List.of("Compile"), 5);
        assertEquals(6, result.saved());
    }

    @Test
    void anEmptyListOfMessagesGivesZeros() {
        NextWords words = wordsTunedOn("compile", Set.of("compile"));
        ReplayHarness.Result result = ReplayHarness.replay(words, List.of(), 5);
        assertEquals(0, result.messages());
        assertEquals(0, result.typed());
        assertEquals(0, result.saved());
        assertEquals(0.0, result.savedPerMessage());
    }

    @Test
    void readMessagesUnescapesLinesAndSkipsBlankOnes(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("messages.txt");
        String text = "compose\n\ncompile it\na\\nb\nc\\\\d\n\u00e9tudes\n";
        Files.writeString(file, text, StandardCharsets.UTF_8);
        assertEquals(List.of("compose", "compile it", "a\nb", "c\\d", "\u00e9tudes"),
            ReplayHarness.readMessages(file));
    }
}
