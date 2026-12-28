package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2f S6 (c), spec D14 item 23 (b) and (c): how a correction of an ended worker goes on. The rule lives once, in
 * {@link EndedWork#continuedBy}: in the worker's own session up to 80 % of its seat's replace-at size, from the engine's record of the worker
 * above it, and not at all when the correction's files share none with the files the worker changed. A pm idle for an hour starts from the
 * record whatever its size.
 */
class EndedWorkTest {

    private static final long REPLACE_AT = 256_000L;
    private static final long NOW = 10_000_000_000L;
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String CALL = "{\"seat\":\"dev\",\"brief\":\"Fix the rounding in Price\",\"workingDirectory\":\"/w\",\"claims\":[\"/w/src/Price.java\"]}";
    private static final String ANSWER = "{\"plan\":\"plan-a\",\"cleanExit\":true,\"answer\":\"I did it.\\nREPORT: rounded half up in Price\","
        + "\"changedFiles\":[\"src/Price.java\"],\"changes\":[{\"path\":\"src/Price.java\",\"oldText\":\"OLDCODE\",\"newText\":\"NEWCODE\"}],"
        + "\"stepsPassed\":1,\"stepsDeclared\":1,\"gates\":[{\"tool\":\"run_tests\",\"answered\":true,\"errorCount\":0}]}";

    private static EndedWork endedWorkOf(String seat, long contextTokens, long endedAtMs) {
        return endedWorkOf(seat, contextTokens, endedAtMs, true, false);
    }

    private static EndedWork endedWorkOf(String seat, long contextTokens, long endedAtMs, boolean clean, boolean reachedItsSize) {
        try {
            JsonNode call = JSON.readTree(CALL);
            return new EndedWork(call, "s-1", "Anna", seat, "lead-1", ANSWER, contextTokens, clean, reachedItsSize, endedAtMs);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("P1: a worker at 150,000 of 256,000 tokens goes on in its own session, under its own name")
    void aWorkerBelowEightyPercentGoesOnInItsSession() {
        Continuation how = endedWorkOf("dev", 150_000L, NOW - 1_000L).continuedBy("the rounding is still wrong", List.of("/w/src/Price.java"), REPLACE_AT, NOW);

        Continuation.InItsSession inItsSession = assertInstanceOf(Continuation.InItsSession.class, how);
        assertEquals("s-1", inItsSession.session());
        assertEquals("Anna", inItsSession.name());
    }

    @Test
    @DisplayName("P2: a worker at 220,000 of 256,000 tokens starts from the record: task, correction, a diff, a check with its result, the last report")
    void aWorkerAboveEightyPercentStartsFromItsRecord() {
        Continuation how = endedWorkOf("dev", 220_000L, NOW - 1_000L).continuedBy("the rounding is still wrong", List.of("/w/src/Price.java"), REPLACE_AT, NOW);

        Continuation.FromTheRecord fromTheRecord = assertInstanceOf(Continuation.FromTheRecord.class, how);
        assertEquals("Anna", fromTheRecord.name());
        String text = fromTheRecord.text();
        assertTrue(text.contains("Fix the rounding in Price"), "the task is in the record: " + text);
        assertTrue(text.contains("the rounding is still wrong"), "the correction is in the record: " + text);
        assertTrue(text.contains("src/Price.java") && text.contains("OLDCODE") && text.contains("NEWCODE"), "a changed file with its diff is in the record: " + text);
        assertTrue(text.contains("run_tests: passed"), "a check with its result is in the record: " + text);
        assertTrue(text.contains("rounded half up in Price"), "the last report is in the record: " + text);
    }

    @Test
    @DisplayName("P3: a correction whose files share none with the files the worker changed is refused, and the sentence names the fresh hire")
    void aCorrectionOfOtherFilesIsRefusedWithTheFreshHire() {
        Continuation how = endedWorkOf("dev", 150_000L, NOW - 1_000L).continuedBy("fix the docs", List.of("/w/docs/Other.md"), REPLACE_AT, NOW);

        Continuation.Refused refused = assertInstanceOf(Continuation.Refused.class, how);
        assertTrue(refused.sentence().contains("fixes=plan-a"), "the sentence names the fresh hire: " + refused.sentence());
    }

    @Test
    @DisplayName("K1: an ended worker that did not end clean, or reached its size, is kept for a correction and answered by endedWorkOf")
    void anEndedWorkerThatDidNotEndCleanIsStillKept() {
        EndedWork notClean = endedWorkOf("dev", 150_000L, NOW, false, false);
        EndedWork reachedItsSize = endedWorkOf("dev", 250_000L, NOW, true, true);

        HireRegistry.shared().keepForACorrection("plan-kept-not-clean", notClean);
        HireRegistry.shared().keepForACorrection("plan-kept-reached-size", reachedItsSize);

        assertEquals(java.util.Optional.of(notClean), HireRegistry.shared().endedWorkOf("plan-kept-not-clean"));
        assertEquals(java.util.Optional.of(reachedItsSize), HireRegistry.shared().endedWorkOf("plan-kept-reached-size"));
        assertTrue(HireRegistry.shared().endedWorkOf("plan-never-kept").isEmpty());
    }

    @Test
    @DisplayName("P4: a pm idle for one hour or more starts from the record whatever its size; one millisecond short of the hour it goes on in its session")
    void aPmIdleForAnHourStartsFromItsRecord() {
        Continuation idle = endedWorkOf("pm", 10_000L, NOW - 3_600_000L).continuedBy("the plan was wrong", List.of("/w/src/Price.java"), REPLACE_AT, NOW);
        Continuation justBelow = endedWorkOf("pm", 10_000L, NOW - 3_599_999L).continuedBy("the plan was wrong", List.of("/w/src/Price.java"), REPLACE_AT, NOW);
        Continuation developerIdle = endedWorkOf("dev", 10_000L, NOW - 3_600_000L).continuedBy("the plan was wrong", List.of("/w/src/Price.java"), REPLACE_AT, NOW);

        assertInstanceOf(Continuation.FromTheRecord.class, idle);
        assertInstanceOf(Continuation.InItsSession.class, justBelow);
        assertInstanceOf(Continuation.InItsSession.class, developerIdle);
    }
}
