package org.jawata.mcp.complete;

/**
 * His typed messages, oldest first, fed by the door. {@link #generation()} changes whenever a
 * message is added, so a holder of counts rebuilds only then.
 */
public interface HisMessages {

    Iterable<String> messages();

    long generation();
}
