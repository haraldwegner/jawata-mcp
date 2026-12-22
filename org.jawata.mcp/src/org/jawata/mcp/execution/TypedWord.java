package org.jawata.mcp.execution;

/** One word a person typed in a message, as W5's TypedWords#read finds it: the word, its kind, whether it starts the message, and where it is. */
public record TypedWord(String word, String kind, boolean atStart, int offset) {
}
