package org.jawata.mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IField;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.refactoring.descriptors.ExtractClassDescriptor;
import org.eclipse.jdt.internal.corext.refactoring.structure.ExtractClassRefactoring;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.jawata.core.IJdtService;
import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.ChangeEngine;
import org.jawata.mcp.change.CheckedChange;
import org.jawata.mcp.change.DiffRenderer;
import org.jawata.mcp.change.DiffView;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.change.RefactoringEngine;
import org.jawata.mcp.java.JavaChange;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.refactoring.JdtRefactoringEngine;
import org.jawata.mcp.refactoring.RecipeEngine;
import org.jawata.mcp.tools.data.ClassToRecordTool;
import org.jawata.mcp.tools.data.SettersToConstruction;
import org.jawata.mcp.tools.shared.HeadlessJdtConfig;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * <b>Extract Class</b> — the {@code extract(kind=class)} delegate.
 *
 * <p>Moves a group of fields out of an over-full class into a new one, leaving
 * the original holding a reference to it and every access rewritten to go
 * through that reference. Sprint 28d's operation survey ranked this FIRST of the
 * missing operations: 9 of 19 sampled catalogue patterns route through it,
 * because every "introduce a new collaborator" pattern — adapter, facade,
 * command, visitor, repository, service-layer, DAO, abstract-factory,
 * circuit-breaker — needs exactly this move and no engine we shipped could make
 * it.</p>
 *
 * <h2>Delegated, not hand-rolled</h2>
 *
 * <p>JDT ships {@link ExtractClassRefactoring}, and it is the same engine the
 * IDE's Refactor &gt; Extract Class runs. Reimplementing it would mean
 * re-deriving field-access rewriting, constructor threading and reference
 * migration that already exist and are already correct. So this tool's job is
 * narrow: resolve the caret, validate the request, describe it, and refuse
 * clearly when JDT refuses.</p>
 *
 * <h2>Why Move Field is not a separate operation</h2>
 *
 * <p>The survey measured standalone Move Field demand at 2 paths, against 9 as
 * the constituent atom INSIDE this one — and Move Function cannot substitute,
 * because it needs a target that already owns the state, so the field move and
 * the class creation have to be atomic with each other. Move Field therefore
 * ships inside Extract Class rather than beside it.</p>
 *
 * <h2>The headless prerequisite, learned the hard way</h2>
 *
 * <p>{@link HeadlessJdtConfig#ensureInitialized()} must run first, and at Stage 7
 * it had to be TAUGHT to register the {@code NEWTYPE} code template. Without it
 * {@code CodeGeneration.getCompilationUnitContent} returns null and JDT passes
 * that null to {@code Buffer.setContents} — this refactoring then throws inside
 * {@code createChange} <b>after both precondition checks return clean</b>. Every
 * precondition green and nothing to apply.</p>
 *
 * <h2>The one thing JDT's engine gets wrong, and what is done about it (28h z150)</h2>
 *
 * <p>JDT writes a class with an empty constructor and a setter per field whatever the moved fields were, so FINAL fields came out
 * changeable. Where every moved field is final this tool goes on after JDT, to a record: see {@link #carryOut}. The answer says
 * which was written ({@link #EXTRACTED_AS}) and, for a class, why it is no record ({@link #WHY_NOT_A_RECORD}).</p>
 */
public class ExtractClassTool extends AbstractApplyingRefactoringTool
        implements ToolKindDelegate {

    /** Reached as {@code extract kind=class}. */
    @Override
    public String kindName() {
        return "class";
    }

    /** The bullet a client reads under {@code extract} — moved here from the door (M5). */
    @Override
    public String kindSummary() {
        return """
            move FIELDS into a new class and rewrite accesses: line, column (or typeName),
            newTypeName, fields[] (no default); fieldName, createTopLevel, createGetterSetter optional.
            All-FINAL fields end in a record; else a class, and whyNotARecord says why.""";
    }

    /** Structural: it introduces a TYPE and rewrites every access through it. */
    @Override
    public boolean isStructural() {
        return true;
    }


    /** The answer's key for WHAT was written: {@code record} when the moved fields ended in one, else {@code class}. */
    public static final String EXTRACTED_AS = "extractedAs";

    /** The answer's key for WHY a class was written and no record. Absent exactly when a record was written. */
    public static final String WHY_NOT_A_RECORD = "whyNotARecord";

    private final RefactoringEngine engine = new JdtRefactoringEngine();

    /** Asked for JDT's conversion of the extracted class, the last step of the way to a record. */
    private final ClassToRecordTool toRecord;

    public ExtractClassTool(Supplier<IJdtService> serviceSupplier, RefactoringChangeCache cache) {
        super(serviceSupplier, cache);
        this.toRecord = new ClassToRecordTool(serviceSupplier, cache);
    }

    @Override
    public String getName() {
        return "extract_class";
    }

    @Override
    public String getDescription() {
        return "Extract Class — move a group of fields out of a class into a new one, leaving "
            + "the original holding a reference and every access rewritten through it. Uses "
            + "JDT's own Extract Class engine. Delegate of extract(kind=class).";
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("filePath", Map.of("type", "string",
            "description", "Source file of the class to extract FROM."));
        properties.put("line", Map.of("type", "integer",
            "description", "Zero-based line on that class."));
        properties.put("column", Map.of("type", "integer",
            "description", "Zero-based column on that class."));
        properties.put("newTypeName", Map.of("type", "string",
            "description", "New class name."));
        properties.put("fields", Map.of("type", "array", "items", Map.of("type", "string"),
            "description", "class: field names to move."));
        properties.put("fieldName", Map.of("type", "string",
            "description", "class/combine_functions: name of the holding field."));
        properties.put("createTopLevel", Map.of("type", "boolean",
            "description", "class: own file (default true), else nested."));
        properties.put("createGetterSetter", Map.of("type", "boolean",
            "description", "class: generate accessors (default true)."));
        schema.put("properties", properties);
        schema.put("required", List.of("filePath", "line", "column", "newTypeName", "fields"));
        return withAutoApply(withProjectKey(schema));
    }

    @Override
    protected Preparation prepareChange(IJdtService service, JsonNode arguments) throws Exception {
        String filePath = getStringParam(arguments, "filePath");
        if (filePath == null || filePath.isBlank()) {
            return Preparation.fail(ToolResponse.invalidParameter("filePath", "Required."));
        }
        int line = getIntParam(arguments, "line", -1);
        int column = getIntParam(arguments, "column", -1);
        if (line < 0 || column < 0) {
            return Preparation.fail(ToolResponse.invalidParameter("line/column",
                "Must be >= 0 (zero-based)."));
        }
        String newTypeName = getStringParam(arguments, "newTypeName");
        if (newTypeName == null || !isIdentifier(newTypeName)) {
            return Preparation.fail(ToolResponse.invalidParameter("newTypeName",
                "A valid Java type name is required."));
        }
        List<String> wanted = stringArray(arguments, "fields");
        if (wanted.isEmpty()) {
            return Preparation.fail(ToolResponse.invalidParameter("fields",
                "Name at least one field to move. WHICH state travels together is the design "
                    + "decision this operation exists to carry out; there is no safe default."));
        }

        IType caretType = service.getTypeAtPosition(java.nio.file.Path.of(filePath), line, column);
        if (caretType == null) {
            return Preparation.fail(ToolResponse.invalidParameter("position",
                "No type at " + line + ":" + column + "."));
        }
        ICompilationUnit cu = caretType.getCompilationUnit();
        if (cu == null) {
            return Preparation.fail(ToolResponse.invalidParameter("type", "Source not available."));
        }
        if (caretType.isInterface() || caretType.isAnnotation()) {
            return Preparation.fail(ToolResponse.invalidParameter("type",
                "Caret must be on a class or enum — an interface has no instance state to move."));
        }

        // Every named field must EXIST on the caret type. A silently-ignored name
        // would extract a smaller class than asked for and report success.
        Set<String> present = new LinkedHashSet<>();
        for (IField f : caretType.getFields()) {
            present.add(f.getElementName());
        }
        List<String> missing = new ArrayList<>();
        for (String w : wanted) {
            if (!present.contains(w)) {
                missing.add(w);
            }
        }
        if (!missing.isEmpty()) {
            return Preparation.fail(ToolResponse.invalidParameter("fields",
                "Not a field of " + caretType.getElementName() + ": " + missing
                    + ". Declared fields: " + present));
        }

        // 28h z150: only fields that never change can end in a record, so the ones that are not final are named here.
        List<String> notFinal = new ArrayList<>();
        for (String w : wanted) {
            if (!org.eclipse.jdt.core.Flags.isFinal(caretType.getField(w).getFlags())) {
                notFinal.add(w);
            }
        }

        HeadlessJdtConfig.ensureInitialized();

        String refName = getStringParam(arguments, "fieldName");
        if (refName == null || refName.isBlank()) {
            refName = Character.toLowerCase(newTypeName.charAt(0)) + newTypeName.substring(1);
        }
        boolean topLevel = getBooleanParam(arguments, "createTopLevel", true);
        boolean accessors = getBooleanParam(arguments, "createGetterSetter", true);

        ExtractClassDescriptor descriptor = new ExtractClassDescriptor();
        descriptor.setType(caretType);
        descriptor.setClassName(newTypeName);
        descriptor.setPackage(caretType.getPackageFragment().getElementName());
        descriptor.setCreateTopLevel(topLevel);
        descriptor.setFieldName(refName);
        descriptor.setCreateGetterSetter(accessors);

        // Field instances are not constructible (private ctor): they come from the
        // descriptor's own reader, and the ones to move are FLAGGED.
        ExtractClassDescriptor.Field[] all = ExtractClassDescriptor.getFields(caretType);
        Set<String> wantedSet = new LinkedHashSet<>(wanted);
        for (ExtractClassDescriptor.Field f : all) {
            f.setCreateField(wantedSet.contains(f.getFieldName()));
        }
        descriptor.setFields(all);

        RefactoringStatus descriptorStatus = descriptor.validateDescriptor();
        if (descriptorStatus.hasFatalError()) {
            return Preparation.fail(ToolResponse.error(
                "EXTRACT_REFUSED",
                "extract_class refused: "
                    + descriptorStatus.getMessageMatchingSeverity(RefactoringStatus.FATAL),
                "JDT rejected the request before touching anything — usually a name that "
                    + "already exists in the package or the type. No files were modified."));
        }

        CheckedChange checked =
            engine.propose(new ExtractClassRefactoring(descriptor), "extract class " + newTypeName);
        if (checked.isRefused()) {
            return Preparation.fail(ToolResponse.error(
                "EXTRACT_REFUSED",
                "extract_class refused: " + checked.messages(),
                "JDT's Extract Class engine rejected it — a precondition failed (a name "
                    + "collision, or a field reference it cannot preserve). No files were "
                    + "modified."));
        }

        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("newClass", newTypeName);
        extras.put("package", caretType.getPackageFragment().getElementName());
        extras.put("extractedFrom", caretType.getElementName());
        extras.put("movedFields", wanted);
        extras.put("referenceField", refName);
        extras.put("createTopLevel", topLevel);
        extras.put(EXTRACTED_AS, "class");
        if (!notFinal.isEmpty()) {
            extras.put(WHY_NOT_A_RECORD, "the moved field(s) " + notFinal + " are not final, and a record's components never change");
        } else if (!accessors) {
            extras.put(WHY_NOT_A_RECORD, "createGetterSetter=false was asked, so the moved fields are reached directly, and a record is"
                + " reached through its accessors");
        }
        if (checked.hasWarnings()) {
            extras.put("warnings", checked.messages());
        }
        String summary = "extract class " + newTypeName + " from " + caretType.getElementName()
            + "; moved " + wanted;
        return Preparation.of(checked.change(), summary, extras);
    }

    /** How the try for a record ended: the answer when a record was written, else the reason why not, with everything taken back. */
    private record Ending(ToolResponse response, String declined) {
    }

    /**
     * 28h z150: moved fields that are all FINAL end in a record.
     *
     * <p>JDT's Extract Class writes a class with setters whatever the fields were, so values that could never change came out
     * changeable. A record takes three changes, each made on the files the one before wrote: JDT's extraction, the old class building
     * the new object once from its constructor's values ({@link SettersToConstruction}), and JDT's conversion of the new class to a
     * record. They are performed as one, verified at the end, and taken back by one undo handle.</p>
     *
     * <p>Where one of them declines, the caller gets what this operation always gave, the class, and {@link #WHY_NOT_A_RECORD} says
     * which case it was. A staged request ({@code auto_apply=false}) is one change by its nature and stays the class as well.</p>
     */
    @Override
    protected ToolResponse carryOut(IJdtService service, JsonNode arguments, boolean autoApply, Preparation theClass) {
        if (!autoApply && !theClass.extras.containsKey(WHY_NOT_A_RECORD)) {
            theClass.extras.put(WHY_NOT_A_RECORD, "auto_apply=false stages ONE change, and a record takes three, each made on the files the"
                + " one before wrote. Call again without auto_apply and the moved final fields end in a record; one undo handle takes all"
                + " of it back");
        }
        if (theClass.extras.containsKey(WHY_NOT_A_RECORD)) {
            return super.carryOut(service, arguments, autoApply, theClass);
        }
        try {
            IType holder = service.getTypeAtPosition(java.nio.file.Path.of(getStringParam(arguments, "filePath")),
                getIntParam(arguments, "line", -1), getIntParam(arguments, "column", -1));
            Ending ending = asARecord(service, arguments, holder, theClass);
            if (ending.response() != null) {
                return ending.response();
            }
            // The first change was performed and taken back, and a change is performed once, so the class is prepared again. The
            // model's copy of the file is dropped first: it is refreshed only when the workspace reports the write, which can come
            // after the next read (the race RecipeEngine closes its units for).
            ICompilationUnit unit = holder.getCompilationUnit();
            if (unit != null && unit.isOpen() && !unit.isWorkingCopy()) {
                unit.close();
            }
            Preparation again = prepareChange(service, arguments);
            if (again.error != null) {
                return again.error;
            }
            again.extras.put(WHY_NOT_A_RECORD, ending.declined());
            return super.carryOut(service, arguments, true, again);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(ExtractClassTool.class).warn("extract_class on final fields failed: {}", e.toString(), e);
            return ToolResponse.internalError(e);
        }
    }

    /** Performs the three changes as one. Whatever stops them is the reason returned, and nothing of them is left behind. */
    private Ending asARecord(IJdtService service, JsonNode arguments, IType holder, Preparation theClass) throws Exception {
        String newTypeName = (String) theClass.extras.get("newClass");
        String referenceField = (String) theClass.extras.get("referenceField");
        boolean topLevel = Boolean.TRUE.equals(theClass.extras.get("createTopLevel"));
        ChangeContext context = JavaChange.contextFor(service);
        // Keyed by the file itself: the engine spells one file's path in more than one way (relative to the project, or absolute).
        Map<java.nio.file.Path, String> before = new LinkedHashMap<>();
        for (String path : ChangeEngine.affectedFilePaths(theClass.change, context)) {
            before.put(service.getPathUtils().resolve(path), textOf(service, path));
        }

        String[] declined = new String[1];
        List<RecipeEngine.Step> steps = List.of(
            () -> theClass.change,
            () -> {
                SettersToConstruction.Prepared once =
                    SettersToConstruction.prepare(service, holder, extractedType(holder, newTypeName, topLevel), referenceField);
                if (once.declined() != null) {
                    declined[0] = once.declined();
                    throw new IllegalStateException(once.declined());
                }
                return once.change();
            },
            () -> {
                IType extracted = extractedType(holder, newTypeName, topLevel);
                CheckedChange conversion = engine.propose(toRecord.conversionOf(extracted, extracted.getCompilationUnit()),
                    "convert " + newTypeName + " to a record");
                if (conversion.isRefused()) {
                    declined[0] = "JDT's conversion to a record declined " + newTypeName + ": " + conversion.messages();
                    throw new IllegalStateException(declined[0]);
                }
                return conversion.change();
            });
        String summary = "extract record " + newTypeName + " from " + holder.getElementName() + "; moved " + theClass.extras.get("movedFields");
        RecipeEngine.Result result = RecipeEngine.run(summary, steps, service);
        if (!result.ok()) {
            return new Ending(null, declined[0] != null ? declined[0]
                : "a step on the way to the record failed and all of it was taken back (" + result.error() + ")");
        }
        if (!result.compileVerified()) {
            ChangeEngine.perform(result.compositeUndo(), context);
            return new Ending(null, "the record did not compile and was taken back: " + result.introducedErrors());
        }

        // The diff is from the files as they were before the FIRST change to the files as they are now. The file the extraction
        // created is shown from nothing: the engine's own diff starts at the class the first step wrote, which the caller never saw.
        List<DiffRenderer.FileDiff> diffs = new ArrayList<>();
        for (String path : result.modifiedFilePaths()) {
            java.nio.file.Path file = service.getPathUtils().resolve(path);
            String was = before.containsKey(file) ? before.get(file)
                : file.getFileName().toString().equals(newTypeName + ".java") ? "" : null;
            if (was == null) {
                // Not a file of this change. The engine's list also holds what a build wrote meanwhile, and a class file is no text.
                continue;
            }
            String now = textOf(service, path);
            if (!was.equals(now)) {
                diffs.add(new DiffRenderer.FileDiff(path, was, now));
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("operation", getName());
        data.put("applied", true);
        data.put("filesModified", result.modifiedFilePaths());
        data.put("compileVerified", true);
        DiffView.of(DiffRenderer.unifiedDiff(diffs), DiffView.fullRequested(arguments)).putInto(data);
        data.put("undoChangeId", changeCache.put(RefactoringChangeCache.Kind.UNDO, result.compositeUndo(), "undo: " + summary, "",
            result.modifiedFilePaths()));
        data.put("summary", summary);
        data.put(EXTRACTED_AS, "record");
        theClass.extras.forEach(data::putIfAbsent);
        return new Ending(ToolResponse.success(data, ResponseMeta.builder()
            .totalCount(result.modifiedFilePaths().size())
            .returnedCount(result.modifiedFilePaths().size())
            .suggestedNextTools(List.of(
                "compile_workspace to verify the whole workspace (this gate checked the modified files only)",
                "refactoring(action=undo) with the undoChangeId takes the record and the extraction back"))
            .build()), null);
    }

    /** The type the extraction wrote, looked up when asked: in its own file beside the old class, or nested in it. */
    private static IType extractedType(IType holder, String newTypeName, boolean topLevel) {
        IType extracted = topLevel ? holder.getPackageFragment().getCompilationUnit(newTypeName + ".java").getType(newTypeName)
            : holder.getType(newTypeName);
        if (!extracted.exists()) {
            throw new IllegalStateException(newTypeName + " is not where the extraction should have written it");
        }
        return extracted;
    }

    /** A file's text now; the empty text for a file that is not there. */
    private static String textOf(IJdtService service, String path) throws java.io.IOException {
        java.nio.file.Path file = service.getPathUtils().resolve(path);
        return java.nio.file.Files.exists(file) ? java.nio.file.Files.readString(file) : "";
    }

    private List<String> stringArray(JsonNode arguments, String name) {
        List<String> out = new ArrayList<>();
        JsonNode node = arguments == null ? null : arguments.get(name);
        if (node != null && node.isArray()) {
            node.forEach(n -> {
                String s = n.asText("");
                if (!s.isBlank()) {
                    out.add(s);
                }
            });
        }
        return out;
    }

    private static boolean isIdentifier(String s) {
        if (s == null || s.isEmpty() || !Character.isJavaIdentifierStart(s.charAt(0))) {
            return false;
        }
        for (int i = 1; i < s.length(); i++) {
            if (!Character.isJavaIdentifierPart(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
