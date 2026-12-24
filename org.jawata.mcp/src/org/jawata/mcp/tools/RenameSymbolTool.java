package org.jawata.mcp.tools;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.jawata.core.IJdtService;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.change.RefactoringEngine;
import org.jawata.mcp.java.JavaRenaming;
import org.jawata.mcp.knowledge.ExperienceStore;
import org.jawata.mcp.models.ToolResponse;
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

        if (!JavaRenaming.isValidJavaIdentifier(newName)) {
            return Preparation.fail(
                ToolResponse.invalidParameter("newName", "Not a valid Java identifier"));
        }

        ToolResponse unresolved = org.jawata.mcp.tools.shared.UnresolvedFile.ofTheFileNamed(service, arguments);
        if (unresolved != null) {
            return Preparation.fail(unresolved);
        }
        Path path = Path.of(filePath);

        // The Java rename preparation (JDT's processors, the refusals, the report extras) lives in JavaRenaming.
        JavaRenaming.Outcome outcome = new JavaRenaming(() -> service).prepare(service, path, line, column, newName);
        if (outcome.refusal() != null) {
            return Preparation.fail(outcome.refusal());
        }

        String fromAnchor = outcome.fromAnchor();
        AfterApply follow = fromAnchor == null ? null
            : () -> moveAnchors(fromAnchor, renamedAnchor(fromAnchor, newName));
        return Preparation.of(outcome.change(), outcome.summary(), outcome.extras(), follow);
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
}
