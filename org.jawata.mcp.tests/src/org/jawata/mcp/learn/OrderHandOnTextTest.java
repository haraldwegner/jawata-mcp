package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.jawata.mcp.learn.ReleaseOrder.How;
import org.junit.jupiter.api.Test;

/** The text the agent is told for an order: the giving sentence, then the order's words. */
class OrderHandOnTextTest {

    @Test
    void aReleaseOrderHandOnTextIsTheReleaseGivingSentenceFollowedByItsWords() {
        ReleaseOrder release = new ReleaseOrder("4.6.36", Instant.parse("2026-12-10T10:00:00Z"), How.VIEW, ReleaseOrder.State.OPEN);
        Order order = Order.ofRelease("o1", release);
        assertEquals("[jawata] order o1, given by him with Release… in the Jawata Sprint Dashboard:\n" + order.words(), order.handOnText());
    }

    @Test
    void anImportOrderHandOnTextIsTheWorkGivingSentenceFollowedByItsWordsEndingWithOrderDone() {
        Order order = Order.waiting("o2", Order.Kind.IMPORT, "", How.VIEW, Instant.parse("2026-12-10T10:00:00Z"));
        assertEquals("[jawata] order o2, given by him in the Jawata Sprint Dashboard:\n" + order.words(), order.handOnText());
        assertTrue(order.handOnText().endsWith("(action order_done, order = o2)."));
    }
}
