package org.jawata.mcp.execution;

/**
 * A command the program of an agent carries by itself and the chat's list of commands is to offer (ledger row 28hb-286): its name without
 * the slash and the one line that says what it does. It is declared here, where the adapters are, and not in the agent package, which
 * turns it into the entry it advertises.
 */
public record AdapterCommand(String name, String description) {
}
