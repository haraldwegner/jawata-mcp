package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 3.1b: {@link TranscriptStore#hisMessages(Instant)} answers the texts he typed, across all sessions,
 * oldest first, from a given time on.
 */
class TranscriptStoreHisMessagesTest {

    private static final Instant T1 = Instant.parse("2026-10-17T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-10-17T11:00:00Z");
    private static final Instant T3 = Instant.parse("2026-10-17T12:00:00Z");

    private H2ExperienceStore store;
    private TranscriptStore lane;
    private String savedSwitch;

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

    private void turn(String session, String key, Instant ts, String his, String agent, List<String> tools) {
        assertEquals(TranscriptStore.Appended.STORED, lane.append(
            new TranscriptStore.Turn(session, key, ts, "claude-code", "turn", his, agent, tools)));
    }

    @Test
    @DisplayName("3.1b: a turn with his text, an agent text and a tool line answers only his text")
    void onlyHisTextIsAnswered() {
        turn("s1", "k1", T1, "what he typed", "what the agent said", List.of("Read plan.md ok"));

        assertEquals(List.of("what he typed"), lane.hisMessages(null));
    }

    @Test
    @DisplayName("3.1b: two sessions answer their messages oldest first across the sessions")
    void sessionsAreMergedOldestFirst() {
        turn("sB", "k1", T1, "first, session B", "a", List.of());
        turn("sA", "k1", T2, "second, session A", "a", List.of());
        turn("sB", "k2", T3, "third, session B", "a", List.of());

        assertEquals(List.of("first, session B", "second, session A", "third, session B"),
            lane.hisMessages(null));
    }

    @Test
    @DisplayName("3.1b: a since equal to the second turn's time includes it and excludes the first")
    void sinceIsInclusive() {
        turn("s1", "k1", T1, "one", "a", List.of());
        turn("s1", "k2", T2, "two", "a", List.of());
        turn("s1", "k3", T3, "three", "a", List.of());

        assertEquals(List.of("two", "three"), lane.hisMessages(T2));
    }

    @Test
    @DisplayName("3.1b: a since after the last turn answers an empty list")
    void sinceAfterTheLastTurnAnswersEmpty() {
        turn("s1", "k1", T1, "one", "a", List.of());
        turn("s1", "k2", T2, "two", "a", List.of());

        List<String> answered = lane.hisMessages(T3);
        assertTrue(answered.isEmpty(), "answered " + answered);
    }

    @Test
    @DisplayName("3.1b: a null since answers all his messages")
    void nullSinceAnswersAll() {
        turn("s1", "k1", T1, "one", "a", List.of());
        turn("s2", "k1", T2, "two", "a", List.of());

        assertEquals(List.of("one", "two"), lane.hisMessages(null));
    }

    @Test
    @DisplayName("3.1b: a lane that is off answers an empty list")
    void aLaneThatIsOffAnswersEmpty() {
        turn("s1", "k1", T1, "one", "a", List.of());
        System.setProperty(TranscriptStore.ENABLED_PROPERTY, "off");

        List<String> answered = lane.hisMessages(null);
        assertTrue(answered.isEmpty(), "answered " + answered);
    }

    @Test
    @DisplayName("3.1b: a turn with no HE segment adds nothing")
    void aTurnWithoutHisTextAddsNothing() {
        turn("s1", "k1", T1, "", "only the agent spoke", List.of("Read plan.md ok"));
        turn("s1", "k2", T2, "he typed this", "a", List.of());

        assertEquals(List.of("he typed this"), lane.hisMessages(null));
    }
}
