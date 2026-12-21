package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;

import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.junit.jupiter.api.Test;

/** The state of a release order, as an order shows it, keeps the meaning it has in the release order. */
class ReleaseStateInAnOrderTest {

    private static ReleaseOrder release(State state) {
        return new ReleaseOrder("4.6.36", Instant.parse("2026-12-10T10:00:00Z"), How.VIEW, state);
    }

    @Test
    void eachStateOfAReleaseOrderGivesTheOrderStateOfTheSameMeaning() {
        assertEquals(Order.State.OPEN, State.OPEN.orderState());
        assertEquals(Order.State.USED, State.USED.orderState());
        assertEquals(Order.State.ENDED, State.ENDED.orderState());
    }

    @Test
    void anOrderMadeAroundAReleaseOrderShowsTheMappedState() {
        assertEquals(Order.State.OPEN, Order.ofRelease("o1", release(State.OPEN)).state());
        assertEquals(Order.State.USED, Order.ofRelease("o1", release(State.USED)).state());
        assertEquals(Order.State.ENDED, Order.ofRelease("o1", release(State.ENDED)).state());
    }
}
