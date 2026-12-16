package org.jawata.mcp.protocol;

/**
 * What the engine installs into the protocol handler so that a {@code tools/call} carrying the window of its caller in {@code params._meta}
 * declares that caller's session before the tool runs (row 28hb-292, step E5b). The protocol package knows no engine: this is the only
 * thing it asks of one.
 */
@FunctionalInterface
public interface CallWindowDeclaration {

    /**
     * The call of {@code callerId} carried a window. {@code root} is the chat session id the door named (or null), {@code window} the window's
     * name (or null) and {@code cwd} the chat's working folder (or null); at least one of window and cwd is given.
     */
    void declare(String callerId, String root, String window, String cwd);
}
