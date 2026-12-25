package org.jawata.mcp.tools;

import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.GatedApply;
import org.jawata.mcp.change.RefactoringChangeCache;

/**
 * The one apply sequence of a staged change, shared by apply_refactoring and the staged path of rename_symbol: the gate applies
 * the taken entry, and the undo handle is kept only when the change stood (neither refused nor carrying a validation error).
 * Each caller keeps its own error mapping, its own order of checks and its own answer.
 */
final class StagedApply {

    private StagedApply() {
    }

    /** The gate's result for the change, and the undo handle's id, or null when no undo was kept. */
    record Applied(GatedApply.Result gated, String undoChangeId) {
    }

    /**
     * Applies a taken staged entry through the gate and keeps its undo handle.
     *
     * <p>The entry's change is performed with {@link GatedApply#perform} in the entry's gate mode. An UNDO entry is put into
     * the cache only when the gate did not refuse the change, the outcome carries no validation error and the outcome has an
     * undo change. The callers read the gated result themselves, so each keeps its own error mapping and answer.
     *
     * @param cache   the cache that receives the UNDO entry
     * @param entry   the staged entry that was taken from the cache
     * @param context the context the change is applied through
     * @return the gate's result and the id of the kept undo handle, or null as the id when none was kept
     */
    static Applied perform(RefactoringChangeCache cache, RefactoringChangeCache.Entry entry, ChangeContext context) {
        GatedApply.Result gated = GatedApply.perform(entry.change(), context, entry.gateMode());
        String undoChangeId = null;
        if (!gated.refused() && gated.outcome().validationError() == null && gated.outcome().undoChange() != null) {
            undoChangeId = cache.put(RefactoringChangeCache.Kind.UNDO, gated.outcome().undoChange(),
                "undo: " + entry.summary(), "", gated.outcome().modifiedFilePaths());
        }
        return new Applied(gated, undoChangeId);
    }
}
