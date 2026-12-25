package org.jawata.mcp.tools;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.LoadedWorkspace;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Sprint 14b — commits a Change previously staged with
 * {@code auto_apply: false}. One-shot: the staged entry is consumed.
 */
public class ApplyRefactoringTool extends WorkspaceTool<LoadedWorkspace> {

    private final RefactoringChangeCache changeCache;

    /** What a change is applied under, asked at each use: the host's writes and reconciler and the language's verdict and paths. */
    private final java.util.function.Function<java.util.List<String>, ChangeContext> changes;

    public ApplyRefactoringTool(Supplier<? extends LoadedWorkspace> workspace,
                                RefactoringChangeCache changeCache, java.util.function.Function<java.util.List<String>, ChangeContext> changes) {
        super(workspace);
        this.changeCache = changeCache;
        this.changes = changes;
    }

    @Override
    public String getName() {
        return "apply_refactoring";
    }

    @Override
    public String getDescription() {
        return "Commit a refactoring Change that was staged with auto_apply: false. "
            + "USAGE: apply_refactoring(changeId=\"<uuid from the staging call>\") "
            + "OUTPUT: { filesModified, undoChangeId, summary } — files are written to disk. "
            + "WORKFLOW: 1. Call a refactor tool with auto_apply: false to stage and get a changeId "
            + "2. Optionally inspect_refactoring(changeId) to review the diff "
            + "3. apply_refactoring(changeId) to commit "
            + "4. compile_workspace to verify; undo_refactoring(undoChangeId) to revert if broken. "
            + "Staged changes expire after 1 hour and are consumed by this call (one-shot).";
    }

    @Override
    public Map<String, Object> getInputSchema() {
        return Map.of(
            "type", "object",
            "properties", Map.of(
                "changeId", Map.of(
                    "type", "string",
                    "description", "Id returned by a refactor tool called with auto_apply: false."
                )
            ),
            "required", List.of("changeId")
        );
    }

    /**
     * Applies the staged change named by changeId. The staged entry is taken from the cache (so it is consumed) and applied
     * through {@link RefactoringChangeCache#apply}, which runs the gate and keeps the undo handle. A validation error answers
     * REFACTORING_FAILED, a change the gate refused answers REFACTORING_BROKE_COMPILE, and a change that stands answers its
     * modified files, its undoChangeId and whether it compiles.
     */
    @Override
    protected ToolResponse executeWithWorkspace(LoadedWorkspace workspace, JsonNode arguments) {
        ToolResponse missing = requireParam(arguments, "changeId");
        if (missing != null) {
            return missing;
        }
        String changeId = getStringParam(arguments, "changeId");
        return changeCache.apply(changeId, changes, "apply_refactoring", "refactoring(action=apply)");
    }
}
