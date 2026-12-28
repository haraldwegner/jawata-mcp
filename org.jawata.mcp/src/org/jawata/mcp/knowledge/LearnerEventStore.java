package org.jawata.mcp.knowledge;

import org.jawata.mcp.learn.LearnerEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Persistence for the injector's learning layer (Sprint 26, schema v5):
 * {@code learner_event} — the continuous label stream — and
 * {@code learner_state} — each learner's serialized model + rolling record.
 * Rides the SAME H2 file and provenance as the experience store; every access
 * synchronizes on the owning {@link H2ExperienceStore} instance (the store's
 * own locking discipline), so the two writers never interleave.
 *
 * <p>A failed write is LOUD, never silent: logged as an error AND counted in
 * {@link #failedWrites()}, which the learner status report surfaces — an event
 * stream that quietly drops events would train a lying model.</p>
 */
public final class LearnerEventStore {

    private static final Logger log = LoggerFactory.getLogger(LearnerEventStore.class);

    private final H2ExperienceStore store;
    private final AtomicLong failedWrites = new AtomicLong();

    /** Provenance is read from the store AT WRITE TIME — one source of truth,
     * correct even when provenance is set after construction. */
    public LearnerEventStore(H2ExperienceStore store) {
        this.store = store;
    }

    /**
     * Write attempts per event before a drop is declared. F1 (Sprint-26 audit):
     * widened 3 → 8 with exponential-capped backoff (see {@link #withRetry}) so the
     * total retry window (~4.5s) OUTLASTS a peer resident's restart — the shared
     * auto-server socket is unavailable for the seconds a peer JVM takes to come
     * back, and the old ~0.3s budget gave up inside that window.
     */
    static final int WRITE_ATTEMPTS = 8;

    /** A retryable SQL operation. */
    interface SqlOp {
        void run() throws Exception;
    }

    /**
     * v3.2.1 (dogfood #3): run {@code op}, retrying up to {@code attempts}
     * times; {@code onRetry} runs between attempts (the caller invalidates the
     * suspect connection there, so the retry acquires a FRESH one). The live
     * fleet was dropping ~40% of events on single-attempt writes — a statement
     * can die mid-write on a connection that acquisition-time validation still
     * blessed (auto-server handoff, lock timeout against a peer resident).
     */
    static void withRetry(int attempts, SqlOp op, Runnable onRetry) throws Exception {
        Exception last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                op.run();
                return;
            } catch (Exception e) {
                last = e;
                if (attempt < attempts) {
                    log.info("learner-store write failed (attempt {}/{}), retrying on a"
                        + " fresh connection: {}", attempt, attempts, e.getMessage());
                    onRetry.run();
                    try {
                        // Exponential backoff capped at 1s: 100,200,400,800,1000,1000,1000
                        // ≈ 4.5s total over 8 attempts — long enough to outlast a peer
                        // resident's restart, bounded so the request thread never hangs.
                        Thread.sleep(Math.min(100L * (1L << (attempt - 1)), 1000L));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        }
        throw last;
    }

    /**
     * The widths {@code learner_event}'s bounded columns were created with (schema v5, see
     * {@code SchemaMigrations.migrateToV5}). A value is FITTED to them before it is written.
     *
     * <p>A value that does not fit is not a write that can succeed on a retry: H2 refuses it the
     * same way eight times, the row is dropped, and the event is gone. Measured on the 4.4.0 macOS
     * CI run: a hired run's {@code tool} is {@code "script:" + the brain's path}, the path under
     * macOS's temporary directory is 121 characters against a column of 80, and the run's journal
     * row was lost on every attempt while the same run on Linux, under a shorter {@code /tmp},
     * landed. Losing the row to keep a bookkeeping column exact is the wrong way round; the
     * fitted value keeps its leading part and says it was cut.</p>
     */
    static final int SESSION_ID_WIDTH = 64;
    static final int KIND_WIDTH = 40;
    static final int TOOL_WIDTH = 80;
    static final int WORKSPACE_ID_WIDTH = 80;
    static final int PROJECT_ID_WIDTH = 80;

    /** {@code value} unchanged when it fits, else its leading part ending in an ellipsis, at exactly {@code width}. */
    static String fitted(String value, int width) {
        if (value == null || value.length() <= width) {
            return value;
        }
        return value.substring(0, width - 1) + "…";
    }

    /** Appends one event. Never throws — a failure surviving all retries is
     *  logged + counted (loud, visible). */
    public void append(LearnerEvent event) {
        synchronized (store) {
            try {
                withRetry(WRITE_ATTEMPTS, () -> {
                    Connection conn = store.sharedConnection();
                    try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO learner_event (session_id, kind, tool, detail_json,"
                            + " workspace_id, project_id) VALUES (?, ?, ?, ?, ?, ?)")) {
                        ps.setString(1, fitted(event.sessionId(), SESSION_ID_WIDTH));
                        ps.setString(2, fitted(event.kind(), KIND_WIDTH));
                        ps.setString(3, fitted(event.tool(), TOOL_WIDTH));
                        ps.setString(4, event.detailJson());
                        ps.setString(5, fitted(store.provenanceWorkspaceId(), WORKSPACE_ID_WIDTH));
                        ps.setString(6, fitted(store.provenanceProjectId(), PROJECT_ID_WIDTH));
                        ps.executeUpdate();
                    }
                }, store::invalidateSharedConnection);
            } catch (Exception e) {
                failedWrites.incrementAndGet();
                log.error("LEARNER EVENT DROPPED after {} attempts ({} total) — kind={}"
                    + " tool={}: the label stream is incomplete until this is fixed",
                    WRITE_ATTEMPTS, failedWrites.get(), event.kind(), event.tool(), e);
            }
        }
    }

    /** Event count per kind — the /train status report's headline numbers. */
    public Map<String, Long> countByKind() {
        synchronized (store) {
            Map<String, Long> counts = new LinkedHashMap<>();
            try {
                Connection conn = store.sharedConnection();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT kind, COUNT(*) FROM learner_event GROUP BY kind ORDER BY kind");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        counts.put(rs.getString(1), rs.getLong(2));
                    }
                }
            } catch (Exception e) {
                log.error("learner_event count query failed", e);
            }
            return counts;
        }
    }

    /** Total event count: the sum of the per-kind counts from {@link #countByKind()}.
     *
     * @return the number of events held, summed over every kind
     */
    public long totalEvents() {
        return countByKind().values().stream().mapToLong(Long::longValue).sum();
    }

    /**
     * Every event written under {@code sessionId}, oldest first, each as it was written (S16-27).
     *
     * <p>The row-level read the journal lacked: a hired run writes its brain, its artifact and how
     * far its plan got under the plan's id, and without this nobody — the hirer, a later tool, a
     * human asking what a run recorded — could read that back. Values are returned as stored, so a
     * bounded column that was {@linkplain #fitted fitted} on the way in comes back fitted.</p>
     *
     * @return the rows, empty when nothing was written under the id; ABSENT when the journal could
     *     not be read. The two are different answers — an empty list is a reading, an absence is
     *     the lack of one — and a caller must not be able to mistake the second for the first.
     *     A read that does not answer within {@link StoreReadLimit#SECONDS} seconds throws
     *     {@link StoreReadLimit.StoreNotAnsweringException}; that is not an empty list and not an
     *     absent journal.
     */
    public Optional<List<LearnerEvent>> eventsOfSession(String sessionId) {
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT session_id, kind, tool, detail_json FROM learner_event"
                            + " WHERE session_id = ? ORDER BY id")) {
                        ps.setString(1, fitted(sessionId, SESSION_ID_WIDTH));
                        try (ResultSet rs = ps.executeQuery()) {
                            List<LearnerEvent> rows = new ArrayList<>();
                            while (rs.next()) {
                                rows.add(new LearnerEvent(rs.getString(1), rs.getString(2),
                                    rs.getString(3), rs.getString(4)));
                            }
                            return Optional.of(List.copyOf(rows));
                        }
                    }
                } catch (Exception e) {
                    log.error("learner_event read failed for session {}", sessionId, e);
                    return Optional.<List<LearnerEvent>>empty();
                }
            }
        });
    }

    /**
     * A learner's persisted state (model + rolling record), if any.
     *
     * <p>28h z191: the whole read, the wait for the store's monitor included, is bounded by
     * {@link StoreReadLimit}. A store that stops answering makes this throw
     * {@link StoreReadLimit.StoreNotAnsweringException}; it is never turned into an empty result,
     * which would read as "nothing recorded yet".</p>
     */
    public Optional<String> loadState(String learner) {
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT state_json FROM learner_state WHERE learner = ?")) {
                        ps.setString(1, learner);
                        try (ResultSet rs = ps.executeQuery()) {
                            return rs.next() ? Optional.ofNullable(rs.getString(1)) : Optional.<String>empty();
                        }
                    }
                } catch (Exception e) {
                    log.error("learner_state load failed for {}", learner, e);
                    return Optional.<String>empty();
                }
            }
        });
    }

    /**
     * The width of {@code learner_state.learner}. A key longer than this cannot be
     * stored, and the failure is invisible where it matters: the write fails, the read
     * maps a missing row to "nothing recorded yet", and the feature above simply never
     * remembers. That happened — the change reviewer keyed on an absolute path — so a
     * key that cannot fit is now refused ONCE with the length named, rather than
     * retried eight times and buried in a log nobody reads per edit.
     */
    private static final int LEARNER_KEY_WIDTH = 60;

    /** Persists a learner's state. Retries + loud on final failure, like {@link #append}. */
    public void saveState(String learner, String stateJson) {
        if (learner != null && learner.length() > LEARNER_KEY_WIDTH) {
            failedWrites.incrementAndGet();
            log.error("LEARNER STATE KEY TOO LONG: {} chars, column holds {} — '{}'."
                    + " This write can never succeed; the caller must bound its key."
                    + " Retrying would only hide it.",
                learner.length(), LEARNER_KEY_WIDTH, learner);
            return;
        }
        synchronized (store) {
            try {
                withRetry(WRITE_ATTEMPTS, () -> {
                    Connection conn = store.sharedConnection();
                    try (PreparedStatement ps = conn.prepareStatement(
                        "MERGE INTO learner_state (learner, state_json, updated)"
                            + " KEY (learner) VALUES (?, ?, CURRENT_TIMESTAMP)")) {
                        ps.setString(1, learner);
                        ps.setString(2, stateJson);
                        ps.executeUpdate();
                    }
                }, store::invalidateSharedConnection);
            } catch (Exception e) {
                failedWrites.incrementAndGet();
                log.error("LEARNER STATE WRITE FAILED after {} attempts ({} total) for {}",
                    WRITE_ATTEMPTS, failedWrites.get(), learner, e);
            }
        }
    }

    /** Dropped-write count — surfaced by the learner status report, never hidden. */
    public long failedWrites() {
        return failedWrites.get();
    }
}
