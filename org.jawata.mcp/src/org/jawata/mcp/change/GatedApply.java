package org.jawata.mcp.change;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.ltk.core.refactoring.Change;

/**
 * THE ONE WAY TO APPLY A CHANGE, gate included.
 *
 * <p>Before this existed the compile gate lived inside
 * {@code AbstractApplyingRefactoringTool.executeWithService} and had exactly one call
 * site, so which guarantees an operation received were decided by which superclass its
 * author had picked — a choice made for an unrelated reason. jawata has two refactoring
 * bases: one for an operation that prepares a single change, one for an operation that
 * drives an LTK refactoring or a recipe itself. The first was gated. The second was not.</p>
 *
 * <p>That was defensible while the second base only ever drove real LTK refactorings,
 * whose own {@code checkFinalConditions} is a safety net. Sprint 28d-rescue Stage 6 removed
 * the net and kept the base: six operations hand-assemble multi-file composite changes and
 * wrap them in {@link PreparedRefactoring}, which answers OK to both LTK condition checks
 * on purpose because the caller has already checked what it can. They were applied
 * unverified and reported {@code applied: true} — while {@code MoveFieldTool}'s own javadoc
 * said a cross-file edit that bypassed the gate "would be the one place in the product
 * where a rewrite is applied unverified". It was that place. So were five others.</p>
 *
 * <p>An architect watch at C6 found it. The bandage would have been a second
 * {@code CompileVerify} call in the other base; this is the design fix, because the gate
 * now hangs off the APPLY STEP rather than off a class hierarchy, and a new operation
 * cannot pick a base and thereby pick a weaker contract.</p>
 *
 * <h2>Where it is called, and where it deliberately is not</h2>
 *
 * <p>The heading above said "the one way to apply a change" when this class landed, and a
 * C6 audit was right that the sentence was FALSE: two apply paths still called
 * {@link ChangeEngine#perform} directly — the staged front door
 * ({@code apply_refactoring}), which made staging the way around the gate, and
 * {@code RecipeEngine}, so every composed operation applied unverified. Both were routed
 * through here rather than the claim being softened; a claim about a single way in is
 * worth nothing unless it is true, and the check for it is a reference count.</p>
 *
 * <p>{@code CopyClassTool} still calls the engine directly. That is deliberate and it is
 * not a mutation of existing code: it writes ONE new compilation unit and changes nothing
 * that anybody already compiles, so there is no before-state for introduced errors to be
 * measured against. Every path that REWRITES existing source goes through here.</p>
 */
public final class GatedApply {

    /**
     * How the gate applies a change forward and how it takes back one it refuses: as a trial, so a host with an undo history of its own
     * (Eclipse's Edit &gt; Undo) lists neither the change before it is judged nor the gate's own rollback as a step the person made; a
     * change the gate accepts is kept through {@code WorkspaceWrites#keep} (28k contract §16, ledger 28k-A18-1).
     */
    private static final org.jawata.spi.host.WorkspaceWrites.WriteMode TAKING_BACK = org.jawata.spi.host.WorkspaceWrites.WriteMode.TRIAL;

    private GatedApply() {
    }

    /** What the gate does with errors the change introduced. */
    public enum Mode {
        /** Any introduced error → the change is undone and refused. The default. */
        UNDO,
        /**
         * Errors are REPORTED and the change stands — for sweeps whose output legitimately
         * lands in a workspace that was already red. A SYNTAX error is undone even here:
         * that is the operation writing something that is not Java, which no pre-existing
         * state excuses.
         */
        REPORT
    }

    /**
     * The outcome of a gated apply.
     *
     * @param outcome    the engine's own result; null when the gate refused
     * @param introduced compile errors this change added, empty when it added none
     * @param failure    why it was refused, or null when it went through
     * @param undone     on a refusal, whether the workspace was restored
     */
    public record Result(ChangeEngine.ApplyOutcome outcome, List<String> introduced,
                         String failure, boolean undone) {

        /**
         * Tells whether the gate refused the change, by checking whether a failure reason was recorded.
         *
         * @return true when {@code failure} is not null
         */
        public boolean refused() {
            return failure != null;
        }
    }

    /**
     * Read the errors already present, apply, read them again, and undo when the change
     * added any.
     *
     * <p>Errors present BEFORE do not count against the change — only what it INTRODUCED —
     * because a refactoring is not responsible for a workspace it did not break.</p>
     */
    public static Result perform(Change change, org.jawata.mcp.change.ChangeContext context, Mode mode) {
        Map<String, Set<String>> before = CompileVerify.errorMessagesByFile(
            context.verdict(), ChangeEngine.affectedFilePaths(change, context));

        // Forward as a TRIAL (28k contract §16): until the gate has judged it, the change is not a step the person made, so a change the gate
        // refuses and takes back never reaches the host's Edit > Undo. A change the gate accepts is kept below.
        ChangeEngine.ApplyOutcome outcome = ChangeEngine.perform(change, context, TAKING_BACK);
        if (outcome.validationError() != null) {
            return new Result(outcome, List.of(), outcome.validationError(), true);
        }

        try {
            Result judged = judge(context, mode, before, outcome);
            if (!judged.refused() && !context.writes().keep(outcome.applied(), change.getName())) {
                org.slf4j.LoggerFactory.getLogger(GatedApply.class).warn(
                    "The host could not keep '{}' as an ordinary undoable edit; the change stands, and the engine's own undo still holds it",
                    change.getName());
            }
            return judged;
        } catch (RuntimeException thrown) {
            // The change is on disk and its undo handle is held only here: anything that throws between applying and answering
            // would leave it applied with nobody able to undo it (28k ledger C2b-19). Undo it, then let the throw go on.
            if (outcome.undoChange() != null) {
                try {
                    ChangeEngine.ApplyOutcome undone = ChangeEngine.perform(outcome.undoChange(), context, TAKING_BACK);
                    if (undone.validationError() != null) {
                        thrown.addSuppressed(new IllegalStateException(
                            "UNDO FAILED — the change IS on disk; restore from VCS: " + undone.validationError()));
                    }
                } catch (RuntimeException undoFailed) {
                    thrown.addSuppressed(undoFailed);
                }
            }
            throw thrown;
        }
    }

    /**
     * 28h z155: the errors of the files the change created, read from a build of the projects that hold them. Parsing a new file alone
     * cannot resolve every sibling (a second type declared in another file is not found), so the quick check counts only its syntax; the
     * build resolves what the compiler resolves. Only errors in the created files count. A build that cannot run leaves the quick check's
     * answer as it was, and says so in the log: a refactoring is not refused because the host could not build.
     */
    private static List<String> createdFileErrors(org.jawata.mcp.change.ChangeContext context, Map<String, Set<String>> before,
            List<String> modified) {
        List<String> created = context.verdict().problemsIn(modified).keySet().stream().filter(file -> !before.containsKey(file)).toList();
        List<String> errors = new java.util.ArrayList<>();
        if (created.isEmpty()) {
            return errors;
        }
        try {
            var rebuild = context.verdict().rebuildAfter(created);
            for (String project : rebuild.scope().projects()) {
                context.reconciler().rebuild(org.jawata.spi.host.BuildScope.of(project), rebuild.kind(),
                    new org.eclipse.core.runtime.NullProgressMonitor());
            }
            for (String file : created) {
                context.verdict().diagnosticsIn(file).stream()
                    .filter(diagnostic -> diagnostic.severity() == org.jawata.spi.lang.Diagnostic.Severity.ERROR)
                    .forEach(diagnostic -> errors.add(file + ": " + diagnostic.message()));
            }
        } catch (org.eclipse.core.runtime.CoreException | RuntimeException notBuilt) {
            org.slf4j.LoggerFactory.getLogger(GatedApply.class).warn("The files the change created could not be built to check them: {}",
                notBuilt.toString());
        }
        return errors;
    }

    private static Result judge(org.jawata.mcp.change.ChangeContext context, Mode mode, Map<String, Set<String>> before,
            ChangeEngine.ApplyOutcome outcome) {
        // SETTLE THE MODEL FIRST — jawata-mcp#69. A change that CREATES a file leaves the
        // Java model briefly not knowing about it, and a modified file re-parsed in that
        // window resolves the new type to nothing. The gate then reports an error the change
        // did not cause and undoes correct work. Reading errors before this is reading them
        // from a model that has not caught up with the disk.
        context.verdict().settle(outcome.modifiedFilePaths());
        List<String> introduced = CompileVerify.introducedErrors(before,
            CompileVerify.errorMessagesByFile(context.verdict(), outcome.modifiedFilePaths()));
        if (introduced.isEmpty()) {
            introduced = createdFileErrors(context, before, outcome.modifiedFilePaths());
        }
        boolean anySyntax = introduced.stream()
            .anyMatch(m -> m.contains(CompileVerify.SYNTAX_PREFIX));
        if (introduced.isEmpty() || (mode == Mode.REPORT && !anySyntax)) {
            return new Result(outcome, introduced, null, false);
        }

        // READ THE CREATED FILES BEFORE UNDOING THEM. This is the last moment they exist,
        // and when the introduced error is "refers to the missing type X" about a type the
        // change just created, what the reader needs is the created file's own package and
        // imports. Gathering it after the undo would be gathering it from nothing.
        String created = CompileVerify.createdFileContext(context.verdict(), before,
            outcome.modifiedFilePaths());

        boolean undone = false;
        if (outcome.undoChange() != null) {
            undone = ChangeEngine.perform(outcome.undoChange(), context, TAKING_BACK)
                .validationError() == null;
        }
        return new Result(outcome, introduced,
            "produced code that does not compile (" + introduced.size()
                + " new error(s), e.g. " + introduced.get(0) + "). "
                + (undone
                    ? "The change was UNDONE — no files remain modified."
                    : "UNDO FAILED — the broken change IS on disk; restore from VCS."
                        + "\nFILES LEFT ON DISK:" + outcome.modifiedFilePaths().stream()
                            .map(file -> "\n" + file).collect(java.util.stream.Collectors.joining()))
                + created,
            undone);
    }
}
