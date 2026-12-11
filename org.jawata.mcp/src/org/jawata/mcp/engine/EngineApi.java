package org.jawata.mcp.engine;

import java.util.Optional;

import org.jawata.spi.host.EngineSettings;
import org.jawata.spi.host.HostCapabilities;
import org.jawata.spi.host.McpEndpoint;
import org.jawata.spi.host.PersonChannel;

/**
 * Everything a face may hold of the engine (Sprint 28k, E19; contract §4.3 and §8): the one entry into the tools, the state the
 * engine reports, the way to tell the person something, the settings it was given, what the host is and which languages it serves,
 * and the address a second process reaches its MCP face at. A face that keeps only this cannot reach a tool class, a provider, the
 * store or the workspace, so it cannot call a tool by any other route than the gates.
 */
public interface EngineApi {

    /** The one way to run a tool: every call passes the same gates in the same order. */
    ToolCalls tools();

    /** Whether the engine is loading, ready or failed. */
    EngineState state();

    /** How to tell the person using the host something, and how to show them work in progress. */
    PersonChannel person();

    /** The named settings the host gave the engine, asked per call. */
    EngineSettings settings();

    /** What the host is and what it can do, including the languages it serves. */
    HostCapabilities host();

    /** Where a process on this machine reaches the engine's MCP face, or nothing when it has none (stdio, or not listening yet). */
    Optional<McpEndpoint> mcp();

    /**
     * The seats and the check of a change to them, for a host's settings screen. Not a tool: an agent has no way to it.
     *
     * @throws UnsupportedOperationException when this API has no seats, as a stand-in in a test does not; an empty answer would read as "no seats"
     */
    default SeatSettings seats() {
        throw new UnsupportedOperationException("this engine has no seats to show");
    }

    /**
     * The project record of the workspace this engine serves (Sprint 28i, step 1.4c-2): what the agent face hands its server, so the page
     * of the sprints can read the snapshot, send his commands and hear the record change.
     *
     * @return the record, or null when this API has none, as a stand-in in a test does not; the face then offers its server no record and
     *         the project requests are refused naming that
     */
    default org.jawata.mcp.learn.ProjectRecord projectRecord() {
        return null;
    }
}
