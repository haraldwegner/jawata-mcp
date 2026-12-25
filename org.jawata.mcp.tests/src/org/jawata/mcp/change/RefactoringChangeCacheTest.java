package org.jawata.mcp.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.NullChange;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.jawata.mcp.models.ErrorInfo;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RefactoringChangeCacheTest {

    /** Mutable fake clock — index 0 holds "now" in millis. */
    private final long[] now = {0L};

    private RefactoringChangeCache cache(long ttlMillis, int capacity) {
        return new RefactoringChangeCache(ttlMillis, capacity, () -> now[0]);
    }

    @Test
    @DisplayName("put then peek round-trips the entry")
    void putThenPeek_roundTrips() {
        RefactoringChangeCache cache = cache(1000, 10);
        String id = cache.put(RefactoringChangeCache.Kind.STAGED,
            new NullChange("c1"), "summary-1", "diff-1", List.of("/tmp/A.java"));

        Optional<RefactoringChangeCache.Entry> entry = cache.peek(id);
        assertTrue(entry.isPresent());
        assertEquals("summary-1", entry.get().summary());
        assertEquals("diff-1", entry.get().diff());
        assertEquals(List.of("/tmp/A.java"), entry.get().filePaths());
        assertEquals(RefactoringChangeCache.Kind.STAGED, entry.get().kind());
        assertEquals(1, cache.size());
    }

    @Test
    @DisplayName("take consumes the entry — second take is empty")
    void take_consumes() {
        RefactoringChangeCache cache = cache(1000, 10);
        String id = cache.put(RefactoringChangeCache.Kind.UNDO,
            new NullChange("c1"), "s", "", List.of());

        assertTrue(cache.take(id, RefactoringChangeCache.Kind.UNDO).isPresent());
        assertTrue(cache.take(id, RefactoringChangeCache.Kind.UNDO).isEmpty());
        assertEquals(0, cache.size());
    }

    @Test
    @DisplayName("take with the wrong kind is empty and does not consume")
    void take_wrongKind_isEmptyAndNonConsuming() {
        RefactoringChangeCache cache = cache(1000, 10);
        String id = cache.put(RefactoringChangeCache.Kind.STAGED,
            new NullChange("c1"), "s", "", List.of());

        assertTrue(cache.take(id, RefactoringChangeCache.Kind.UNDO).isEmpty());
        assertTrue(cache.peek(id).isPresent(), "wrong-kind take must not consume the entry");
    }

    @Test
    @DisplayName("entries expire after the TTL")
    void entries_expireAfterTtl() {
        RefactoringChangeCache cache = cache(1000, 10);
        String id = cache.put(RefactoringChangeCache.Kind.STAGED,
            new NullChange("c1"), "s", "", List.of());

        now[0] = 1000;
        assertTrue(cache.peek(id).isPresent(), "at exactly TTL the entry is still alive");

        now[0] = 1001;
        assertTrue(cache.peek(id).isEmpty(), "past TTL the entry is evicted");
        assertEquals(0, cache.size());
    }

    @Test
    @DisplayName("capacity overflow evicts the least recently used entry")
    void overflow_evictsLeastRecentlyUsed() {
        RefactoringChangeCache cache = cache(10_000, 2);
        String first = cache.put(RefactoringChangeCache.Kind.STAGED,
            new NullChange("c1"), "first", "", List.of());
        String second = cache.put(RefactoringChangeCache.Kind.STAGED,
            new NullChange("c2"), "second", "", List.of());

        // Touch `first` so `second` becomes the LRU victim.
        assertTrue(cache.peek(first).isPresent());

        String third = cache.put(RefactoringChangeCache.Kind.STAGED,
            new NullChange("c3"), "third", "", List.of());

        assertEquals(2, cache.size());
        assertTrue(cache.peek(first).isPresent(), "recently touched entry survives");
        assertTrue(cache.peek(second).isEmpty(), "LRU entry is evicted");
        assertTrue(cache.peek(third).isPresent());
    }

    @Test
    @DisplayName("unknown id is empty for both peek and take")
    void unknownId_isEmpty() {
        RefactoringChangeCache cache = cache(1000, 10);
        assertTrue(cache.peek("no-such-id").isEmpty());
        assertTrue(cache.take("no-such-id", RefactoringChangeCache.Kind.STAGED).isEmpty());
    }

    @Test
    @DisplayName("apply of an id that is not staged answers the invalid-parameter response on changeId")
    void apply_unstagedId_answersInvalidParameter() {
        RefactoringChangeCache cache = cache(1000, 10);
        String undoId = cache.put(RefactoringChangeCache.Kind.UNDO, new NullChange("c1"), "s", "", List.of());

        ToolResponse unknown = cache.apply("no-such-id", paths -> null, "rename_symbol", "rename_symbol");
        ToolResponse anUndoHandle = cache.apply(undoId, paths -> null, "rename_symbol", "rename_symbol");

        assertFalse(unknown.isSuccess(), "an unknown id is an error");
        assertEquals(ErrorInfo.INVALID_PARAMETER, unknown.getError().getCode());
        assertTrue(unknown.getError().getMessage().contains("changeId"), unknown.getError().getMessage());
        assertEquals(ErrorInfo.INVALID_PARAMETER, anUndoHandle.getError().getCode(), "an undo handle is not a staged change");
        assertTrue(cache.peek(undoId).isPresent(), "the undo entry was not consumed by the refused apply");
    }

    @Test
    @DisplayName("apply of a standing staged entry answers six keys, operation, applied true, filesModified, undoChangeId, summary and compileVerified, and keeps an UNDO entry")
    @SuppressWarnings("unchecked")
    void apply_standingEntry_answersSixKeysAndKeepsUndoEntry() {
        RefactoringChangeCache cache = cache(1000, 10);
        String stagedId = cache.put(RefactoringChangeCache.Kind.STAGED, new MarkerChange("the change"), "the summary", "", List.of("/tmp/A.java"));
        ChangeContext context = new ChangeContext(new MarkerWrites(), null, new CleanVerdict(), new FixedPaths());

        ToolResponse answer = cache.apply(stagedId, paths -> context, "the operation", "the caller");

        assertTrue(answer.isSuccess(), "a change that stands is a success: " + answer.getError());
        Map<String, Object> data = (Map<String, Object>) answer.getData();
        assertEquals(List.of("operation", "applied", "filesModified", "undoChangeId", "summary", "compileVerified"), List.copyOf(data.keySet()));
        assertEquals("the operation", data.get("operation"));
        assertEquals(Boolean.TRUE, data.get("applied"));
        assertEquals(List.of(FILE), data.get("filesModified"));
        assertEquals("the summary", data.get("summary"));
        assertEquals(Boolean.TRUE, data.get("compileVerified"));
        String undoChangeId = (String) data.get("undoChangeId");
        Optional<RefactoringChangeCache.Entry> undo = cache.peek(undoChangeId);
        assertTrue(undo.isPresent(), "an UNDO entry is kept under the undoChangeId");
        assertEquals(RefactoringChangeCache.Kind.UNDO, undo.get().kind());
        assertTrue(cache.peek(stagedId).isEmpty(), "the staged entry was consumed");
    }

    /** The one file a {@link MarkerChange} touches. */
    private static final String FILE = "A.java";

    /** Writes that perform nothing; the undo of a change is a marker change of its own. */
    private static final class MarkerWrites implements WorkspaceWrites {
        @Override
        public Applied perform(Change change, IProgressMonitor monitor) {
            return new Applied(new MarkerChange("the undo"), new RefactoringStatus());
        }
    }

    /** A workspace with no errors before the change and none after it. */
    private static final class CleanVerdict implements BuildVerdict {
        @Override
        public Map<String, Set<SourceProblem>> problemsIn(List<String> files) {
            return Map.of(FILE, Set.of());
        }

        @Override
        public void settle(List<String> files) {
        }

        @Override
        public Optional<String> describeCreated(String file) {
            return Optional.empty();
        }

        @Override
        public BuildScope owned() {
            return new BuildScope(List.of());
        }

        @Override
        public List<Diagnostic> errors(BuildScope scope, IProgressMonitor monitor) {
            return List.of();
        }
    }

    /** Names every marker change's element as {@link #FILE}. */
    private static final class FixedPaths implements ChangePaths {
        @Override
        public String display(java.nio.file.Path absolute) {
            return FILE;
        }

        @Override
        public Optional<IFile> fileOf(Object modifiedElement) {
            return modifiedElement == MarkerChange.ELEMENT
                ? Optional.of(ResourcesPlugin.getWorkspace().getRoot().getFile(new org.eclipse.core.runtime.Path("/cache/" + FILE)))
                : Optional.empty();
        }
    }

    /** A change that does nothing itself and names one element of its own. */
    private static final class MarkerChange extends Change {
        static final Object ELEMENT = new Object();
        private final String name;

        MarkerChange(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public void initializeValidationData(IProgressMonitor pm) {
        }

        @Override
        public RefactoringStatus isValid(IProgressMonitor pm) {
            return new RefactoringStatus();
        }

        @Override
        public Change perform(IProgressMonitor pm) {
            return null;
        }

        @Override
        public Object getModifiedElement() {
            return ELEMENT;
        }
    }
}
