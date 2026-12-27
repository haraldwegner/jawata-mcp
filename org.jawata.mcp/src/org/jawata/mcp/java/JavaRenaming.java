package org.jawata.mcp.java;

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
import org.jawata.mcp.change.RefactoringEngine;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.refactoring.JdtRefactoringEngine;
import org.jawata.mcp.tools.shared.MapperXmlRename;
import org.jawata.spi.lang.RenameRefused;
import org.jawata.spi.lang.Renaming;
import org.jawata.spi.lang.SymbolAddress;

/** Java's rename preparation: JDT's rename processors behind the language-neutral Renaming seam. */
public final class JavaRenaming implements Renaming {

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

    private final Supplier<IJdtService> model;
    private final RefactoringEngine engine = new JdtRefactoringEngine();

    public JavaRenaming(Supplier<IJdtService> model) {
        this.model = model;
    }

    /** Whether the name is a legal Java identifier that is not a reserved word. */
    public static boolean isValidJavaIdentifier(String name) {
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

    /** Prepares a rename of the element at a file position: its change and report extras, or a refusal. */
    public Outcome prepare(IJdtService service, Path file, int line, int column, String newName) {
        try {
            IJavaElement element = service.getElementAtPosition(file, line, column);
            if (element == null) {
                return refused(ToolResponse.symbolNotFound("No symbol at position"));
            }

            // A caret on a constructor means "rename the class": JDT renames a type's
            // constructors as part of the type rename, so redirect to the declaring type.
            if (element instanceof IMethod method && method.isConstructor()) {
                IType declaring = method.getDeclaringType();
                if (declaring != null) {
                    element = declaring;
                }
            }

            String oldName = element.getElementName();
            String symbolKind = elementKind(element);

            if (oldName.equals(newName)) {
                return refused(ToolResponse.invalidParameter("newName", "Same as current name"));
            }

            JavaRenameProcessor processor = renameProcessorFor(element);
            if (processor == null) {
                return refused(ToolResponse.invalidParameter("position",
                    "Cannot rename a " + element.getClass().getSimpleName() + " at this position"));
            }
            processor.setNewElementName(newName);
            enableReferenceUpdates(processor);

            RenameRefactoring refactoring = new RenameRefactoring(processor);
            CheckedChange checked = engine.propose(refactoring,
                "rename " + oldName + " -> " + newName);
            if (checked.isRefused()) {
                return refused(ToolResponse.error(
                    "RENAME_REFUSED",
                    "rename_symbol refused '" + oldName + "' -> '" + newName + "': "
                        + checked.messages(),
                    "JDT's rename engine rejected this rename — a name collision, an "
                        + "unresolvable reference, or an unsupported target. Adjust the new "
                        + "name or the target and retry. No files were modified."));
            }

            Change change = checked.change();

            MapperXmlRename.Outcome mapperXml = element instanceof IMethod renamedMethod
                ? MapperXmlRename.of(service, renamedMethod, newName)
                : MapperXmlRename.Outcome.none();
            if (!mapperXml.refusals().isEmpty()) {
                change.dispose();
                return refused(ToolResponse.error(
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
            extras.put("filesAffected", ChangeEngine.affectedFilePaths(change,
                org.jawata.mcp.java.JavaChange.contextFor(service)).size());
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

            // The file rename JDT performs for a primary type is already part of the change; this only names it.
            if (element instanceof IType type
                    && type.getCompilationUnit() != null
                    && (oldName + ".java").equals(type.getCompilationUnit().getElementName())) {
                extras.put("fileRenamed", oldName + ".java -> " + newName + ".java");
                org.eclipse.core.resources.IResource unitFile = type.getCompilationUnit().getResource();
                if (unitFile != null && unitFile.getLocation() != null) {
                    Path from = unitFile.getLocation().toFile().toPath();
                    extras.put("fileRenames", List.of(Map.of(
                        "from", from.toString(),
                        "to", from.resolveSibling(newName + ".java").toString())));
                }
            }

            String summary = "rename " + symbolKind + " '" + oldName + "' -> '" + newName + "'";
            return new Outcome(change, summary, extras, anchorOf(element), null);
        } catch (JavaModelException e) {
            throw new IllegalStateException("JDT could not read the element for the rename", e);
        }
    }

    private static Outcome refused(ToolResponse refusal) {
        return new Outcome(null, null, null, null, refusal);
    }

    @Override
    public Prepared rename(SymbolAddress at, String newName) {
        if (at instanceof SymbolAddress.Named) {
            throw new RenameRefused("Java renaming is asked by a file position (filePath, line, column), not by a name");
        }
        IJdtService service = model.get();
        if (service == null) {
            throw new RenameRefused("No Java project is loaded, so there is no symbol to rename");
        }
        SymbolAddress.At position = (SymbolAddress.At) at;
        Outcome outcome = prepare(service, Path.of(position.filePath()), position.line(), position.column(), newName);
        if (outcome.refusal() != null) {
            throw new RenameRefused(outcome.refusal().getError().getMessage());
        }
        List<Path> files = ChangeEngine.affectedFilePaths(outcome.change(),
            org.jawata.mcp.java.JavaChange.contextFor(service)).stream().map(Path::of).toList();
        return new Prepared(outcome.change(), files, outcome.summary());
    }

    /** The result of preparing a rename: the change and its reports, or a refusal (non-null exactly when refused). */
    public record Outcome(Change change, String summary, Map<String, Object> extras, String fromAnchor,
                          ToolResponse refusal) {
    }

    /** Maps a resolved Java element to the JDT rename processor for its kind. */
    private static JavaRenameProcessor renameProcessorFor(IJavaElement element) throws JavaModelException {
        if (element instanceof IType type) {
            return new RenameTypeProcessor(type);
        }
        if (element instanceof IField field) {
            return field.isEnumConstant()
                ? new RenameEnumConstProcessor(field)
                : new RenameFieldProcessor(field);
        }
        if (element instanceof IMethod method) {
            // Virtual (rippling) vs non-virtual: JDT's own selection logic.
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

    /** Turn reference updating on for every processor kind that exposes it. */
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

    /** Counts the leaf text edits across a change tree. */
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
            return 1;
        }
        int total = 0;
        for (TextEdit child : edit.getChildren()) {
            total += countLeafEdits(child);
        }
        return total;
    }

    private static String elementKind(IJavaElement element) {
        if (element instanceof IType type) {
            try {
                if (type.isInterface()) return "Interface";
                if (type.isEnum()) return "Enum";
                if (type.isAnnotation()) return "Annotation";
            } catch (JavaModelException e) {
                // fall through to Class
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

    /** The element's anchor in the store's own spelling, or null when nothing can be anchored there. */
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
}
