package org.jawata.mcp.execution;

import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;

import org.jawata.mcp.execution.HireRegistry.TestCounts;

/**
 * What the engine itself saw one running hire do, from what ran and not from what any agent wrote (Sprint 28h-bugfixes Phase 1b H3, held apart
 * from the registry's lookup at C1b R1): working or waiting and since when, its latest call, the end of its own text, its last test run, its
 * last answer to its team being asked, and its latest jawata calls with their answers. Written on the hire's own thread and by the engine's
 * call path, read by whoever asks; each field is read alone, so each is volatile, and the test counts are one record.
 */
final class HireFacts {
    /** Whether this hire's brain has ended its turn and waits for its own hires' reports (Phase 1b H3); a hire is working until told so. */
    volatile boolean waiting;
    /** What this hire waits on inside a call, such as its background command or its hire (28h-bugfixes H30); empty while it does not. */
    volatile String waitingOn = "";
    /** The upward message this lead put to the lead above it, while that one has not answered (28h-bugfixes H10); null when there is none. */
    volatile HireRegistry.Question askedAbove;
    /** The name of the lead above it that this lead's upward message went to (28h-bugfixes H10). */
    volatile String askedWhom = "";
    /** When this hire last began working or waiting, in milliseconds (Phase 1b H3). */
    volatile long stateSinceMs;
    /** When this hire's brain last opened a call, in milliseconds; 0 before its first (Phase 1b H3). */
    volatile long lastCallAtMs;
    /** The end of what this hire's brain has written, enough to hold its last sentence (Phase 1b H3). */
    volatile String textTail;
    /** When this hire's brain last wrote text that is not blank, in milliseconds; 0 until it has written any (28hb-172). */
    volatile long lastTextAtMs;
    /** The counts of this hire's last run_tests through jawata, one record so two runs are never mixed (Phase 1b H3, C1b R1); null before its first. */
    volatile TestCounts lastTests;
    /** What this hire last answered, in its own words, when its team was asked (Phase 1b H4); empty before its first answer. */
    volatile String lastAnswer;
    /** The latest jawata calls this hire made, each with what the engine answered, short (Phase 1b H5). */
    final ConcurrentLinkedDeque<Map<String, String>> answers;
    /**
     * For each jawata tool, the position in the hire's call list of the last call an answer was paired to (C1b round 2): an answer comes when
     * its call ends, so it belongs to the oldest call of its tool after that one, never to a call still running.
     */
    final java.util.Map<String, Integer> lastPaired = new java.util.HashMap<>();
    /** The last declared check the engine ran for this lead between its turns, and how it came out (C1b round 2); null before its first. */
    volatile HireRegistry.CheckResult lastCheck;

    HireFacts(long stateSinceMs, String textTail, String lastAnswer, ConcurrentLinkedDeque<Map<String, String>> answers) {
        this.stateSinceMs = stateSinceMs;
        this.textTail = textTail;
        this.lastAnswer = lastAnswer;
        this.answers = answers;
    }
}
