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
import org.jawata.mcp.change.CheckedChange;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.change.RefactoringEngine;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.refactoring.JdtRefactoringEngine;
import org.jawata.mcp.refactoring.RecipeEngine;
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
 * which was written ({@link #WRITTEN_AS}) and, for a class, why it is no record ({@link #WHY_NOT_A_RECORD}). Performing the
 * changes as one, and handing the class back where the way is declined, is {@link AbstractRecordEndingTool}'s; this class says
 * which changes they are ({@link #toTheRecord}).</p>
 */
public class ExtractClassTool extends AbstractRecordEndingTool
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


    private final RefactoringEngine engine = new JdtRefactoringEngine();

    public ExtractClassTool(Supplier<IJdtService> serviceSupplier, RefactoringChangeCache cache) {
        super(serviceSupplier, cache);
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

        String refName = referenceFieldOf(arguments, newTypeName);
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
        writtenAsAClass(extras, !notFinal.isEmpty()
            ? "the moved field(s) " + notFinal + " are not final, and a record's components never change"
            : !accessors ? "createGetterSetter=false was asked, so the moved fields are reached directly, and a record is reached"
                + " through its accessors"
            : null);
        if (checked.hasWarnings()) {
            extras.put("warnings", checked.messages());
        }
        String summary = "extract class " + newTypeName + " from " + caretType.getElementName()
            + "; moved " + wanted;
        return Preparation.of(checked.change(), summary, extras);
    }

    /** The name of the old class's field that holds the new object: the caller's, or the new type's name with a small first letter. */
    private String referenceFieldOf(JsonNode arguments, String newTypeName) {
        String refName = getStringParam(arguments, "fieldName");
        if (refName == null || refName.isBlank()) {
            refName = Character.toLowerCase(newTypeName.charAt(0)) + newTypeName.substring(1);
        }
        return refName;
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
    protected ToTheRecord toTheRecord(IJdtService service, JsonNode arguments) throws Exception {
        IType holder = service.getTypeAtPosition(java.nio.file.Path.of(getStringParam(arguments, "filePath")),
            getIntParam(arguments, "line", -1), getIntParam(arguments, "column", -1));
        String newTypeName = getStringParam(arguments, "newTypeName");
        String referenceField = referenceFieldOf(arguments, newTypeName);
        boolean topLevel = getBooleanParam(arguments, "createTopLevel", true);
        List<RecipeEngine.Step> afterTheExtraction = List.of(
            () -> {
                SettersToConstruction.Prepared once =
                    SettersToConstruction.prepare(service, holder, writtenType(holder, newTypeName, topLevel), referenceField);
                if (once.declined() != null) {
                    throw new Declined(once.declined());
                }
                return once.change();
            },
            () -> convertedToARecord(writtenType(holder, newTypeName, topLevel)));
        return new ToTheRecord(afterTheExtraction,
            "extract record " + newTypeName + " from " + holder.getElementName() + "; moved " + stringArray(arguments, "fields"),
            topLevel ? newTypeName + ".java" : null, holder.getCompilationUnit());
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
