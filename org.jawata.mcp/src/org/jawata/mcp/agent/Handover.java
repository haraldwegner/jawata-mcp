package org.jawata.mcp.agent;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * What a main agent is given of its conversation when it comes in after a reopen or a switch of agent program (28h-bugfixes Phase 2a_2 P2,
 * his rule of 2026-12-04 with CR-3): its own earlier session reloaded where the program has one for the conversation, and otherwise the
 * stored conversation's most recent turns that fit the budget, cut on turn boundaries, with a summary of the rest once P3 makes one. The
 * agent's first prompt always says which of these it got, so it never starts empty without saying so.
 */
final class Handover {

    /** The budget for the summary and the recent turns together, in characters (his "Yes", CR-3: the value the old in-memory copy had). */
    static final int BUDGET = 60_000;

    /** Which of his rule's cases the agent came in under. */
    enum Case {
        /** Same program as the last turn: its own session, reloaded. */
        RELOADED,
        /** Same program after a detour through another: its own session, reloaded, and the turns done on the other since. */
        RELOADED_AFTER_DETOUR,
        /** Another program, or none of its own session kept: the stored conversation, given. */
        GIVEN,
        /** Its own session was asked for and did not reload: the stored conversation, given. */
        RELOAD_FAILED
    }

    /**
     * The most recent turns, as given.
     *
     * @param text    the turns, oldest first, each as "The person: ..." and "The principal: ..."
     * @param given   how many turns the text holds
     * @param total   how many turns there were
     * @param clipped whether one turn was larger than the budget and was cut
     */
    record Recent(String text, int given, int total, boolean clipped) {
    }

    private Handover() {
    }

    /** One turn as the agent reads it. */
    static String rendered(AgentRecorder.Turn turn) {
        return "The person: " + String.join("\n", turn.his()) + "\n\nThe principal: " + String.join("\n", turn.agent()) + "\n\n";
    }

    /**
     * The most recent turns that fit {@code budget} characters, newest kept first and given oldest first, cut only between turns; when even the
     * newest turn alone is larger than the budget, its start and as much of its end as fits are kept and the cut is said.
     */
    static Recent recent(List<AgentRecorder.Turn> turns, int budget) {
        Deque<String> kept = new ArrayDeque<>();
        int used = 0;
        boolean clipped = false;
        for (int i = turns.size() - 1; i >= 0; i--) {
            String one = rendered(turns.get(i));
            if (used + one.length() <= budget) {
                kept.addFirst(one);
                used += one.length();
                continue;
            }
            if (kept.isEmpty()) {
                String cut = "\n[... cut: this turn was longer than the handover allows ...]\n";
                int room = Math.max(0, budget - cut.length());
                int head = Math.min(one.length(), room / 3);
                kept.addFirst(one.substring(0, head) + cut + one.substring(one.length() - (room - head)));
                clipped = true;
            }
            break;
        }
        return new Recent(String.join("", kept), kept.size(), turns.size(), clipped);
    }

    /** What the agent's first prompt says of the conversation, by case, ahead of the person's message. */
    static String note(Case how, Recent recent, String summary) {
        int older = recent.total() - recent.given();
        String given = (summary.isBlank() ? (older > 0 ? "The " + older + " earlier turn(s) of this conversation are not given here, and no summary of them"
                + " was made.\n\n" : "") : "A summary of the conversation before these turns:\n" + summary.strip() + "\n\n")
            + (recent.given() == 0 ? "" : "The most recent turns of this conversation (" + recent.given() + " of " + recent.total() + ")"
                + (recent.clipped() ? ", the last one cut because it was longer than the handover allows" : "") + ":\n\n" + recent.text());
        return switch (how) {
            case RELOADED -> "[jawata] This conversation was reopened: your own earlier session of this conversation was reloaded, so you hold it as it was.\n\n";
            case RELOADED_AFTER_DETOUR -> "[jawata] This conversation was reopened: your own earlier session of it was reloaded, and since it the conversation went on with another agent"
                + " program. What was said there since your last turn:\n\n" + given;
            case GIVEN -> "[jawata] You come into this conversation part way: your own earlier session of it was not reloaded (it ran on another agent program, or none was kept)."
                + (given.isEmpty() ? " Nothing of it was stored.\n\n" : " What the conversation holds:\n\n" + given);
            case RELOAD_FAILED -> "[jawata] You come into this conversation part way: the reload of your earlier session failed."
                + (given.isEmpty() ? " Nothing of it was stored.\n\n" : " What the conversation holds:\n\n" + given);
        };
    }
}
