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
 * C3 engine P1 and C3 fix round 2 (R2-1), in the order production has: a chat opens first and its flags arrive after. Opening a
 * chat loads nothing; the model is loaded at the first flags message that switches it on or at the first request that wants it;
 * with the model flag off nothing is loaded, warmed or fed, a flip to off releases the model, and a release that waits for a
 * load in flight does not hold up the next chat's open.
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

    /** A completion request of the host that wants the model: typed letters and no listed name, as CompletionDoorModelTest sends it. */
    private static void aRequestThatWantsTheModel(CompletionDoor door) {
        com.fasterxml.jackson.databind.node.ObjectNode params = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        params.put("before", "This is ");
        params.put("prefix", "ac");
        door.answer(1, params, Channel.HOST);
    }

    /** (a) Opening a chat and then switching its model flag off loads, warms and feeds nothing. */
    @Test
    void chatOpenedThenTheModelFlagOffLoadsWarmsAndFeedsNothing() throws Exception {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object connection = new Object();

        door.chatOpened(connection);
        door.flagsChanged(connection, true, false);

        assertEquals(0, door.modelSlot().loads(), "the loader must not run");
        assertFalse(door.modelSlot().isLoaded());
        settle();
        assertEquals(0, source.forwardCalls(), "nothing may be warmed or fed");
    }

    /** (b) Opening a chat alone loads nothing. */
    @Test
    void chatOpenedAloneLoadsNothing() {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);

        door.chatOpened(new Object());

        assertEquals(0, door.modelSlot().loads(), "an open loads nothing");
        assertFalse(door.modelSlot().isLoaded());
    }

    /** (c) The first flags message that switches the model on loads it once; a second one loads nothing more. */
    @Test
    void theFirstFlagsOnAfterTheOpenLoadTheModelOnce() {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object connection = new Object();
        door.chatOpened(connection);

        door.flagsChanged(connection, true, true);

        assertEquals(1, door.modelSlot().loads());
        assertTrue(door.modelSlot().isLoaded());
        door.flagsChanged(connection, true, true);
        assertEquals(1, door.modelSlot().loads(), "a second flags message loads nothing more");
    }

    /** (d) With no flags message, the first request that wants the model loads it, once. */
    @Test
    void theFirstRequestThatWantsTheModelLoadsItOnce() {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        door.chatOpened(new Object());
        assertEquals(0, door.modelSlot().loads(), "nothing is loaded before the request");

        aRequestThatWantsTheModel(door);

        assertEquals(1, door.modelSlot().loads());
        assertTrue(door.modelSlot().isLoaded());
        aRequestThatWantsTheModel(door);
        assertEquals(1, door.modelSlot().loads(), "a second request loads nothing more");
    }

    /** (e) After the last chat closed, the next request that wants the model loads it again. */
    @Test
    void afterTheLastChatClosedTheNextRequestLoadsAgain() {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object first = new Object();
        door.chatOpened(first);
        aRequestThatWantsTheModel(door);
        assertEquals(1, door.modelSlot().loads(), "the first request loaded the model");
        door.chatClosed(first);
        assertFalse(door.modelSlot().isLoaded(), "the last chat closing releases the model");

        door.chatOpened(first);
        assertEquals(1, door.modelSlot().loads(), "the second open loads nothing");
        aRequestThatWantsTheModel(door);

        assertEquals(2, door.modelSlot().loads(), "the model is reloaded by the request after the last chat closed");
        assertTrue(door.modelSlot().isLoaded());
    }

    /** (g) A request before any chat is open loads nothing and does not use up the load: the first request after an open loads once. */
    @Test
    void aRequestBeforeAnyChatIsOpenDoesNotUseUpTheLoad() {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);

        aRequestThatWantsTheModel(door);
        assertEquals(0, door.modelSlot().loads(), "no chat is open, nothing may load");
        door.chatOpened(new Object());
        assertEquals(0, door.modelSlot().loads(), "the open loads nothing");
        aRequestThatWantsTheModel(door);

        assertEquals(1, door.modelSlot().loads(), "the first request with a chat open loads once");
        assertTrue(door.modelSlot().isLoaded());
    }

    /**
     * (f) The flags off of the first connection wait for the load in flight (the release waits), and a second chat's open returns
     * all the same, within the bound, while that wait goes on.
     */
    @Test
    void aSecondChatOpensWhileTheFirstConnectionsReleaseWaitsForTheLoad() throws Exception {
        CountingSource source = new CountingSource();
        CompletionDoor door = new CompletionDoor(() -> null, () -> List.of());
        doors.add(door);
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch freed = new java.util.concurrent.CountDownLatch(1);
        door.modelSlot().install(() -> {
            entered.countDown();
            try {
                freed.await(20, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new CompletionModel(new ModelWords(source));
        });
        Object first = new Object();
        Object second = new Object();
        Thread release = new Thread(() -> door.flagsChanged(first, true, false), "test-release");
        Thread opener = new Thread(() -> door.chatOpened(second), "test-second-open");
        try {
            door.chatOpened(first);
            door.flagsChanged(first, true, true);
            assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS), "the load is in flight and blocked");
            release.start();
            settle();

            opener.start();
            opener.join(3000);

            assertFalse(opener.isAlive(), "the second chat's open must return while the release waits for the load");
        } finally {
            freed.countDown();
            release.join(5000);
            opener.join(5000);
        }
        assertFalse(release.isAlive(), "the release ends once the load is freed");
    }

    /** (2) With the model flag on, the first flags message after the open loads the model. */
    @Test
    void chatOpenedWithTheModelFlagOnLoadsAtTheFlags() {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object connection = new Object();

        door.chatOpened(connection);
        door.flagsChanged(connection, true, true);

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
        door.flagsChanged(connection, true, true);
        assertTrue(door.modelSlot().isLoaded(), "the model is loaded before the flip");

        door.flagsChanged(connection, true, false);

        assertFalse(door.modelSlot().isLoaded(), "the flip to off must release the model");
    }

    /** (4) His message and a resumed context feed nothing while the model flag is off, though a model sits in the slot. */
    @Test
    void hisMessageAndResumedContextFeedNothingWhileTheModelFlagIsOff() throws Exception {
        CountingSource source = new CountingSource();
        CompletionDoor door = doorOver(source);
        Object connection = new Object();
        door.chatOpened(connection);
        door.flagsChanged(connection, true, false);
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
