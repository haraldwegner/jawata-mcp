package org.jawata.mcp.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The finished principal turns of the conversations the server has run, kept in memory (28h-bugfixes 28hb-74 (a)), so a brain that takes a
 * conversation over is handed what was said in it whether or not the person's recording setting wrote it to the transcript lane. Bounded:
 * the last {@value #TURNS_PER_CONVERSATION} turns of a conversation and at most {@value #MOST_CONVERSATIONS} conversations; the conversation
 * least recently added to is dropped first.
 */
final class ConversationTurnsHeld {

    static final int TURNS_PER_CONVERSATION = 20;
    static final int MOST_CONVERSATIONS = 50;

    /** The turns of each conversation, the conversation least recently added to first. */
    private final Map<String, List<AgentRecorder.Turn>> held = new LinkedHashMap<>();

    /** Keeps one finished turn of {@code conversation}; its oldest turn goes past the twentieth, and the oldest conversation past the fiftieth. */
    synchronized void add(String conversation, AgentRecorder.Turn turn) {
        List<AgentRecorder.Turn> turns = held.remove(conversation);
        if (turns == null) {
            turns = new ArrayList<>();
        }
        turns.add(turn);
        if (turns.size() > TURNS_PER_CONVERSATION) {
            turns.remove(0);
        }
        held.put(conversation, turns);
        if (held.size() > MOST_CONVERSATIONS) {
            held.remove(held.keySet().iterator().next());
        }
    }

    /** The turns held of {@code conversation}, oldest first; empty when none is held. */
    synchronized List<AgentRecorder.Turn> of(String conversation) {
        return List.copyOf(held.getOrDefault(conversation, List.of()));
    }

    /** What was said in {@code conversation}: the turns the recorder's lane holds when it holds any, else the turns held here. */
    List<AgentRecorder.Turn> said(AgentRecorder recorder, String conversation) {
        List<AgentRecorder.Turn> recorded = recorder.turns(conversation);
        return recorded.isEmpty() ? of(conversation) : recorded;
    }
}
