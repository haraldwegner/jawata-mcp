package org.jawata.mcp.execution;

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
}
