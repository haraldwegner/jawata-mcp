package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Order.Kind;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one envelope of an order (28i R1.1 B2 cut, step E5a). An order to release is the envelope around its release order and takes what it
 * is about, how and when it was given and how far it has got from that release order, so the two cannot disagree; the record keeps every
 * order in one list and numbers them as they are given.
 */
class OrderTest {

    private static final Instant GIVEN = Instant.parse("2026-12-16T08:00:00Z");
    /** An open order to release he gave from the page. */
    private static final ReleaseOrder OPEN = new ReleaseOrder("28i", "1.4", "v4.6.42", GIVEN, How.VIEW, ReleaseOrder.State.OPEN);
    /** An open order to release he gave by his typed word (28i R1.1 A1: how it was given says whether its agent was told). */
    private static final ReleaseOrder TYPED = new ReleaseOrder("28i", "1.4", "v4.6.42", GIVEN, How.TYPED_WORD, ReleaseOrder.State.OPEN);

    @Test
    @DisplayName("the envelope of an order to release takes its subject, its giving and its state from the release order and has only the id of its own")
    void anOrderToReleaseTakesEverythingFromItsReleaseOrder() {
        Order order = Order.ofRelease("o1", TYPED);

        assertAll(
            () -> assertEquals("o1", order.id()),
            () -> assertEquals(Kind.RELEASE, order.kind()),
            () -> assertEquals("v4.6.42", order.subject()),
            () -> assertEquals(How.TYPED_WORD, order.how()),
            () -> assertEquals(Order.State.OPEN, order.state()),
            () -> assertEquals(GIVEN, order.given()),
            () -> assertEquals(GIVEN, order.handedAt(), "an order to release he typed is in work from the moment it is given"),
            () -> assertNull(order.endedAt()),
            () -> assertEquals("", order.reason()),
            () -> assertSame(TYPED, order.release()));
    }

    @Test
    @DisplayName("what is given beside a release order does not stand: the release order's subject, giving and state are taken; only when it was handed on is the envelope's own")
    void whatIsGivenBesideAReleaseOrderDoesNotStand() {
        Order order = new Order("o1", Kind.RELEASE, "another subject", How.VIEW, Order.State.WAITING, GIVEN.plusSeconds(60), GIVEN, GIVEN.plusSeconds(90),
            "a reason", TYPED);
        Order fromThePage = Order.ofRelease("o1", OPEN);

        assertAll(
            () -> assertEquals(Order.ofRelease("o1", TYPED), order),
            () -> assertNull(fromThePage.handedAt(), "an order to release from the page is not handed on yet"),
            () -> assertTrue(fromThePage.needsHandOn()),
            () -> assertEquals(Order.State.OPEN, fromThePage.state(), "and is open at once all the same"),
            () -> assertEquals(GIVEN.plusSeconds(5), fromThePage.handedOn(GIVEN.plusSeconds(5)).handedAt()),
            () -> assertNull(fromThePage.withRelease(OPEN.withGreen("/repos/a", "abc")).handedAt(), "a change of the release order keeps the hand-on as it is"),
            () -> assertTrue(!Order.ofRelease("o1", TYPED).needsHandOn(), "his typed word is its own hand-on"));
    }

    @Test
    @DisplayName("a change of the release order keeps the order's id and the envelope follows it: used with the instant of its use, ended with none")
    void theEnvelopeFollowsItsReleaseOrder() {
        Instant usedAt = GIVEN.plusSeconds(600);
        ReleaseOrder used = new ReleaseOrder("28i", "1.4", "v4.6.42", GIVEN, How.VIEW, ReleaseOrder.State.USED, "", List.of(), Map.of(), usedAt);
        ReleaseOrder ended = new ReleaseOrder("28i", "1.4", "v4.6.42", GIVEN, How.VIEW, ReleaseOrder.State.ENDED);

        Order afterUse = Order.ofRelease("o7", OPEN).withRelease(used);
        Order afterEnd = Order.ofRelease("o7", OPEN).withRelease(ended);

        assertAll(
            () -> assertEquals("o7", afterUse.id()),
            () -> assertEquals(Order.State.USED, afterUse.state()),
            () -> assertEquals(usedAt, afterUse.endedAt()),
            () -> assertSame(used, afterUse.release()),
            () -> assertEquals("o7", afterEnd.id()),
            () -> assertEquals(Order.State.ENDED, afterEnd.state()),
            () -> assertNull(afterEnd.endedAt(), "the end of an order that was not used is in the record's history"));
    }

    @Test
    @DisplayName("an order without an id, an order without a kind and an order to release without its release order are not built")
    void whatIsNotBuilt() {
        assertAll(
            () -> assertThrows(IllegalArgumentException.class, () -> Order.ofRelease(" ", OPEN)),
            () -> assertThrows(IllegalArgumentException.class, () -> new Order("o1", null, "", How.VIEW, Order.State.OPEN, GIVEN, GIVEN, null, "", OPEN)),
            () -> assertThrows(IllegalArgumentException.class, () -> Order.ofRelease("o1", null)));
    }

    @Test
    @DisplayName("the record keeps every order in one list, numbers them as they are given, and an order keeps its id while its release order changes")
    void theRecordNumbersItsOrdersAndAnOrderKeepsItsId() {
        ProjectRecord record = ProjectRecord.inMemory();
        boolean first = record.openReleaseOrder(Channel.HOST, "v1", How.VIEW, GIVEN).applied();
        boolean used = record.useReleaseOrder();
        boolean second = record.openReleaseOrder(Channel.HOST, "v2", How.TYPED_WORD, GIVEN.plusSeconds(60)).applied();
        boolean green = record.gateWentGreen("/repos/a", "abc123");

        List<Order> orders = record.orders();

        assertAll(
            () -> assertTrue(first && used && second && green, "the CONTROL: two orders were given, the first used, the second's gate green"),
            () -> assertEquals(List.of("o1", "o2"), orders.stream().map(Order::id).toList()),
            () -> assertEquals(List.of(Order.State.USED, Order.State.OPEN), orders.stream().map(Order::state).toList()),
            () -> assertEquals(List.of("v1", "v2"), orders.stream().map(Order::subject).toList()),
            () -> assertTrue(orders.get(1).release().greenAt("/repos/a", "abc123"), "the green gate is in the second order's release order"),
            () -> assertEquals(record.releaseOrders(), orders.stream().map(Order::release).toList(), "the orders to release are the details of the one list"));
    }
}
