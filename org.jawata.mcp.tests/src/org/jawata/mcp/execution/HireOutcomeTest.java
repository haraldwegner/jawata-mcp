package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.OptionalInt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.jawata.mcp.execution.HireOutcome.Kind;

/**
 * FX-E5 part a: the six kinds an ended hire can have, the words each says on a row or a title and the label each is counted under, and how
 * one kind is worked out from the reasons, the limit and the changed-file count of the hire's answer.
 */
class HireOutcomeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final List<String> REASONS = List.of("checks: 0 of 1 passed");

    @Test
    @DisplayName("FX-E5 (1): every kind says its words and is counted under its label, as the table of the decision has them")
    void everyKindHasItsWordsAndItsCountedLabel() {
        assertAll(
            () -> assertEquals("done", Kind.DONE.words()),
            () -> assertEquals("done", Kind.DONE.counted()),
            () -> assertEquals("not proven, work kept", Kind.NOT_PROVEN.words()),
            () -> assertEquals("not proven", Kind.NOT_PROVEN.counted()),
            () -> assertEquals("ended at its limit, work kept", Kind.LIMIT_KEPT.words()),
            () -> assertEquals("ended at its limit", Kind.LIMIT_KEPT.counted()),
            () -> assertEquals("ended at its limit, nothing changed", Kind.LIMIT_NOTHING.words()),
            () -> assertEquals("ended at its limit", Kind.LIMIT_NOTHING.counted()),
            () -> assertEquals("nothing done", Kind.NOTHING_DONE.words()),
            () -> assertEquals("nothing done", Kind.NOTHING_DONE.counted()),
            () -> assertEquals("ended with its session, not known", Kind.CUT_OFF.words()),
            () -> assertEquals("not known", Kind.CUT_OFF.counted()));
    }

    @Test
    @DisplayName("FX-E5 (2): the ACP status is failed only for a hire that left nothing, and completed for every other kind")
    void theAcpStatusIsFailedOnlyWhenNothingWasLeft() {
        assertAll(
            () -> assertEquals("failed", Kind.NOTHING_DONE.acpStatus()),
            () -> assertEquals("failed", Kind.LIMIT_NOTHING.acpStatus()),
            () -> assertEquals("completed", Kind.DONE.acpStatus()),
            () -> assertEquals("completed", Kind.NOT_PROVEN.acpStatus()),
            () -> assertEquals("completed", Kind.LIMIT_KEPT.acpStatus()),
            () -> assertEquals("completed", Kind.CUT_OFF.acpStatus()));
    }

    @Test
    @DisplayName("FX-E5 (3): a hire with no reasons is done, whatever its limit and its changed-file count say")
    void noReasonsIsDoneWhateverTheLimitAndTheCountSay() {
        assertAll(
            () -> assertEquals(Kind.DONE, HireOutcome.kindOf(List.of(), false, OptionalInt.of(3))),
            () -> assertEquals(Kind.DONE, HireOutcome.kindOf(List.of(), false, OptionalInt.of(0))),
            () -> assertEquals(Kind.DONE, HireOutcome.kindOf(List.of(), true, OptionalInt.of(3))),
            () -> assertEquals(Kind.DONE, HireOutcome.kindOf(List.of(), true, OptionalInt.of(0))),
            () -> assertEquals(Kind.DONE, HireOutcome.kindOf(List.of(), false, OptionalInt.empty())),
            () -> assertEquals(Kind.DONE, HireOutcome.kindOf(List.of(), true, OptionalInt.empty())));
    }

    @Test
    @DisplayName("FX-E5 (4): reasons and not at its limit: files changed is not proven, none changed is nothing done, an unknown count is work kept")
    void reasonsWithoutALimitAreNotProvenOrNothingDone() {
        assertAll(
            () -> assertEquals(Kind.NOT_PROVEN, HireOutcome.kindOf(REASONS, false, OptionalInt.of(3))),
            () -> assertEquals(Kind.NOTHING_DONE, HireOutcome.kindOf(REASONS, false, OptionalInt.of(0))),
            () -> assertEquals(Kind.NOT_PROVEN, HireOutcome.kindOf(REASONS, false, OptionalInt.empty())));
    }

    @Test
    @DisplayName("FX-E5 (5): reasons and at its limit: files changed is limit kept, none changed is limit nothing, an unknown count is limit kept")
    void reasonsAtTheLimitAreLimitKeptOrLimitNothing() {
        assertAll(
            () -> assertEquals(Kind.LIMIT_KEPT, HireOutcome.kindOf(REASONS, true, OptionalInt.of(3))),
            () -> assertEquals(Kind.LIMIT_NOTHING, HireOutcome.kindOf(REASONS, true, OptionalInt.of(0))),
            () -> assertEquals(Kind.LIMIT_KEPT, HireOutcome.kindOf(REASONS, true, OptionalInt.empty())));
    }

    @Test
    @DisplayName("FX-E5 (6): an answer is read as the table says, including the older answers with no limit and no count")
    void anAnswerIsReadAsTheTableSays() throws Exception {
        String failedChecks = "\"cleanExit\":true,\"answer\":\"text\",\"stepsPassed\":0,\"stepsDeclared\":1";
        assertAll(
            () -> assertEquals(Kind.DONE, HireOutcome.kindOf(JSON.readTree(
                "{\"cleanExit\":true,\"answer\":\"text\",\"stepsPassed\":1,\"stepsDeclared\":1,\"changedFileCount\":0,\"limitReachedAt\":9}")),
                "an answer with no reasons is done, even at a limit"),
            () -> assertEquals(Kind.NOT_PROVEN, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + ",\"changedFileCount\":2}")),
                "no limit, two files changed"),
            () -> assertEquals(Kind.NOTHING_DONE, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + ",\"changedFileCount\":0}")),
                "no limit, no file changed"),
            () -> assertEquals(Kind.NOT_PROVEN, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + "}")),
                "an answer with no changedFileCount reads as work kept, never as nothing changed"),
            () -> assertEquals(Kind.LIMIT_KEPT, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + ",\"limitReachedAt\":5,\"changedFileCount\":2}")),
                "limitReachedAt only, two files changed"),
            () -> assertEquals(Kind.LIMIT_KEPT, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + ",\"cutAt\":5,\"changedFileCount\":2}")),
                "cutAt only, two files changed"),
            () -> assertEquals(Kind.LIMIT_NOTHING, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + ",\"limitReachedAt\":5,\"changedFileCount\":0}")),
                "limitReachedAt only, no file changed"),
            () -> assertEquals(Kind.LIMIT_NOTHING, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + ",\"cutAt\":5,\"changedFileCount\":0}")),
                "cutAt only, no file changed"),
            () -> assertEquals(Kind.LIMIT_KEPT, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + ",\"cutAt\":5}")),
                "at its limit with no changedFileCount reads as work kept"),
            () -> assertEquals(Kind.NOT_PROVEN, HireOutcome.kindOf(JSON.readTree("{" + failedChecks + ",\"limitReachedAt\":null,\"cutAt\":null,\"changedFileCount\":\"two\"}")),
                "a null limit is no limit and a count that is not a number is no count"));
    }

    @Test
    @DisplayName("FX-E5 (7): no word a row or a title says and no label a count uses contains the word failed")
    void noKindSaysFailed() {
        for (Kind kind : Kind.values()) {
            assertFalse(kind.words().contains("failed"), kind + " words: " + kind.words());
            assertFalse(kind.counted().contains("failed"), kind + " counted: " + kind.counted());
        }
    }
}
