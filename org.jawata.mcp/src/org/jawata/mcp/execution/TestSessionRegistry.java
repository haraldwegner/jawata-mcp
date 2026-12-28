package org.jawata.mcp.execution;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sprint 23 (Stage 2) — bookkeeping for async test sessions: id → live
 * handle + progress counters + a bounded ring of recent runner events. The
 * poll surface behind {@code run_tests action=start/status/cancel}.
 *
 * <p>Progress is fed straight from the runner's event stream (the
 * {@link ForkedTestRunner.Spec#eventConsumer} seam); the final result stays
 * available after completion until the session is evicted (bounded count,
 * oldest-finished first).</p>
 */
public final class TestSessionRegistry {

    private static final int MAX_RECENT_EVENTS = 200;
    private static final int MAX_RETAINED_SESSIONS = 32;

    /** One forked test run: its id, its counters, its recent events and the handle of its runner. */
    public static final class Session {
        /** The eight-character id the registry gave this run. */
        public final String id;
        /** The wall-clock millisecond at which this run was created. */
        public final long startedMillis = System.currentTimeMillis();
        /** Attached right after the fork; the event consumer must exist first. */
        volatile ForkedTestRunner.RunningSession handle;
        /** Display label ("junit5", …) captured at start for status responses. */
        public volatile String frameworkLabel = "";
        /**
         * What this run's test selection was narrowed to, or null when it runs
         * the scope it was asked for.
         *
         * <p>It travels on the SESSION rather than only on the start response
         * because {@code action=status} is where an async caller reads the
         * totals — the tool's own description says start exists for "long
         * suites — progressive results". A caller that starts a package run,
         * polls status and transcribes `passed=N failed=0` would otherwise have
         * a narrowed total with nothing on that response saying so, which is
         * exactly the silent short run the whole mechanism is built to make
         * impossible.</p>
         */
        public volatile java.util.Map<String, Object> selection;
        /** Count of class-start events seen so far. */
        public final AtomicInteger classesStarted = new AtomicInteger();
        /** Count of class-finish events seen so far. */
        public final AtomicInteger classesFinished = new AtomicInteger();
        /** Count of test-finish events seen so far. */
        public final AtomicInteger testsFinished = new AtomicInteger();
        /** The planned test total from the run-start event, or -1 before that event arrives. */
        public volatile int plannedTests = -1;
        private final ArrayDeque<Map<String, Object>> recentEvents = new ArrayDeque<>();

        Session(String id) {
            this.id = id;
        }

        /**
         * Stores the runner handle of this run, so that status and cancel reach the runner.
         *
         * @param handle the runner handle returned by the fork
         */
        public void attach(ForkedTestRunner.RunningSession handle) {
            this.handle = handle;
        }

        /**
         * Counts one runner event by its type and keeps its flattened properties in the bounded recent list.
         *
         * @param event the event node as the runner wrote it
         */
        public void onEvent(JsonNode event) {
            switch (event.path("e").asText()) {
                case "run-start" -> plannedTests = event.path("plannedTests").asInt(-1);
                case "class-start" -> classesStarted.incrementAndGet();
                case "class-finish" -> classesFinished.incrementAndGet();
                case "test-finish" -> testsFinished.incrementAndGet();
                default -> { }
            }
            Map<String, Object> flat = new LinkedHashMap<>();
            event.properties().forEach(en -> flat.put(en.getKey(),
                en.getValue().isNumber() ? en.getValue().numberValue() : en.getValue().asText()));
            synchronized (recentEvents) {
                recentEvents.addLast(flat);
                if (recentEvents.size() > MAX_RECENT_EVENTS) recentEvents.removeFirst();
            }
        }

        /** A copy of the most recent events of this run, oldest first. */
        public List<Map<String, Object>> recentEvents() {
            synchronized (recentEvents) {
                return new ArrayList<>(recentEvents);
            }
        }

        /** The state of this run: QUEUED, RUNNING, CANCELLED or FINISHED, read from its handle. */
        public String state() {
            ForkedTestRunner.RunningSession h = handle;
            if (h == null || !h.isDone()) {
                // 28h-bugfixes H28: a run the machine has not admitted yet is waiting its turn, which is said apart from running.
                return h != null && h.waitingFor() != null ? "QUEUED" : "RUNNING";
            }
            return h.isCancelRequested() ? "CANCELLED" : "FINISHED";
        }

        /** What a queued run is waiting for, in words; null for a run that is not queued. */
        public String waitingFor() {
            ForkedTestRunner.RunningSession h = handle;
            return h == null ? null : h.waitingFor();
        }

        /**
         * The result of this run as it stands now, or null when no runner is attached.
         *
         * @return the current result of the handle, or null
         */
        public ForkedTestRunner.Result resultNow() {
            ForkedTestRunner.RunningSession h = handle;
            return h == null ? null : h.resultNow();
        }

        /** Asks the attached runner to cancel this run; does nothing when no runner is attached. */
        public void cancel() {
            ForkedTestRunner.RunningSession h = handle;
            if (h != null) h.cancel();
        }

        boolean isDone() {
            ForkedTestRunner.RunningSession h = handle;
            return h != null && h.isDone();
        }
    }

    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    /**
     * Creates a new session with a fresh eight-character id, registers it and evicts old ones when crowded.
     *
     * @return the new session
     */
    public Session create() {
        String id = UUID.randomUUID().toString().substring(0, 8);
        Session s = new Session(id);
        sessions.put(id, s);
        evictIfCrowded();
        return s;
    }

    public void remove(String id) {
        sessions.remove(id);
    }

    public Session get(String id) {
        return id == null ? null : sessions.get(id);
    }

    /** Keep the retained set bounded: drop the oldest FINISHED sessions first. */
    private void evictIfCrowded() {
        if (sessions.size() <= MAX_RETAINED_SESSIONS) return;
        sessions.values().stream()
            .filter(Session::isDone)
            .sorted((a, b) -> Long.compare(a.startedMillis, b.startedMillis))
            .limit(Math.max(0, sessions.size() - MAX_RETAINED_SESSIONS))
            .forEach(s -> sessions.remove(s.id));
    }
}
