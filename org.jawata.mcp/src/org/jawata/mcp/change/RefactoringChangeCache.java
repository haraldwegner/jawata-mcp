package org.jawata.mcp.change;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.eclipse.ltk.core.refactoring.Change;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sprint 14b — session-scoped cache for refactoring {@link Change} objects.
 *
 * <p>Two kinds of entries share one id space:</p>
 * <ul>
 *   <li>{@link Kind#STAGED} — a Change built with {@code auto_apply: false},
 *       waiting for {@code apply_refactoring(changeId)}.</li>
 *   <li>{@link Kind#UNDO} — the undo-Change captured from a performed
 *       refactoring, waiting for {@code undo_refactoring(undoChangeId)}.</li>
 * </ul>
 *
 * <p>Entries expire after {@link #DEFAULT_TTL_MILLIS} (lazily, on access) and
 * the cache is capacity-capped with LRU eviction. Evicted/expired Changes are
 * {@link Change#dispose() disposed} so LTK buffers don't leak. All methods are
 * synchronized — the HTTP transport dispatches tool calls concurrently.</p>
 */
public final class RefactoringChangeCache {

    private static final Logger log = LoggerFactory.getLogger(RefactoringChangeCache.class);

    public static final long DEFAULT_TTL_MILLIS = 60L * 60L * 1000L;
    public static final int DEFAULT_CAPACITY = 50;

    public enum Kind { STAGED, UNDO }

    /**
     * Immutable cache entry. {@code diff} and {@code filePaths} are captured
     * at put-time so {@code inspect_refactoring} never has to touch the
     * (possibly already invalid) Change to answer.
     */
    public record Entry(
        String id,
        Kind kind,
        Change change,
        String summary,
        String diff,
        List<String> filePaths,
        long insertedAtMillis, GatedApply.Mode gateMode,
        Map<String, Object> applyEcho
    ) {}

    /** Access-ordered for LRU semantics: get() refreshes recency. */
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private final long ttlMillis;
    private final int capacity;
    private final LongSupplier clock;

    public RefactoringChangeCache() {
        this(DEFAULT_TTL_MILLIS, DEFAULT_CAPACITY, System::currentTimeMillis);
    }

    /** Test seam: injectable TTL, capacity, and clock. */
    public RefactoringChangeCache(long ttlMillis, int capacity, LongSupplier clock) {
        this.ttlMillis = ttlMillis;
        this.capacity = capacity;
        this.clock = clock;
    }

    /** Stores the change and returns its freshly minted id. */
    public String put(Kind kind, Change change, String summary,
                      String diff, List<String> filePaths) {
        return put(kind, change, summary, diff, filePaths, GatedApply.Mode.UNDO);
    }

    /**
     * Stores the change with the gate mode it is to be applied under and returns its freshly
     * minted id. A staged change keeps the mode its tool applies directly under, so applying
     * it later behaves as the direct path does: {@link GatedApply.Mode#REPORT} keeps a
     * coupled change and names its compiler errors, {@link GatedApply.Mode#UNDO} refuses and
     * undoes a change that breaks the build.
     */
    public synchronized String put(Kind kind, Change change, String summary,
                                   String diff, List<String> filePaths,
                                   GatedApply.Mode gateMode) {
        return put(kind, change, summary, diff, filePaths, gateMode, Map.of());
    }

    public synchronized String put(Kind kind, Change change, String summary,
                                   String diff, List<String> filePaths,
                                   GatedApply.Mode gateMode, Map<String, Object> applyEcho) {
        evictExpired();
        String id = UUID.randomUUID().toString();
        entries.put(id, new Entry(id, kind, change, summary,
            diff == null ? "" : diff,
            filePaths == null ? List.of() : List.copyOf(filePaths),
            clock.getAsLong(), gateMode,
            applyEcho == null ? Map.of() : Map.copyOf(applyEcho)));
        evictOverflow();
        return id;
    }

    /** Non-consuming lookup (any kind) — used by inspect_refactoring. */
    public synchronized Optional<Entry> peek(String id) {
        evictExpired();
        return Optional.ofNullable(entries.get(id));
    }

    /**
     * Consuming lookup. Returns empty when the id is unknown, expired,
     * already consumed, or held by an entry of a different kind — apply and
     * undo are one-shot operations.
     */
    public synchronized Optional<Entry> take(String id, Kind expectedKind) {
        evictExpired();
        Entry entry = entries.get(id);
        if (entry == null || entry.kind() != expectedKind) {
            return Optional.empty();
        }
        entries.remove(id);
        return Optional.of(entry);
    }

    /**
     * Applies the staged change named by changeId and renders the one answer a staged change gets, whichever tool asked for
     * it. The staged entry is taken (so it is consumed), applied through {@link GatedApply#perform} in its gate mode, and an
     * UNDO entry is kept only when the change stood: not refused, no validation error and an undo change. A validation error
     * answers REFACTORING_FAILED, a refused change answers REFACTORING_BROKE_COMPILE, and a change that stands answers the
     * operation, applied, its modified files, its undoChangeId, its summary and whether it compiles. The applied key is always
     * true here, because only a standing change reaches the answer; the staged answers of the tools carry applied false.
     *
     * @param changeId the staged change's id; no staged entry answers an invalid-parameter response on changeId
     * @param changes  builds the context the change is applied through from the entry's file paths
     * @param operation the value of the answer's operation key, the only key that differs between callers
     * @param caller   the tool call the messages name, for example refactoring(action=apply)
     * @return the answer of the applied change, or the error the refusal or the validation gave
     */
    public ToolResponse apply(String changeId, Function<List<String>, ChangeContext> changes, String operation, String caller) {
        Optional<Entry> taken = take(changeId, Kind.STAGED);
        if (taken.isEmpty()) {
            return ToolResponse.invalidParameter("changeId",
                "No staged change with id '" + changeId + "'. It may have expired (1 h TTL), "
                    + "already been applied, or the id belongs to an undo handle. "
                    + "Re-run the originating refactor tool with auto_apply: false to re-stage.");
        }
        Entry entry = taken.get();
        GatedApply.Result gated = GatedApply.perform(entry.change(), changes.apply(entry.filePaths()), entry.gateMode());
        ChangeEngine.ApplyOutcome outcome = gated.outcome();
        if (outcome.validationError() != null) {
            return ToolResponse.error(
                "REFACTORING_FAILED",
                caller + " failed: " + outcome.validationError(),
                "No files were modified. The staged change has been consumed — re-run the "
                    + "originating refactor tool to rebuild it.");
        }
        if (gated.refused()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("introducedErrors", gated.introduced());
            detail.put("undone", gated.undone());
            return ToolResponse.error(
                "REFACTORING_BROKE_COMPILE",
                caller + " " + gated.failure(),
                "The staged change is wrong for this code shape. It has been consumed; do "
                    + "not re-stage the identical call. The workspace was "
                    + (gated.undone() ? "left as it was." : "NOT restored — check git status."),
                detail);
        }
        String undoChangeId = null;
        if (outcome.undoChange() != null) {
            undoChangeId = put(Kind.UNDO, outcome.undoChange(), "undo: " + entry.summary(), "", outcome.modifiedFilePaths());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("operation", operation);
        data.put("applied", Boolean.TRUE);
        data.put("filesModified", outcome.modifiedFilePaths());
        data.put("undoChangeId", undoChangeId);
        data.put("summary", entry.summary());
        List<String> introduced = gated.introduced();
        data.put("compileVerified", introduced.isEmpty());
        entry.applyEcho().forEach(data::putIfAbsent);
        if (!introduced.isEmpty()) {
            data.put("introducedErrors", introduced);
        }
        return ToolResponse.success(data, ResponseMeta.builder()
            .totalCount(outcome.modifiedFilePaths().size())
            .returnedCount(outcome.modifiedFilePaths().size())
            .steering(introduced.isEmpty() ? null
                : "APPLIED, but the change leaves " + introduced.size() + " compiler error(s) "
                    + "to fix (see introducedErrors) — that is this refactoring's contract "
                    + "(bodies/call sites adapt AFTER a signature change). Fix them NOW or "
                    + "refactoring(action=undo); do not leave the workspace red.")
            .suggestedNextTools(List.of(
                "compile_workspace to verify the refactoring",
                "refactoring(action=undo) with the undoChangeId if verification fails"))
            .build());
    }

    public synchronized int size() {
        evictExpired();
        return entries.size();
    }

    private void evictExpired() {
        long now = clock.getAsLong();
        Iterator<Entry> it = entries.values().iterator();
        List<Entry> evicted = new ArrayList<>();
        while (it.hasNext()) {
            Entry entry = it.next();
            if (now - entry.insertedAtMillis() > ttlMillis) {
                evicted.add(entry);
                it.remove();
            }
        }
        evicted.forEach(RefactoringChangeCache::dispose);
    }

    private void evictOverflow() {
        Iterator<Entry> it = entries.values().iterator();
        while (entries.size() > capacity && it.hasNext()) {
            Entry eldest = it.next();
            it.remove();
            dispose(eldest);
            log.debug("Change cache over capacity — evicted {} ({})", eldest.id(), eldest.summary());
        }
    }

    private static void dispose(Entry entry) {
        try {
            entry.change().dispose();
        } catch (RuntimeException e) {
            log.debug("Change.dispose() failed for {}: {}", entry.id(), e.getMessage());
        }
    }
}
