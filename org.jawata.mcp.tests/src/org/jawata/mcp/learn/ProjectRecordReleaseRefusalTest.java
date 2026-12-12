package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.Refusal;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** R1.1 E1: the record answers why its order does not let a repository release, with the order's own sentences, and decides the two-repository threshold once. */
class ProjectRecordReleaseRefusalTest {

    private static final String FIRST = "/work/engine";
    private static final String SECOND = "/work/plans";
    private static final String HEAD = "bbbb2222";
    private static final String NONE_HELD = "a release order is needed and none is held";

    private static ProjectRecord recordShipping(List<String> repositories) {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(record.addSprint("s1").addStage("st1", "", "title", "origin", "", true, "", repositories), "CONTROL: the stage was not added");
        assertTrue(record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, Instant.parse("2026-12-12T10:00:00Z")).applied(), "CONTROL: the order was not opened");
        return record;
    }

    @Test
    @DisplayName("an empty record refuses a release NO_RELEASE_WORD with the none-held sentence, and its order question answers the same sentence")
    void anEmptyRecordHoldsNoOrder() {
        ProjectRecord record = ProjectRecord.inMemory();

        assertEquals(Optional.of(new Refusal("NO_RELEASE_WORD", NONE_HELD)), record.releaseRefusal(FIRST, HEAD, "v1.0"));
        assertEquals(Optional.of(NONE_HELD), record.noOpenOrderFor("v1.0"));
    }

    @Test
    @DisplayName("noOpenOrderFor answers the tag text for another tag, the state text for an ended and a used order, and nothing for an open fitting order")
    void noOpenOrderForAnswersTheOrderTexts() {
        ProjectRecord open = ProjectRecord.inMemory();
        assertTrue(open.openReleaseOrder(Channel.HOST, "v1.0", How.TYPED_WORD, Instant.parse("2026-12-12T10:00:00Z")).applied(), "CONTROL: no order");

        assertEquals(Optional.empty(), open.noOpenOrderFor("v1.0"));
        assertEquals(Optional.of("a release order is needed for this tag, and the chat's open order is for v1.0"), open.noOpenOrderFor("v2.0"));
        assertTrue(open.endReleaseOrder("a red gate"), "CONTROL: not ended");
        assertEquals(State.ENDED, open.releaseOrder().orElseThrow().state());
        assertEquals(Optional.of("a release order is needed, and the chat's order is ENDED"), open.noOpenOrderFor("v1.0"));

        ProjectRecord used = ProjectRecord.inMemory();
        assertTrue(used.openReleaseOrder(Channel.HOST, "v1.0", How.TYPED_WORD, Instant.parse("2026-12-12T10:00:00Z")).applied(), "CONTROL: no order");
        assertTrue(used.useReleaseOrder(), "CONTROL: not used");
        assertEquals(Optional.of("a release order is needed, and the chat's order is USED"), used.noOpenOrderFor("v1.0"));
    }

    @Test
    @DisplayName("releaseRefusal asks the order with the stage's repositories: the shipped list, the gate, nothing once green, then the published repository")
    void releaseRefusalAsksTheOrderWithTheStagesRepositories() {
        ProjectRecord record = recordShipping(List.of(FIRST, SECOND));

        assertEquals(Optional.of(new Refusal("NO_RELEASE_WORD", "the stage of this release order ships [/work/engine, /work/plans], and /work/third is not one of them")),
            record.releaseRefusal("/work/third", HEAD, "v1.0"));
        assertEquals(Optional.of(new Refusal("NO_GATE_RUN", "this order's release gate has not ended green at this commit (bbbb2222)"
            + ": run publish action=gate first, and release when it ends green")), record.releaseRefusal(FIRST, HEAD, "v1.0"));
        assertTrue(record.gateWentGreen(FIRST, HEAD), "CONTROL: the gate was not taken");
        assertEquals(Optional.empty(), record.releaseRefusal(FIRST, HEAD, "v1.0"));
        assertTrue(record.repositoryPublished(FIRST), "CONTROL: not published");
        assertEquals(Optional.of(new Refusal("NO_RELEASE_WORD", "this release order was already published in /work/engine")),
            record.releaseRefusal(FIRST, HEAD, "v1.0"));
    }

    @Test
    @DisplayName("repositoryPublished ends a one-repository stage's order at once and leaves a two-repository stage's order open after the first publish")
    void theThresholdIsDecidedOnce() {
        ProjectRecord one = recordShipping(List.of(FIRST));
        assertTrue(one.repositoryPublished(FIRST), "CONTROL: not published");
        assertEquals(State.USED, one.releaseOrder().orElseThrow().state());

        ProjectRecord two = recordShipping(List.of(FIRST, SECOND));
        assertTrue(two.repositoryPublished(FIRST), "CONTROL: not published");
        assertEquals(State.OPEN, two.releaseOrder().orElseThrow().state());
        assertEquals(List.of(FIRST), two.releaseOrder().orElseThrow().published());
    }
}
