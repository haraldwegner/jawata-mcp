package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.Refusal;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** R1.1 E1: the refusals of a release live in the release order, each with its code and its exact sentence. */
class ReleaseOrderRefusalTest {

    private static final String REPOSITORY = "/work/engine";
    private static final String OTHER = "/work/plans";
    private static final String HEAD = "bbbb2222";

    private static ReleaseOrder order(State state, String releaseStage, List<String> published, Map<String, String> gateGreen) {
        return new ReleaseOrder("s1", "st1", releaseStage, Instant.parse("2026-12-12T10:00:00Z"), How.TYPED_WORD, state, "", published, gateGreen);
    }

    private static ReleaseOrder openGreenAtHead() {
        return order(State.OPEN, "v1.0", List.of(), Map.of(REPOSITORY, HEAD));
    }

    @Test
    @DisplayName("an open order whose stage fits, for a shipped repository green at head and not published, is refused nothing")
    void anOpenFittingGreenOrderIsRefusedNothing() {
        assertEquals(Optional.empty(), openGreenAtHead().refusalFor(REPOSITORY, HEAD, "v1.0", List.of(REPOSITORY, OTHER)));
        assertEquals(Optional.empty(), openGreenAtHead().refusalFor(REPOSITORY, HEAD, "1.0", List.of()), "an unbound stage and the v-less tag fit too");
    }

    @Test
    @DisplayName("a used order is refused NO_RELEASE_WORD naming its state")
    void aUsedOrderNamesItsState() {
        Optional<Refusal> refusal = order(State.USED, "v1.0", List.of(), Map.of(REPOSITORY, HEAD)).refusalFor(REPOSITORY, HEAD, "v1.0", List.of());

        assertEquals(Optional.of(new Refusal("NO_RELEASE_WORD", "a release order is needed, and the chat's order is USED")), refusal);
    }

    @Test
    @DisplayName("an ended order is refused NO_RELEASE_WORD naming its state")
    void anEndedOrderNamesItsState() {
        Optional<Refusal> refusal = order(State.ENDED, "v1.0", List.of(), Map.of(REPOSITORY, HEAD)).refusalFor(REPOSITORY, HEAD, "v1.0", List.of());

        assertEquals(Optional.of(new Refusal("NO_RELEASE_WORD", "a release order is needed, and the chat's order is ENDED")), refusal);
    }

    @Test
    @DisplayName("a tag the order's stage does not fit is refused NO_RELEASE_WORD naming the order's stage")
    void aTagThatDoesNotFitNamesTheOrdersStage() {
        Optional<Refusal> refusal = openGreenAtHead().refusalFor(REPOSITORY, HEAD, "v2.0", List.of());

        assertEquals(Optional.of(new Refusal("NO_RELEASE_WORD", "a release order is needed for this tag, and the chat's open order is for v1.0")), refusal);
    }

    @Test
    @DisplayName("a stage that ships two repositories refuses a third one NO_RELEASE_WORD naming the shipped list")
    void aRepositoryOutsideTheShippedListIsRefused() {
        Optional<Refusal> refusal = openGreenAtHead().refusalFor("/work/third", HEAD, "v1.0", List.of(REPOSITORY, OTHER));

        assertEquals(Optional.of(new Refusal("NO_RELEASE_WORD",
            "the stage of this release order ships [/work/engine, /work/plans], and /work/third is not one of them")), refusal);
    }

    @Test
    @DisplayName("a stage that ships one repository does not refuse another one for the shipped list")
    void aSingleShippedRepositoryIsNotAListRefusal() {
        Optional<Refusal> refusal = order(State.OPEN, "v1.0", List.of(), Map.of(OTHER, HEAD)).refusalFor(OTHER, HEAD, "v1.0", List.of(REPOSITORY));

        assertEquals(Optional.empty(), refusal);
    }

    @Test
    @DisplayName("a repository the order was already published in is refused NO_RELEASE_WORD")
    void aPublishedRepositoryIsRefused() {
        Optional<Refusal> refusal = order(State.OPEN, "v1.0", List.of(REPOSITORY), Map.of(REPOSITORY, HEAD)).refusalFor(REPOSITORY, HEAD, "v1.0", List.of());

        assertEquals(Optional.of(new Refusal("NO_RELEASE_WORD", "this release order was already published in /work/engine")), refusal);
    }

    @Test
    @DisplayName("a gate green at an earlier commit only is refused NO_GATE_RUN naming the head")
    void aGateGreenAtAnEarlierCommitIsRefused() {
        Optional<Refusal> refusal = order(State.OPEN, "v1.0", List.of(), Map.of(REPOSITORY, "aaaa1111")).refusalFor(REPOSITORY, HEAD, "v1.0", List.of());

        assertEquals(Optional.of(new Refusal("NO_GATE_RUN", "this order's release gate has not ended green at this commit (bbbb2222)"
            + ": run publish action=gate first, and release when it ends green")), refusal);
    }

    @Test
    @DisplayName("the stage ships several repositories for 2 and not for 0 or 1")
    void shipsSeveralFromTwo() {
        ReleaseOrder order = openGreenAtHead();

        assertFalse(order.shipsSeveral(List.of()));
        assertFalse(order.shipsSeveral(List.of(REPOSITORY)));
        assertTrue(order.shipsSeveral(List.of(REPOSITORY, OTHER)));
    }

    @Test
    @DisplayName("notOpenFor answers the state text, the tag text, and nothing for an open fitting order")
    void notOpenForAnswersTheTwoOrderTexts() {
        assertEquals(Optional.of("a release order is needed, and the chat's order is USED"),
            order(State.USED, "v1.0", List.of(), Map.of()).notOpenFor("v1.0"));
        assertEquals(Optional.of("a release order is needed for this tag, and the chat's open order is for v1.0"), openGreenAtHead().notOpenFor("v9"));
        assertEquals(Optional.empty(), openGreenAtHead().notOpenFor("v1.0"));
    }

    @Test
    @DisplayName("the three order texts begin with NEEDED and the shipped, published and gate texts do not, so the prefix goes on the first three only")
    void onlyTheOrderTextsBeginWithNeeded() {
        assertEquals("a release order is needed", ReleaseOrder.NEEDED);
        String used = order(State.USED, "v1.0", List.of(), Map.of()).refusalFor(REPOSITORY, HEAD, "v1.0", List.of()).orElseThrow().text();
        String tag = openGreenAtHead().refusalFor(REPOSITORY, HEAD, "v2.0", List.of()).orElseThrow().text();
        String shipped = openGreenAtHead().refusalFor("/work/third", HEAD, "v1.0", List.of(REPOSITORY, OTHER)).orElseThrow().text();
        String published = order(State.OPEN, "v1.0", List.of(REPOSITORY), Map.of(REPOSITORY, HEAD)).refusalFor(REPOSITORY, HEAD, "v1.0", List.of()).orElseThrow().text();
        String gate = order(State.OPEN, "v1.0", List.of(), Map.of()).refusalFor(REPOSITORY, HEAD, "v1.0", List.of()).orElseThrow().text();

        assertTrue(used.startsWith(ReleaseOrder.NEEDED), used);
        assertTrue(tag.startsWith(ReleaseOrder.NEEDED), tag);
        assertFalse(shipped.startsWith(ReleaseOrder.NEEDED), shipped);
        assertFalse(published.startsWith(ReleaseOrder.NEEDED), published);
        assertFalse(gate.startsWith(ReleaseOrder.NEEDED), gate);
    }
}
