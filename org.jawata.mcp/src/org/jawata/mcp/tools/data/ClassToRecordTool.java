package org.jawata.mcp.tools.data;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.ISourceRange;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.internal.corext.refactoring.code.ConvertToRecordRefactoring;
import org.jawata.core.IJdtService;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.AbstractRefactoringTool;
import org.jawata.mcp.tools.ToolKindDelegate;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * {@code data kind=class_to_record} — an immutable data class becomes a record (28h z150, his word of 2026-12-07: "Then this is a
 * bug and needs to be fixed").
 *
 * <p>jawata FOUND such classes ({@code find_modernization kind=class_to_record}, and {@code find_quality_issue kind=data_class}) and
 * had nothing that converts one, so a finding ended in a hand edit of the class and of every caller of its getters. JDT ships the
 * conversion ({@link ConvertToRecordRefactoring}, the editor's "Convert class to record"): the fields become the record's components,
 * the constructor and the getters go, and every {@code getX()} call becomes {@code x()}. This kind runs it under the gates every other
 * change runs under: checked, compiled, staged or applied, undoable.</p>
 *
 * <p>WHICH class may be converted is JDT's judgement and not this class's: a class JDT will not convert is refused in JDT's own words.
 * Two cases are answered here first, because JDT's words for them would send a reader the wrong way: a type that is a record already,
 * and a type that has no source in the workspace.</p>
 */
public final class ClassToRecordTool extends AbstractRefactoringTool implements ToolKindDelegate {

    /** WHICH precondition declined — see {@link org.jawata.mcp.models.ErrorInfo}. */
    public static final class Refusal {
        public static final String ALREADY_A_RECORD = "ALREADY_A_RECORD";
        public static final String NOT_A_SOURCE_CLASS = "NOT_A_SOURCE_CLASS";

        private Refusal() {
        }
    }

    public ClassToRecordTool(Supplier<IJdtService> serviceSupplier, RefactoringChangeCache changeCache) {
        super(serviceSupplier, changeCache);
    }

    @Override
    public String getName() {
        return "class_to_record";
    }

    @Override
    public String kindName() {
        return "class_to_record";
    }

    @Override
    public String kindSummary() {
        return """
            an immutable data class becomes a record, getX() calls become x() (JDT's Convert to Record):
            class position or typeName. Refuses what JDT refuses, in its words.""";
    }

    @Override
    public boolean isStructural() {
        return true;
    }

    @Override
    public Map<String, Object> parameterSchema() {
        return new LinkedHashMap<>();
    }

    @Override
    public String getDescription() {
        return "Convert an immutable data class into a record and rewrite its getter calls. Delegate of data (28h z150).";
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("typeName", Map.of("type", "string", "description", "Fully-qualified name of the class."));
        properties.put("filePath", Map.of("type", "string", "description", "Source file declaring the class (with line/column)."));
        properties.put("line", Map.of("type", "integer", "description", "Zero-based line."));
        properties.put("column", Map.of("type", "integer", "description", "Zero-based column."));
        schema.put("properties", properties);
        schema.put("required", List.of());
        return schema;
    }

    @Override
    public ToolResponse executeWithService(IJdtService service, JsonNode arguments) {
        try {
            // A NAME BECOMES A POSITION FIRST, by the resolver every door uses, and the class is then taken from the position
            // alone (28h z150). A caller writes typeName; a data_class finding hands over symbol together with the file and no
            // column. The data door has resolved either before it calls this (measured: skipping the call below changes nothing
            // through the door), so the call is for whoever asks this class directly. What changed here is that typeName no
            // longer has a lookup of its own beside the resolver's: one way to find the class, whichever word named it.
            java.util.Optional<ToolResponse> unresolvedName = org.jawata.mcp.tools.shared.FqnTarget.materializePosition(service, arguments);
            if (unresolvedName.isPresent()) {
                return unresolvedName.get();
            }
            String filePathStr = getStringParam(arguments, "filePath");
            int line = getIntParam(arguments, "line", -1);
            int column = getIntParam(arguments, "column", -1);
            if (filePathStr == null || filePathStr.isBlank()) {
                return ToolResponse.invalidParameter("typeName", "give typeName, or filePath with line and column on the class");
            }
            if (line < 0 || column < 0) {
                return ToolResponse.invalidCoordinates(line, column, "line and column are required with filePath and are zero-based");
            }
            Path filePath = service.getPathUtils().resolve(filePathStr);
            IJavaElement element = service.getElementAtPosition(filePath, line, column);
            IType type = element instanceof IType named ? named : element == null ? null : (IType) element.getAncestor(IJavaElement.TYPE);
            if (type == null) {
                return ToolResponse.invalidParameter("position", "the position names no class: " + filePathStr + ":" + line + ":" + column);
            }
            if (type.isRecord()) {
                return ToolResponse.preconditionNotMet(type.getFullyQualifiedName('.') + " is a record already, so there is nothing to convert.",
                    Refusal.ALREADY_A_RECORD);
            }
            ICompilationUnit unit = type.getCompilationUnit();
            if (unit == null || !type.isClass()) {
                return ToolResponse.preconditionNotMet(type.getFullyQualifiedName('.') + " is not a class with source in this workspace"
                    + " (an interface, an enum, an annotation, or a type from a library), and only such a class is converted.",
                    Refusal.NOT_A_SOURCE_CLASS);
            }
            ConvertToRecordRefactoring refactoring = conversionOf(type, unit);
            // The operation name is the door's, as for every kind of it: it is what the undo handle and the change cache record.
            return runRefactoring(service, refactoring, "data", arguments);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(ClassToRecordTool.class).warn("data kind=class_to_record failed: {}", e.toString(), e);
            return ToolResponse.internalError(e);
        }
    }

    public ConvertToRecordRefactoring conversionOf(IType type, ICompilationUnit unit) throws JavaModelException {
        ISourceRange name = type.getNameRange();
        org.jawata.mcp.tools.shared.HeadlessJdtConfig.ensureInitialized();
        ConvertToRecordRefactoring refactoring = new ConvertToRecordRefactoring(unit, name.getOffset(), name.getLength());
        return refactoring;
    }
}
