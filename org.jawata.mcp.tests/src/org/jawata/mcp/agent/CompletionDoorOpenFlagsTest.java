package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * C3 engine P1: a connection tells the door its model flag; with the flag off the door loads, warms and feeds nothing for
 * that connection, a flip to off releases the model, and a flip to on loads it again.
 */
class CompletionDoorOpenFlagsTest {

    /** A stand-in next-token model that counts its feeds. */
    private static final class CountingSource implements LogitSource {
        private static final String[] WORDS = {"the", "actually", "this", "and"};
        private final AtomicInteger seen = new AtomicInteger();

        @Override
        public long[] encode(String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return new long[0];
            }
            String[] words = trimmed.split("\\s+");
            long[] ids = new long[words.length];
            for (int i = 0; i < words.length; i++) {
                ids[i] = words[i].hashCode() & 0xffffffffL;
            }
            return ids;
        }

        @Override
        public long newlineId() {
            return -1L;
        }

        @Override
        public int vocabularySize() {
            return WORDS.length;
        }

        @Override
        public String word(int id) {
            return WORDS[id];
        }

        @Override
        public float[] feed(long[] ids, int start) {
            seen.incrementAndGet();
            return new float[] {0.4f, 0.3f, 0.2f, 0.1f};
        }

        @Override
        public long forwardCalls() {
            return seen.get();
        }
    }

    private final List<CompletionDoor> doors = new ArrayList<>();

    /** The stand-in connection that closes whatever chat a test left open. */
    private final Object closingConnection = new Object();

    @AfterEach
    void closeEverything() {
        doors.forEach(door -> door.chatClosed(closingConnection));
    }

    /** A door over the stand-in with its loader installed and no chat open. */
    private CompletionDoor doorOver(CountingSource source) {
        CompletionDoor door = new CompletionDoor(() -> null, () -> List.of());
        doors.add(door);
        door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
        return door;
    }

    private static void settle() throws InterruptedException {
        Thread.sleep(300);
    }

    /** (1) With the model flag off, opening a chat loads, warms and feeds nothing. */
    @Test
    void chatOpenedWithTheModelFlagOffLoadsWarmsAndFeedsNothing() throws Exception {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object connection = new Object();

        door.flagsChanged(connection, false);
        door.chatOpened(connection);

        assertEquals(0, door.modelSlot().loads(), "the loader must not run");
        assertFalse(door.modelSlot().isLoaded());
        settle();
        assertEquals(0, source.forwardCalls(), "nothing may be warmed or fed");
    }

    /** (2) With both flags on (the default), opening a chat loads the model as before. */
    @Test
    void chatOpenedWithTheModelFlagOnLoadsAsToday() {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object connection = new Object();

        door.chatOpened(connection);

        assertEquals(1, door.modelSlot().loads());
        assertTrue(door.modelSlot().isLoaded());
    }

    /** (3) A flip to off after the model is loaded releases it. */
    @Test
    void aFlipToOffReleasesTheLoadedModel() {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object connection = new Object();
        door.chatOpened(connection);
        assertTrue(door.modelSlot().isLoaded(), "the model is loaded before the flip");

        door.flagsChanged(connection, false);

        assertFalse(door.modelSlot().isLoaded(), "the flip to off must release the model");
    }

    /** (4) His message and a resumed context feed nothing while the model flag is off, though a model sits in the slot. */
    @Test
    void hisMessageAndResumedContextFeedNothingWhileTheModelFlagIsOff() throws Exception {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object connection = new Object();
        door.flagsChanged(connection, false);
        door.chatOpened(connection);
        door.modelSlot().chatOpened();
        assertNotNull(door.modelSlot().current(), "the slot is loaded by hand so a feed could happen");
        long before = source.forwardCalls();

        door.hisMessageArrived("one two three four five");
        settle();
        door.contextResumed("six seven", "eight nine ten");
        settle();

        assertEquals(before, source.forwardCalls(), "no feed while the model flag is off");
    }
}
