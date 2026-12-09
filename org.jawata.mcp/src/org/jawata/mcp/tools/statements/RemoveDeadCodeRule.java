package org.jawata.mcp.tools.statements;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.WorkingCopyOwner;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.BodyDeclaration;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.internal.corext.fix.UnusedCodeFixCore;
import org.eclipse.jdt.ui.cleanup.ICleanUpFix;
import org.eclipse.jface.text.Document;
import org.eclipse.text.edits.DeleteEdit;
import org.eclipse.text.edits.InsertEdit;
import org.eclipse.text.edits.MultiTextEdit;
import org.eclipse.text.edits.ReplaceEdit;
import org.eclipse.text.edits.TextEdit;

/**
 * Fowler — <b>Remove Dead Code</b> (row 34), a composed row on {@code apply_cleanup}.
 *
 * <p>Code nobody reaches costs every reader who has to work out that it is unreachable.
 * This removes the private members and local variables the compiler proves are never
 * used, and nothing else.</p>
 *
 * <h2>Whose analysis, and why not ours</h2>
 *
 * <p>jawata already ships an unused check — {@code find_unused_code} — and the plan's
 * recipe for this row was that check feeding the delete atom. This uses the COMPILER's
 * unused-problem set instead, and hands it to JDT's own removal. The two remain
 * independent computations of the same question, so the test takes a finding from our
 * detector and requires this rule to answer it.</p>
 *
 * <p>The reason for the deviation is that removing a member is not deleting its lines,
 * and every case below is one a node-list removal gets wrong silently:</p>
 *
 * <ul>
 *   <li>An unused local whose initializer has a SIDE EFFECT keeps the side effect — the
 *       declaration becomes a bare expression statement. Deleting the declaration would
 *       drop the call.</li>
 *   <li>A declaration with several fragments on one line is split, not truncated.</li>
 *   <li>A removed member's {@code @param} javadoc tag goes with it.</li>
 *   <li>A declaration that IS a control statement's body becomes an empty block, because
 *       {@code if (a) int x = 1;} cannot simply lose its statement.</li>
 * </ul>
 *
 * <h2>The scope is set by which warnings are enabled, not by the flags</h2>
 *
 * <p>This is worth stating precisely, because the two look interchangeable and are not.
 * JDT derives its removals from {@code CompilationUnit.getProblems()}, and it consults a
 * flag only for a problem that is actually in that set. So a flag guarding a warning the
 * compiler never raises decides nothing — it reads like a refusal and is inert.</p>
 *
 * <p>The reparse SEEDS from the project's own options and then forces two on, so the
 * reported set is the project's plus those two — not those two alone. That distinction is
 * the whole reason the three flags below differ from one another, and an earlier draft of
 * this paragraph got it wrong in both directions at once.</p>
 *
 * <p>Measured on this rule's own fixture, the parse reports exactly: unused private
 * method, unused private field, unused private type, unused local (twice), and unused
 * import. The first four come from the forced options; the import comes from the
 * project's. It does NOT report an unnecessary cast or an unused parameter, both of which
 * the fixture contains. So:</p>
 *
 * <ul>
 *   <li><b>The import refusal is real work.</b> The warning IS raised, JDT WOULD remove
 *       the import, and passing false is the only thing that stops it. That matters
 *       because {@code organize_imports} owns imports and this catalogue is explicitly
 *       non-overlapping with it — an import silently disappearing from a sweep named for
 *       dead code is a change the caller did not ask for.</li>
 *   <li><b>The cast and parameter flags refuse nothing here</b>, because their warnings
 *       are off. They stay false as a standing guard rather than an active one: a project
 *       that enables either would otherwise widen this cleanup without anybody choosing
 *       that. Their reasons are still the right reasons — an unnecessary cast is not
 *       unreachable code, and JDT's parameter removal RENAMES the method when dropping an
 *       argument would collide with an overload, which belongs to
 *       {@code change_method_signature} where a rename is the point rather than a
 *       surprise.</li>
 * </ul>
 *
 * <h2>The re-parse, which is not incidental either</h2>
 *
 * <p>The unused-member and unused-local warnings are enabled here rather than taken from
 * the project, because reading the project's settings would make this rule report
 * "nothing dead" on any project that has them switched off — a failure to look, returned
 * as an absence, which is the exact bug {@code SourceScan} exists to refuse two frames up
 * the stack.</p>
 *
 * <p>Problem detection is forced for the same reason: a resolved AST can be served from
 * cache with no problems attached, and an empty problem set is indistinguishable from
 * clean code. The cost is one extra parse per file for this kind only.</p>
 */
public final class RemoveDeadCodeRule implements CleanupRule {

    @Override
    public String kind() {
        return "remove_dead_code";
    }

    /**
     * The imports this rule deliberately leaves behind are somebody's job, and now it says
     * whose IN A SHAPE A CALLER CAN RUN.
     *
     * <p>{@link #kindSummary()} below has always said it in prose — "Unused imports are
     * deliberately left alone: organize_imports owns them" — which a human reads and an agent
     * has to parse back into a call. This is the same sentence as a step. It matters here more
     * than at a refusal because this rule NEVER refuses: deleting the last caller of a private
     * member leaves an import that only the deleted code used, and the result still compiles,
     * so nothing downstream would ever raise it.</p>
     */
    @Override
    public String leavesTo() {
        return "organize_imports";
    }

    @Override
    public String kindSummary() {
        return "delete unused private members and locals (side effects kept). A private field whose initializer "
            + "calls code, and non-private members, are LEFT: use inline kind=unreferenced_member.";
    }

    @Override
    public TextEdit edit(CompilationUnit ast) throws Exception {
        if (!(ast.getTypeRoot() instanceof ICompilationUnit unit)) {
            return null;
        }
        String original = unit.getSource();
        if (original == null) {
            return null;
        }
        // The repeat works on a working copy of the unit, so each round parses the changed text
        // with the project's own settings and the same forced options, and the file on disk is
        // never touched here.
        ICompilationUnit copy = unit.getPrimary().getWorkingCopy(new WorkingCopyOwner() { }, null);
        try {
            String text = original;
            TextEdit first = null;
            List<Change> mapped = new ArrayList<>();
            boolean exact = true;
            int made = 0;
            for (int round = 0; round < MAX_ROUNDS; round++) {
                copy.getBuffer().setContents(text);
                TextEdit roundEdit = oneRound(copy, text);
                if (roundEdit == null) {
                    break;
                }
                // The leaves are read before the edit is applied: applying moves their offsets.
                List<Change> leaves = leavesOf(roundEdit);
                if (made == 0) {
                    first = roundEdit.copy();
                    if (leaves == null) {
                        exact = false;
                    } else {
                        mapped.addAll(leaves);
                    }
                } else if (exact && leaves != null && onlyDeletes(leaves) && onlyDeletes(mapped)) {
                    List<Change> added = new ArrayList<>();
                    for (Change leaf : leaves) {
                        added.addAll(toOriginal(mapped, leaf));
                    }
                    mapped.addAll(added);
                    mapped.sort(Comparator.comparingInt(Change::offset));
                } else {
                    exact = false;
                }
                made++;
                Document document = new Document(text);
                roundEdit.apply(document);
                text = document.get();
            }
            if (made == 0) {
                return null;
            }
            if (made == 1) {
                return first;
            }
            if (!exact) {
                return spanning(original, text);
            }
            MultiTextEdit all = new MultiTextEdit();
            for (Change change : mapped) {
                all.addChild(new ReplaceEdit(change.offset(), change.length(), change.text()));
            }
            return all;
        } finally {
            copy.discardWorkingCopy();
        }
    }

    /** The most rounds the clean-up repeats: a chain of dead members is never longer in practice. */
    private static final int MAX_ROUNDS = 10;

    /** The edit of one clean-up round on {@code text}, or null when the round changes nothing. */
    private static TextEdit oneRound(ICompilationUnit copy, String text) throws Exception {
        CompilationUnit resolved = reparseReportingUnused(copy);
        if (resolved == null) {
            return null;
        }
        ICleanUpFix fix = UnusedCodeFixCore.createCleanUp(resolved,
            /* removeUnusedPrivateMethods      */ true,
            /* removeUnusedPrivateConstructors */ true,
            /* removeUnusedPrivateFields       */ true,
            /* removeUnusedPrivateTypes        */ true,
            /* removeUnusedLocalVariables      */ true,
            /* removeUnusedImports             */ false,
            /* removeUnusedCast                */ false,
            /* removeUnusedParameter           */ false);
        TextEdit edit = fix == null ? null : fix.createChange(new NullProgressMonitor()).getEdit();
        if (edit != null && changesText(edit.copy(), text)) {
            return edit;
        }
        // The compiler raises no never-used warning for a private member that has an error of
        // its own, so the fix above leaves it. It is removed here when nothing names it.
        TextEdit broken = removeUnreferencedBrokenMembers(resolved, new Document(text));
        return broken != null && changesText(broken.copy(), text) ? broken : null;
    }

    /**
     * The removal of every private method, field or type that has an error of its own and whose
     * name occurs nowhere in the unit outside its own declaration, or null when there is none.
     * A name seen only inside another dead member stays for this round; that member's removal
     * makes it unreferenced in the next one.
     */
    private static TextEdit removeUnreferencedBrokenMembers(CompilationUnit resolved, Document document)
            throws Exception {
        List<BodyDeclaration> candidates = new ArrayList<>();
        resolved.accept(new ASTVisitor() {
            @Override
            public boolean preVisit2(ASTNode node) {
                if (node instanceof BodyDeclaration member && Modifier.isPrivate(member.getModifiers())
                        && !(node instanceof MethodDeclaration method && method.isConstructor())
                        && nameOf(member) != null
                        && hasErrorWithin(resolved, member)
                        && !isReferencedOutside(resolved, member, nameOf(member))) {
                    candidates.add(member);
                }
                return true;
            }
        });
        List<BodyDeclaration> outermost = candidates.stream()
            .filter(c -> candidates.stream().noneMatch(o -> o != c
                && o.getStartPosition() <= c.getStartPosition()
                && c.getStartPosition() + c.getLength() <= o.getStartPosition() + o.getLength()))
            .toList();
        if (outermost.isEmpty()) {
            return null;
        }
        ASTRewrite rewrite = ASTRewrite.create(resolved.getAST());
        for (BodyDeclaration member : outermost) {
            rewrite.remove(member, null);
        }
        return rewrite.rewriteAST(document, null);
    }

    /** The one name a method, a type or a single-variable field declares, else null. */
    private static String nameOf(BodyDeclaration member) {
        if (member instanceof MethodDeclaration method) {
            return method.getName().getIdentifier();
        }
        if (member instanceof AbstractTypeDeclaration type) {
            return type.getName().getIdentifier();
        }
        if (member instanceof FieldDeclaration field && field.fragments().size() == 1) {
            return ((VariableDeclarationFragment) field.fragments().get(0)).getName().getIdentifier();
        }
        return null;
    }

    private static boolean hasErrorWithin(CompilationUnit resolved, BodyDeclaration member) {
        int start = member.getStartPosition();
        int end = start + member.getLength();
        for (IProblem problem : resolved.getProblems()) {
            if (problem.isError() && problem.getSourceStart() >= start && problem.getSourceEnd() < end) {
                return true;
            }
        }
        return false;
    }

    private static boolean isReferencedOutside(CompilationUnit resolved, BodyDeclaration member, String name) {
        int start = member.getStartPosition();
        int end = start + member.getLength();
        boolean[] found = {false};
        resolved.accept(new ASTVisitor() {
            @Override
            public boolean visit(SimpleName simple) {
                int at = simple.getStartPosition();
                if (simple.getIdentifier().equals(name) && (at < start || at >= end)) {
                    found[0] = true;
                }
                return true;
            }
        });
        return found[0];
    }

    /** One change of a text: {@code length} characters at {@code offset} become {@code text}. */
    private record Change(int offset, int length, String text) {
    }

    /** The changes of an edit tree as plain values, or null when it holds a kind this does not map. */
    private static List<Change> leavesOf(TextEdit edit) {
        List<Change> out = new ArrayList<>();
        Deque<TextEdit> pending = new ArrayDeque<>();
        pending.push(edit);
        while (!pending.isEmpty()) {
            TextEdit e = pending.pop();
            if (e.hasChildren()) {
                for (TextEdit child : e.getChildren()) {
                    pending.push(child);
                }
            } else if (e instanceof DeleteEdit) {
                out.add(new Change(e.getOffset(), e.getLength(), ""));
            } else if (e instanceof InsertEdit insert) {
                out.add(new Change(e.getOffset(), 0, insert.getText()));
            } else if (e instanceof ReplaceEdit replace) {
                out.add(new Change(e.getOffset(), e.getLength(), replace.getText()));
            } else if (!(e instanceof MultiTextEdit)) {
                return null;
            }
        }
        out.sort(Comparator.comparingInt(Change::offset));
        return out;
    }

    /** Whether every change removes text and inserts none. */
    private static boolean onlyDeletes(List<Change> changes) {
        return changes.stream().allMatch(c -> c.length() > 0 && c.text().isEmpty());
    }

    /**
     * A deletion given against the text left after the earlier deletions {@code gaps} (sorted,
     * in the original text), as deletions against the original text: the part of it that spans an
     * earlier gap is cut into pieces around that gap.
     */
    private static List<Change> toOriginal(List<Change> gaps, Change leaf) {
        int from = leaf.offset() + removedBefore(gaps, leaf.offset(), true);
        int to = leaf.offset() + leaf.length() + removedBefore(gaps, leaf.offset() + leaf.length(), false);
        List<Change> pieces = new ArrayList<>();
        int cursor = from;
        for (Change gap : gaps) {
            if (gap.offset() >= from && gap.offset() + gap.length() <= to) {
                if (gap.offset() > cursor) {
                    pieces.add(new Change(cursor, gap.offset() - cursor, ""));
                }
                cursor = gap.offset() + gap.length();
            }
        }
        if (to > cursor) {
            pieces.add(new Change(cursor, to - cursor, ""));
        }
        return pieces;
    }

    /** How many characters the gaps before position {@code current} of the shortened text removed. */
    private static int removedBefore(List<Change> gaps, int current, boolean includingAtPosition) {
        int removed = 0;
        for (Change gap : gaps) {
            int at = gap.offset() - removed;
            if (current > at || (includingAtPosition && current == at)) {
                removed += gap.length();
            } else {
                break;
            }
        }
        return removed;
    }

    /** Whether applying {@code edit} to {@code text} gives another text. */
    private static boolean changesText(TextEdit edit, String text) throws Exception {
        Document document = new Document(text);
        edit.apply(document);
        return !document.get().equals(text);
    }

    /** One edit over the smallest range of {@code original} that holds every changed character. */
    private static TextEdit spanning(String original, String changed) {
        if (original.equals(changed)) {
            return null;
        }
        int prefix = 0;
        int most = Math.min(original.length(), changed.length());
        while (prefix < most && original.charAt(prefix) == changed.charAt(prefix)) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < most - prefix
                && original.charAt(original.length() - 1 - suffix) == changed.charAt(changed.length() - 1 - suffix)) {
            suffix++;
        }
        return new ReplaceEdit(prefix, original.length() - prefix - suffix,
            changed.substring(prefix, changed.length() - suffix));
    }

    /**
     * The same unit, parsed so that its unused-code problems are actually present.
     *
     * <p>Both switches are load-bearing. The options make the compiler REPORT unused
     * private members and locals whatever the project thinks of them, which is this rule's
     * FLOOR — never its ceiling. The map starts as the project's own options, so a project
     * reporting more (unused imports, here) hands those problems to the fix engine too,
     * and the flags in {@link #edit} are what decide whether to act on them. The forced
     * detection makes it compute the problems rather than serve a cached AST that has
     * none.</p>
     */
    private static CompilationUnit reparseReportingUnused(ICompilationUnit unit) {
        IJavaProject project = unit.getJavaProject();
        Map<String, String> options = new HashMap<>(
            project == null ? JavaCore.getOptions() : project.getOptions(true));
        options.put(JavaCore.COMPILER_PB_UNUSED_PRIVATE_MEMBER, JavaCore.WARNING);
        options.put(JavaCore.COMPILER_PB_UNUSED_LOCAL, JavaCore.WARNING);

        ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
        parser.setSource(unit);
        parser.setResolveBindings(true);
        parser.setBindingsRecovery(true);
        parser.setCompilerOptions(options);
        parser.setForceProblemDetection(true);
        return parser.createAST(null) instanceof CompilationUnit parsed ? parsed : null;
    }
}
