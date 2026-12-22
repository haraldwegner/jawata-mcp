package org.jawata.mcp.complete;

/**
 * The loaded projects' type and member names, fed by the door. {@link #generation()} changes
 * whenever the names change, so a holder of counts rebuilds only then.
 */
public interface NameFeed {

    Iterable<String> names();

    long generation();
}
