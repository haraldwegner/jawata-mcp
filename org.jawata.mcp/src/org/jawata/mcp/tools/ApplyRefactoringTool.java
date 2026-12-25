package org.jawata.mcp.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.ChangeEngine;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.models.ResponseMeta;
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
     * through {@link StagedApply#perform}, which runs the gate and keeps the undo handle. A validation error answers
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

        Optional<RefactoringChangeCache.Entry> entry =
            changeCache.take(changeId, RefactoringChangeCache.Kind.STAGED);
        if (entry.isEmpty()) {
            return ToolResponse.invalidParameter("changeId",
                "No staged change with id '" + changeId + "'. It may have expired (1 h TTL), "
                    + "already been applied, or the id belongs to an undo handle. "
                    + "Re-run the originating refactor tool with auto_apply: false to re-stage.");
        }

        // THROUGH THE GATE. This was a bare ChangeEngine.perform, which made the staged
        // path the way around the compile verification the direct path performs — stage
        // with auto_apply:false, commit here, and nothing checked the result. A C6 audit
        // found it one round after the gate was added to both refactoring bases, and it
        // was right that the gate's own "one way to apply a change" javadoc was false
        // while this stood. The operations that hand-assemble composite changes are the
        // ones it mattered most for: they wrap them in PreparedRefactoring, which answers
        // OK to both LTK condition checks on purpose.
        StagedApply.Applied applied = StagedApply.perform(changeCache, entry.get(), changes.apply(entry.get().filePaths()));
        org.jawata.mcp.change.GatedApply.Result gated = applied.gated();
        ChangeEngine.ApplyOutcome outcome = gated.outcome();
        if (outcome.validationError() != null) {
            return ToolResponse.error(
                "REFACTORING_FAILED",
                "refactoring(action=apply) failed: " + outcome.validationError(),
                "No files were modified. The staged change has been consumed — re-run the "
                    + "originating refactor tool to rebuild it.");
        }
        if (gated.refused()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("introducedErrors", gated.introduced());
            detail.put("undone", gated.undone());
            return ToolResponse.error(
                "REFACTORING_BROKE_COMPILE",
                "refactoring(action=apply) " + gated.failure(),
                "The staged change is wrong for this code shape. It has been consumed; do "
                    + "not re-stage the identical call. The workspace was "
                    + (gated.undone() ? "left as it was." : "NOT restored — check git status."),
                detail);
        }

        String undoChangeId = applied.undoChangeId();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("operation", "apply_refactoring");
        data.put("filesModified", outcome.modifiedFilePaths());
        data.put("undoChangeId", undoChangeId);
        data.put("summary", entry.get().summary());
        List<String> introduced = gated.introduced();
        data.put("compileVerified", introduced.isEmpty());
        entry.get().applyEcho().forEach(data::putIfAbsent);
        if (!introduced.isEmpty()) {
            // REPORT mode: the change stands, and the follow-up work it created is named in
            // the response, as the direct path does.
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
}
