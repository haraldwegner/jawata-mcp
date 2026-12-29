package org.jawata.mcp.learn;

import java.util.ArrayList;
import java.util.List;

/**
 * The one list of orders a {@link ProjectRecord} holds, oldest first, each in its envelope ({@link Order}), and what works on its places and
 * its ids. It is guarded by the lock of the record that holds it and has none of its own.
 */
final class OrderList {

    private final List<Order> orders = new ArrayList<>();

    /** Where the order of that id stands in the list of orders; -1 when the record holds none of that id. */
    int orderAt(String orderId) {
        for (int at = 0; at < orders.size(); at++) {
            if (orders.get(at).id().equals(orderId)) {
                return at;
            }
        }
        return -1;
    }

    /**
     * The id the next order gets: one above the highest id held, and never below the list's length plus one. Orders are taken out of the list
     * only by his Import, which leaves the one Import order in work, whose id is above the length of the list that remains.
     */
    String nextOrderId() {
        int highest = orders.size();
        for (Order order : orders) {
            try {
                highest = Math.max(highest, Integer.parseInt(order.id().substring(1)));
            } catch (NumberFormatException | IndexOutOfBoundsException notNumbered) {
                continue;
            }
        }
        return "o" + (highest + 1);
    }

    /** Where the latest order to release stands in the list of orders; -1 before the first one was given. */
    int latestRelease() {
        for (int at = orders.size() - 1; at >= 0; at--) {
            if (orders.get(at).kind() == Order.Kind.RELEASE) {
                return at;
            }
        }
        return -1;
    }

    /** Puts what the change makes of the latest order to release in its place, in its envelope under the same id; the caller has seen that one is there. */
    void changeTheLatestRelease(java.util.function.UnaryOperator<org.jawata.mcp.learn.ReleaseOrder> change) {
        int latest = latestRelease();
        orders.set(latest, orders.get(latest).withRelease(change.apply(orders.get(latest).release())));
    }

    /**
     * Puts back the orders the file held at the engine's start, with the ids it held them under. An order for work that was in work when
     * the engine ended is ended here with its reason and is not handed on again ({@link Order#afterARestart}); a waiting order still waits.
     */
    void restore(List<Order> restored, java.time.Instant start) {
        orders.clear();
        for (Order order : restored) {
            orders.add(order.afterARestart(start));
        }
    }

    /**
     * Puts back orders to release a file of the shape before the one list of orders held: each gets its envelope and the next id, in the
     * file's order, put back as handed on when it was given, however it was given.
     */
    void restoreGiven(List<org.jawata.mcp.learn.ReleaseOrder> restored) {
        orders.clear();
        for (org.jawata.mcp.learn.ReleaseOrder release : restored) {
            orders.add(new Order(nextOrderId(), Order.Kind.RELEASE, null, null, null, null, release.given(), null, null, release));
        }
    }

    /** Every order that was given, oldest first, each in its envelope, as a copy. */
    List<Order> all() {
        return List.copyOf(orders);
    }

    void add(Order order) {
        orders.add(order);
    }

    Order get(int at) {
        return orders.get(at);
    }

    void set(int at, Order order) {
        orders.set(at, order);
    }

    void clear() {
        orders.clear();
    }

    int size() {
        return orders.size();
    }

    /** The order of the kind REFRESH that waits or is in work, the first such; empty when no refresh is asked. */
    java.util.Optional<Order> refreshAsked() {
        return orders.stream().filter(order -> order.kind() == Order.Kind.REFRESH
            && (order.state() == Order.State.WAITING || order.state() == Order.State.OPEN)).findFirst();
    }

    java.util.stream.Stream<Order> stream() {
        return orders.stream();
    }
}
