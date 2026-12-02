package org.jawata.mcp.tools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.jdt.core.IField;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.ILocalVariable;
import org.eclipse.jdt.core.IMember;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.ITypeParameter;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.internal.corext.refactoring.rename.JavaRenameProcessor;
import org.eclipse.jdt.internal.corext.refactoring.rename.MethodChecks;
import org.eclipse.jdt.internal.corext.refactoring.rename.RenameEnumConstProcessor;
import org.eclipse.jdt.internal.corext.refactoring.rename.RenameFieldProcessor;
import org.eclipse.jdt.internal.corext.refactoring.rename.RenameLocalVariableProcessor;
import org.eclipse.jdt.internal.corext.refactoring.rename.RenameMethodProcessor;
import org.eclipse.jdt.internal.corext.refactoring.rename.RenameNonVirtualMethodProcessor;
import org.eclipse.jdt.internal.corext.refactoring.rename.RenameTypeParameterProcessor;
import org.eclipse.jdt.internal.corext.refactoring.rename.RenameTypeProcessor;
import org.eclipse.jdt.internal.corext.refactoring.rename.RenameVirtualMethodProcessor;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.TextChange;
import org.eclipse.ltk.core.refactoring.participants.RenameRefactoring;
import org.eclipse.text.edits.TextEdit;
import org.jawata.core.IJdtService;
import org.jawata.mcp.change.ChangeEngine;
import org.jawata.mcp.change.CheckedChange;
import org.jawata.mcp.change.ExternalTextChange;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.change.RefactoringEngine;
import org.jawata.mcp.knowledge.ExperienceStore;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.refactoring.JdtRefactoringEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Rename a symbol across the project.
 *
 * <p>Sprint 14b: auto-applies by default (contract base
 * {@link AbstractApplyingRefactoringTool}) — returns
 * {@code { filesModified, diff, undoChangeId, summary }}; with
 * {@code auto_apply: false} stages the change and returns
 * {@code { changeId, diff, summary }}.</p>
 *
 * <p>Sprint 25 (D1a): the rename transformation is computed by JDT's own
 * rename processors (the engines behind the IDE's Refactor → Rename), driven
 * through the {@link RefactoringEngine} seam. The original implementation was a
 * hand-rolled AST walker that matched occurrences by binding key — it worked,
 * but re-derived reference resolution the JDT engine already does correctly,
 * and did not run the engine's precondition analysis (name collisions,
 * overridden-method ripples, shadowing). The JDT engine resolves references
 * exhaustively, renames a type's constructors and file with it, and REFUSES a
 * rename its preconditions reject — with its reasons in the response. The
 * v2.12.1 compile-verify gate in the contract base stays wrapped around the
 * applied change.</p>
 */
public class RenameSymbolTool extends AbstractApplyingRefactoringTool {

    private static final Logger log = LoggerFactory.getLogger(RenameSymbolTool.class);

    private final RefactoringEngine engine = new JdtRefactoringEngine();

    private static final Set<String> RESERVED_WORDS = Set.of(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
        "class", "const", "continue", "default", "do", "double", "else", "enum",
        "extends", "final", "finally", "float", "for", "goto", "if", "implements",
        "import", "instanceof", "int", "interface", "long", "native", "new", "package",
        "private", "protected", "public", "return", "short", "static", "strictfp",
        "super", "switch", "synchronized", "this", "throw", "throws", "transient",
        "try", "void", "volatile", "while", "true", "false", "null", "var", "yield",
        "record", "sealed", "permits", "non-sealed"
    );

    /**
     * The knowledge store whose anchors follow a rename — Sprint 28f Stage 7.
     *
     * <p>A {@code Supplier} rather than the store itself because the application registers
     * its tools and opens its store in an order this class must not depend on; reading the
     * field at call time is the same idiom {@code serviceSupplier} already uses here.</p>
     *
     * <p><b>Null is a real state and it is the TESTS', not production's.</b> Most tests
     * construct this tool with no store at all, and a rename must work there. What must not
     * happen is production quietly ending up in that state, so the single constructor takes
     * the parameter — there is no store-less overload to fall into.</p>
     *
     * <p><b>There is deliberately NO {@code followsAnchors()} accessor, and the reason is a
     * gate refusing the one this class used to carry.</b> It existed so
     * {@code RenameFollowsIntoTheStoreTest} could ask whether the store had arrived, and its
     * only callers were that test — which the unwired gate reports as a hollow member, a
     * capability wired nowhere. The gate was right twice over: an accessor reports the
     * DECLARATION, and a tool holding a store it never consults would have answered true. The
     * test now PERFORMS a rename through the tool {@code RefactoringDoors.standalone} builds
     * and asserts the anchor moved, which is the same question put in the one form a field
     * being set cannot satisfy.</p>
     */
    private final Supplier<ExperienceStore> knowledge;

    public RenameSymbolTool(Supplier<IJdtService> serviceSupplier,
                            RefactoringChangeCache changeCache,
                            Supplier<ExperienceStore> knowledge) {
        super(serviceSupplier, changeCache);
        this.knowledge = knowledge;
    }

    @Override
    public String getName() {
        return "rename_symbol";
    }

    @Override
    public String getDescription() {
        return """
            Rename a variable, method, field or type and all its references (a type's file too). Position
            (ZERO-BASED) or symbol, plus newName. Undoable; refuses conflicts.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Map.of(
            "edits", Map.of(
                "type", "boolean",
                "description", "With auto_apply false: return positioned edits per file for an editor; no changeId."
            ),
            "filePath", Map.of(
                "type", "string",
                "description", "Source file."
            ),
            "line", Map.of(
                "type", "integer",
                "description", "Zero-based line."
            ),
            "column", Map.of(
                "type", "integer",
                "description", "Zero-based column."
            ),
            "newName", Map.of(
                "type", "string",
                "description", "New name."
            ),
            "symbol", org.jawata.mcp.tools.shared.FqnTarget.symbolSchemaProperty(
                "type, method or field (locals: position only)")
        ));
        // Sprint 24 (D1): position OR name form; only newName is always required.
        schema.put("required", List.of("newName"));
        return withAutoApply(withProjectKey(schema));
    }

    @Override
    protected Preparation prepareChange(IJdtService service, JsonNode arguments) throws Exception {
        // Sprint 24 (D1) name form: symbol="pkg.Type#member" resolves to a
        // position IN PLACE, so the position path below proceeds untouched. The
        // schema has advertised this since v2.13.x but it was never wired here —
        // passing symbol= without filePath failed "filePath Required", making the
        // whole-symbol-refactoring steering false (v2.14.1 audit finding #3).
        java.util.Optional<ToolResponse> nameForm =
            org.jawata.mcp.tools.shared.FqnTarget.materializePosition(service, arguments);
        if (nameForm.isPresent()) {
            return Preparation.fail(nameForm.get());
        }

        String filePath = getStringParam(arguments, "filePath");
        if (filePath == null || filePath.isBlank()) {
            return Preparation.fail(ToolResponse.invalidParameter("filePath",
                "Required — pass filePath+line+column, or symbol=\"pkg.Type#member\"."));
        }

        int line = getIntParam(arguments, "line", -1);
        int column = getIntParam(arguments, "column", -1);
        String newName = getStringParam(arguments, "newName");

        if (line < 0 || column < 0) {
            return Preparation.fail(ToolResponse.invalidParameter("line/column", "Must be >= 0"));
        }

        if (newName == null || newName.isBlank()) {
            return Preparation.fail(ToolResponse.invalidParameter("newName", "Required"));
        }

        if (!isValidJavaIdentifier(newName)) {
            return Preparation.fail(
                ToolResponse.invalidParameter("newName", "Not a valid Java identifier"));
        }

        ToolResponse unresolved = org.jawata.mcp.tools.shared.UnresolvedFile.ofTheFileNamed(service, arguments);
        if (unresolved != null) {
            return Preparation.fail(unresolved);
        }
        Path path = Path.of(filePath);

        // Same reliable position resolution the other tools use.
        IJavaElement element = service.getElementAtPosition(path, line, column);
        if (element == null) {
            return Preparation.fail(ToolResponse.symbolNotFound("No symbol at position"));
        }

        // A caret on a constructor means "rename the class": JDT renames a type's
        // constructors as part of the type rename, so redirect to the declaring
        // type (the hand-rolled tool special-cased this the other way; JDT makes
        // it free once the target is the type).
        if (element instanceof IMethod method && method.isConstructor()) {
            IType declaring = method.getDeclaringType();
            if (declaring != null) {
                element = declaring;
            }
        }

        String oldName = element.getElementName();
        String symbolKind = getElementKind(element);

        if (oldName.equals(newName)) {
            return Preparation.fail(
                ToolResponse.invalidParameter("newName", "Same as current name"));
        }

        JavaRenameProcessor processor = renameProcessorFor(element);
        if (processor == null) {
            return Preparation.fail(ToolResponse.invalidParameter("position",
                "Cannot rename a " + element.getClass().getSimpleName() + " at this position"));
        }
        processor.setNewElementName(newName);
        enableReferenceUpdates(processor);

        RenameRefactoring refactoring = new RenameRefactoring(processor);
        CheckedChange checked = engine.propose(refactoring,
            "rename " + oldName + " -> " + newName);
        if (checked.isRefused()) {
            return Preparation.fail(ToolResponse.error(
                "RENAME_REFUSED",
                "rename_symbol refused '" + oldName + "' -> '" + newName + "': "
                    + checked.messages(),
                "JDT's rename engine rejected this rename — a name collision, an "
                    + "unresolvable reference, or an unsupported target. Adjust the new "
                    + "name or the target and retry. No files were modified."));
        }

        Change change = checked.change();

        org.jawata.mcp.tools.shared.MapperXmlRename.Outcome mapperXml = element instanceof IMethod renamedMethod
            ? org.jawata.mcp.tools.shared.MapperXmlRename.of(service, renamedMethod, newName)
            : org.jawata.mcp.tools.shared.MapperXmlRename.Outcome.none();
        if (!mapperXml.refusals().isEmpty()) {
            change.dispose();
            return Preparation.fail(ToolResponse.error(
                "RENAME_REFUSED",
                "rename_symbol refused '" + oldName + "' -> '" + newName + "': the interface overloads '"
                    + oldName + "' and MyBatis binds a mapper XML " + String.join("; ", mapperXml.refusals())
                    + " to the name alone. Renaming the Java method would orphan that statement at runtime.",
                "Rename the statement and its overloads together by hand, or give the overloads distinct "
                    + "names first. No files were modified."));
        }
        if (!mapperXml.changes().isEmpty()) {
            CompositeChange combined = new CompositeChange("rename " + oldName + " -> " + newName);
            combined.add(change);
            mapperXml.changes().forEach(combined::add);
            change = combined;
        }

        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("oldName", oldName);
        extras.put("newName", newName);
        extras.put("symbolKind", symbolKind);
        extras.put("filesAffected", ChangeEngine.affectedFilePaths(change, org.jawata.mcp.java.JavaChange.contextFor(service)).size());
        extras.put("totalEdits", countTextEdits(change));
        if (!mapperXml.warnings().isEmpty()) {
            List<String> warnings = new ArrayList<>();
            if (checked.hasWarnings()) {
                warnings.add(checked.messages());
            }
            warnings.addAll(mapperXml.warnings());
            extras.put("warnings", warnings);
        } else if (checked.hasWarnings()) {
            extras.put("warnings", checked.messages());
        }
        if (!mapperXml.files().isEmpty()) {
            extras.put("mapperXmlUpdated", mapperXml.files());
        }
        if (mapperXml.checked()) {
            extras.put("mapperXmlVerified", mapperXml.warnings().isEmpty());
        }

        // Report the file rename JDT performs for a primary type. The change
        // ALREADY includes the compilation-unit rename (RenameTypeProcessor renames
        // the CU when the type is the primary type) — this only names it in the
        // response; no extra change is added.
        if (element instanceof IType type
                && type.getCompilationUnit() != null
                && (oldName + ".java").equals(type.getCompilationUnit().getElementName())) {
            extras.put("fileRenamed", oldName + ".java -> " + newName + ".java");
            // The same rename as places on disk, for an editor that applies the edits itself and must also rename the file.
            org.eclipse.core.resources.IResource unitFile = type.getCompilationUnit().getResource();
            if (unitFile != null && unitFile.getLocation() != null) {
                Path from = unitFile.getLocation().toFile().toPath();
                extras.put("fileRenames", List.of(Map.of("from", from.toString(), "to", from.resolveSibling(newName + ".java").toString())));
            }
        }

        String summary = "rename " + symbolKind + " '" + oldName + "' -> '" + newName + "'";
        log.debug("rename_symbol via JDT rename processor: {}", summary);

        // THE KNOWLEDGE ANCHORED AT THIS NAME FOLLOWS IT — but only if the rename lands.
        // Deriving both names HERE is the whole reason this is the tool's work and not the
        // pipeline's: `extras` already carries oldName/newName and they are SIMPLE names
        // (`renderMonthly`), while an anchor is `com.example.Reports#renderMonthly`. A
        // follower reading extras would match nothing every time and report zero — which is
        // also the honest answer when a member has no job, so it would have looked like it
        // was working. This method holds the IJavaElement and can spell both properly.
        String fromAnchor = anchorOf(element);
        AfterApply follow = fromAnchor == null ? null
            : () -> moveAnchors(fromAnchor, renamedAnchor(fromAnchor, newName));
        return Preparation.of(change, summary, extras, follow);
    }

    /**
     * The element's anchor in the STORE's own spelling, or null when nothing can be
     * anchored there.
     *
     * <p>Dot-separated for a nested type ({@code pkg.Outer.Inner}), because that is what
     * {@code SymbolAnchorResolver} writes when it anchors a row and what
     * {@code ExperienceRetrieval} resolves one by; the {@code $} spelling of the no-argument
     * {@code getFullyQualifiedName} is a different string and would match nothing. Row 54 of
     * the previous sprint lost a whole migration to exactly that pair.</p>
     *
     * <p>A local variable, a package or a compilation unit answers null: the store anchors
     * types and their members, and nothing else.</p>
     */
    private static String anchorOf(IJavaElement element) {
        if (element instanceof IType type) {
            return type.getFullyQualifiedName('.');
        }
        if (element instanceof IMember member) {
            IType declaring = member.getDeclaringType();
            return declaring == null ? null
                : declaring.getFullyQualifiedName('.') + "#" + member.getElementName();
        }
        return null;
    }

    /** The same anchor with its LAST segment replaced — the member, or the type's own name. */
    private static String renamedAnchor(String anchor, String newName) {
        int hash = anchor.indexOf('#');
        if (hash >= 0) {
            return anchor.substring(0, hash + 1) + newName;
        }
        int dot = anchor.lastIndexOf('.');
        return dot < 0 ? newName : anchor.substring(0, dot + 1) + newName;
    }

    /**
     * Move every row anchored at {@code from} to {@code to}, and say how many moved.
     *
     * <p><b>Zero is reported by SILENCE, deliberately.</b> Most renamed members have no job
     * describing them, so nothing-to-move is the normal case and a {@code anchorsMoved: 0}
     * on every rename in the product would be noise. The consequence is stated rather than
     * hidden: this response cannot distinguish "followed, nothing to move" from "no store
     * was wired". That second state is covered where it belongs — by a test on the tool the
     * application actually registers, not by a disclaimer on every successful rename.</p>
     *
     * <h2>The boundary: a TYPE rename does not carry its members' anchors</h2>
     *
     * <p>{@code moveSymbolAnchor} matches a WHOLE name, which is right and was chosen
     * deliberately — a prefix match cannot tell {@code Reports#render} from
     * {@code Reports#renderDaily}. So renaming the TYPE {@code Reports} moves a row anchored
     * at {@code com.example.Reports} and NOT the rows at
     * {@code com.example.Reports#renderMonthly}. Those are not lost silently: their type no
     * longer resolves either, so {@code refresh} marks them stale by the machinery that
     * already exists, and re-cataloguing restores them. A member rename is followed
     * automatically; a type rename is detected and re-derived. Recorded at C7 rather than
     * widened here, because widening means a second store verb and its own gate.</p>
     */
    private Map<String, Object> moveAnchors(String from, String to) {
        ExperienceStore store = knowledge == null ? null : knowledge.get();
        if (store == null) {
            return Map.of();
        }
        try {
            int moved = store.moveSymbolAnchor(from, to);
            return moved == 0 ? Map.of() : Map.of("anchorsMoved", moved);
        } catch (RuntimeException e) {
            // The rename SUCCEEDED; the store did not follow. Both halves are true and the
            // caller is told both — an empty result on failure is this codebase's recorded
            // deepest bug class, and it must be in the RESPONSE rather than a log.
            log.warn("rename_symbol: anchors did not follow {} -> {}: {}", from, to,
                e.getMessage(), e);
            return Map.of("anchorsFollowFailed",
                "the rename applied; knowledge anchored at " + from + " did NOT move ("
                    + e.getMessage() + "). Re-anchor or re-catalogue that member.");
        }
    }

    /** Map a resolved Java element to the JDT rename processor for its kind. */
    private static JavaRenameProcessor renameProcessorFor(IJavaElement element)
            throws JavaModelException {
        if (element instanceof IType type) {
            return new RenameTypeProcessor(type);
        }
        if (element instanceof IField field) {
            return field.isEnumConstant()
                ? new RenameEnumConstProcessor(field)
                : new RenameFieldProcessor(field);
        }
        if (element instanceof IMethod method) {
            // Virtual (rippling) vs non-virtual: JDT's own selection logic, so an
            // overridden/overriding method renames across its whole hierarchy.
            return MethodChecks.isVirtual(method)
                ? new RenameVirtualMethodProcessor(method)
                : new RenameNonVirtualMethodProcessor(method);
        }
        if (element instanceof ILocalVariable local) {
            return new RenameLocalVariableProcessor(local);
        }
        if (element instanceof ITypeParameter typeParam) {
            return new RenameTypeParameterProcessor(typeParam);
        }
        return null;
    }

    /**
     * Turn reference updating ON. The processors expose the setter but do not
     * all default it on; a rename that skipped references is exactly the fault
     * this migration removes, so set it explicitly for every kind.
     */
    private static void enableReferenceUpdates(JavaRenameProcessor processor) {
        if (processor instanceof RenameTypeProcessor p) {
            p.setUpdateReferences(true);
        } else if (processor instanceof RenameFieldProcessor p) {
            p.setUpdateReferences(true);
        } else if (processor instanceof RenameMethodProcessor p) {
            p.setUpdateReferences(true);
        } else if (processor instanceof RenameLocalVariableProcessor p) {
            p.setUpdateReferences(true);
        } else if (processor instanceof RenameTypeParameterProcessor p) {
            p.setUpdateReferences(true);
        }
    }

    /** Count the leaf text edits across a change tree — reported as {@code totalEdits}. */
    private static int countTextEdits(Change change) {
        if (change instanceof CompositeChange composite) {
            int total = 0;
            for (Change child : composite.getChildren()) {
                total += countTextEdits(child);
            }
            return total;
        }
        if (change instanceof TextChange textChange) {
            TextEdit root = textChange.getEdit();
            return root == null ? 0 : countLeafEdits(root);
        }
        if (change instanceof ExternalTextChange external) {
            return external.edits();
        }
        return 0;
    }

    private static int countLeafEdits(TextEdit edit) {
        if (!edit.hasChildren()) {
            // A leaf that actually rewrites text (a MultiTextEdit container with
            // no children rewrites nothing).
            return 1;
        }
        int total = 0;
        for (TextEdit child : edit.getChildren()) {
            total += countLeafEdits(child);
        }
        return total;
    }

    private boolean isValidJavaIdentifier(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        if (!Character.isJavaIdentifierStart(name.charAt(0))) {
            return false;
        }
        for (int i = 1; i < name.length(); i++) {
            if (!Character.isJavaIdentifierPart(name.charAt(i))) {
                return false;
            }
        }
        return !RESERVED_WORDS.contains(name);
    }

    private String getElementKind(IJavaElement element) {
        if (element instanceof IType type) {
            try {
                if (type.isInterface()) return "Interface";
                if (type.isEnum()) return "Enum";
                if (type.isAnnotation()) return "Annotation";
            } catch (JavaModelException e) {
                log.debug("Error checking type kind: {}", e.getMessage());
            }
            return "Class";
        }
        if (element instanceof IMethod method) {
            try {
                return method.isConstructor() ? "Constructor" : "Method";
            } catch (JavaModelException e) {
                return "Method";
            }
        }
        if (element instanceof IField) return "Field";
        if (element instanceof ILocalVariable) return "LocalVariable";
        if (element instanceof ITypeParameter) return "TypeParameter";
        return "Unknown";
    }
}
