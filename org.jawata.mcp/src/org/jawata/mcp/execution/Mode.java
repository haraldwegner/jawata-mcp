package org.jawata.mcp.execution;

/**
 * The mode of the chat (Sprint 28i, 1.5): how the person has asked the chat to be run. It is set only by the HOST channel, through
 * {@code PrincipalSession#setMode}, and holds until the person sets it again.
 *
 * <p>It lives in this package so that what decides by the mode, such as the grant of main's tools, does not depend on the agent
 * package that holds the session.</p>
 */
public enum Mode {
    /** Team: main leads and hires. */
    TEAM,
    /** Single: main works with its own shell and editors. */
    SINGLE;

    /**
     * The sentence the engine adds when it hands one of his orders for work to main (28i R1.1 E6): who works the order in this mode. It is
     * said at the hand-on and never kept with the order, because the mode may change while an order waits.
     *
     * @param orderId the id of the order that is handed on
     * @return in Single that main works it itself and hires only reviewers; in Team that main gives it to a project manager, naming the order
     */
    public String orderLine(String orderId) {
        return this == SINGLE ? "The mode is Single: work this yourself, and hire only reviewers."
            : "The mode is Team: give this to your project manager, hiring one with order " + orderId + " named in its brief.";
    }
}
