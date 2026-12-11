package org.jawata.mcp.execution;

import java.util.Optional;

import org.jawata.mcp.learn.ReleaseOrder;

/**
 * The release-manager seat (28i 1.9 (a), I6a): a worker below main that publishes a release. Whether it may be hired is the person's order
 * alone: the chat's release order must be {@link ReleaseOrder.State#OPEN}, and no mode of the chat decides it. The rule is keyed on the seat's
 * name, so a seat file that gives the seat another parent changes who may hire it and leaves this rule as it is.
 */
public final class ReleaseManagerSeat {

    /** The seat's name in the seat tree. */
    public static final String NAME = "release-manager";

    private ReleaseManagerSeat() {
    }

    /**
     * Why the hire of the release manager is refused: unless the chat holds an open release order. The order is the project record's
     * {@code ReleaseOrder} of the learn package, not the nested one of {@code ProjectRecord}.
     *
     * @param held the release order the chat holds, if any
     * @return empty when {@code held} is an open order; otherwise the reason, which names the order's state and how the person gives one
     */
    public static Optional<String> refuseHire(Optional<ReleaseOrder> held) {
        if (held.filter(order -> order.state() == ReleaseOrder.State.OPEN).isPresent()) {
            return Optional.empty();
        }
        String state = held.map(order -> "the chat's order is " + order.state()).orElse("none is held");
        return Optional.of("a release order is needed and " + state + ": the release manager is hired only while the chat holds an open release order; "
            + "the person gives the order by typing the release word or in the release view");
    }
}
