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
    SINGLE
}
