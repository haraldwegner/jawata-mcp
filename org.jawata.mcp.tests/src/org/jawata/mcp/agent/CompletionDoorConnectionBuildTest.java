package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step 3.6 W4 speed fix 2: opening a host connection builds the person's word counts and the project names on a thread
 * of their own, so the first request of the connection does not pay for them; a failing name feed does not reach the
 * connection.
 */
class CompletionDoorConnectionBuildTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Instant T1 = Instant.parse("2026-12-27T10:00:00Z");

    /** How many times the door took the transcript lane to read his texts (the lane is final, so the count is taken at the supplier). */
    private final AtomicInteger hisReads = new AtomicInteger();

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private String savedSwitch;
    private int turnNo;

    @BeforeEach
    void setUp() {
        savedSwitch = System.getProperty(TranscriptStore.ENABLED_PROPERTY);
        System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        store = H2ExperienceStore.openMemory();
        lane = new TranscriptStore(store);
    }

    @AfterEach
    void tearDown() {
        if (savedSwitch == null) {
            System.clearProperty(TranscriptStore.ENABLED_PROPERTY);
        } else {
            System.setProperty(TranscriptStore.ENABLED_PROPERTY, savedSwitch);
        }
        store.close();
    }

    /** Puts one of his messages into the store the door reads, so the words of it are known. */
    private void said(String his) {
        turnNo++;
        assertEquals(TranscriptStore.Appended.STORED, lane.append(new TranscriptStore.Turn("s1", "k" + turnNo,
            T1.plusSeconds(turnNo), "claude-code", "turn", his, "an agent text", List.of())));
    }

    /** A door that reads the given lane and the given names. */
    private CompletionDoor door(java.util.function.Supplier<Iterable<String>> names) {
        return new CompletionDoor(() -> {
            hisReads.incrementAndGet();
            return lane;
        }, names);
    }

    /** A streaming request ending in a word and one space, on the person's channel. */
    private static JsonNode answer(CompletionDoor door, String typed) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", typed);
        params.put("typed", typed);
        params.put("requestId", 1);
        return (JsonNode) door.answer(1, params, Channel.HOST).getResult();
    }

    /** Polls the condition for at most five seconds; true when it holds in time. */
    private static boolean waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= until) {
                return false;
            }
            Thread.sleep(20);
        }
        return true;
    }

    /**
     * Opening the connection reads his texts exactly once, on a thread of its own, and the read has ended within five
     * seconds.
     */
    @Test
    void openingTheConnectionBuildsHisCountsOnceInTheBackground() throws Exception {
        said("the the the");
        CompletionDoor door = door(() -> List.of());
        door.connectionOpened();
        assertTrue(waitFor(() -> hisReads.get() >= 1),
            "his counts were built within 5 seconds of the connection opening (reads " + hisReads.get() + ")");
        assertEquals(1, hisReads.get(), "his texts are read exactly once after the connection opens");
    }

    /**
     * The first streaming request after the connection's build, ending in a word and one space, reads his texts no more.
     */
    @Test
    void theFirstRequestAfterTheBuildReadsHisTextsNoMore() throws Exception {
        said("the the the");
        CompletionDoor door = door(() -> List.of());
        door.connectionOpened();
        assertTrue(waitFor(() -> hisReads.get() >= 1), "his counts were built within 5 seconds");
        answer(door, "I would like to zebr teh ");
        assertEquals(1, hisReads.get(), "the first request after the build adds no read of his texts");
    }

    /**
     * A name feed that throws does not make the connection fail, and the next request still answers.
     */
    @Test
    void aNameFeedThatThrowsDoesNotStopTheConnection() {
        said("the the the");
        CompletionDoor door = door(() -> {
            throw new IllegalStateException("the name feed is down");
        });
        door.connectionOpened();
        JsonNode answered = answer(door, "This is ");
        assertNotNull(answered, "the next request still answers after a failing name feed");
    }
}
