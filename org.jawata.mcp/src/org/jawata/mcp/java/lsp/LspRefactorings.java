package org.jawata.mcp.java.lsp;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IPackageDeclaration;
import org.eclipse.jdt.core.ISourceRange;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.java.JavaRanges;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The refactorings of the {@link RefactoringCatalogue} as the editor meets them (Sprint 28i, Stage 25, step A5): {@link #offered} adds, at the
 * cursor, each one that applies, and {@link #stage} stages one that needed the person's answers first. Each is staged with {@code auto_apply=false}
 * and answered as a workspace edit, as rename is, so the change is the editor's to apply and to undo.
 */
final class LspRefactorings {

    /** The command an editor runs for a refactoring that needs the person's answers first; its argument says what to ask and what to send back. */
    static final String COMMAND = "jawata.refactor";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ToolCalls tools;
    private final CallerIdentity caller;
    private final LspEdits lspEdits;
    private final MovedFileEdits moved;

    LspRefactorings(ToolCalls tools, CallerIdentity caller, LspEdits lspEdits) {
        this.tools = tools;
        this.caller = caller;
        this.lspEdits = lspEdits;
        this.moved = new MovedFileEdits(lspEdits);
    }

    /**
     * Adds to {@code actions} the refactorings that apply at the cursor, each as the command {@link #COMMAND} carrying its id, the document, the range
     * and what to ask. Nothing is staged here: the refactoring is staged by {@link #stage} when the person picks it, so a request costs one look at the
     * element and no staging call.
     *
     * @param position the cursor, or the start of the selection
     * @param end      the end of the selection, equal to {@code position} when nothing is selected; with a selection the entries marked
     *                 {@link RefactoringCatalogue#SELECTION} are offered for it as well
     * @param asked    whether the editor asked for a code action kind
     */
    void offered(String uri, String filePath, JsonNode position, JsonNode end, Predicate<String> asked, List<Object> actions) throws ToolNotFoundException {
        int line = position.path("line").asInt();
        int column = position.path("character").asInt();
        boolean selection = !position.equals(end);
        Set<String> element = elementAt(filePath, line, column);
        if (element == null && !selection) {
            return; // the engine does not say what is here, and staging every refactoring to find out would cost one call each on every cursor move
        }
        for (RefactoringCatalogue.Entry entry : RefactoringCatalogue.entries()) {
            boolean applies = element != null && !Collections.disjoint(entry.appliesTo(), element) || selection && entry.appliesTo().contains(RefactoringCatalogue.SELECTION);
            if (!asked.test(entry.kind()) || !applies) {
                continue;
            }
            actions.add(Map.of("title", entry.title(), "kind", entry.kind(),
                "command", Map.of("title", entry.title(), "command", COMMAND,
                    "arguments", List.of(askingFor(entry, uri, line, column, end.path("line").asInt(), end.path("character").asInt())))));
        }
    }

    /**
     * Stages the refactoring the person picked, with the answers they gave, and answers the workspace edit that makes it. A refactoring the place does not
     * offer is refused with a sentence, after one look at the element.
     *
     * @param params {@code id}, the document {@code uri}, the cursor {@code line} and {@code column}, the end of a selection as {@code endLine} and
     *               {@code endColumn} (absent: the cursor), and {@code inputs}, a map from each asked name to its answer
     */
    Object stage(JsonNode params) throws ToolNotFoundException {
        String id = params.path("id").asText();
        RefactoringCatalogue.Entry entry = RefactoringCatalogue.byId(id)
            .orElseThrow(() -> new IllegalArgumentException("no refactoring is offered under the id '" + id + "'"));
        String uri = params.path("uri").asText();
        Path file = Path.of(URI.create(uri));
        lspEdits.refuseIfUnsaved(uri, file, entry.title());
        JsonNode inputs = params.path("inputs");
        for (RefactoringCatalogue.Input input : entry.inputs()) {
            if (!inputs.path(input.name()).isTextual() || inputs.path(input.name()).asText().isBlank()) {
                throw new IllegalArgumentException(entry.title() + " needs an answer to: " + input.prompt());
            }
        }
        int line = params.path("line").asInt();
        int column = params.path("column").asInt();
        int endLine = params.path("endLine").asInt(line);
        int endColumn = params.path("endColumn").asInt(column);
        boolean selection = endLine != line || endColumn != column;
        if (!(selection && entry.appliesTo().contains(RefactoringCatalogue.SELECTION))) {
            Set<String> element = elementAt(file.toString(), line, column);
            if (element == null || Collections.disjoint(entry.appliesTo(), element)) {
                throw new IllegalArgumentException(entry.title() + " is not offered at this place");
            }
        }
        ObjectNode arguments = argumentsOf(entry, file.toString(), line, column, inputs);
        if (entry.appliesTo().contains(RefactoringCatalogue.SELECTION)) {
            arguments.put("startLine", line).put("startColumn", column).put("endLine", endLine).put("endColumn", endColumn);
        }
        ToolResponse staged = tools.callTool(entry.tool(), arguments, caller);
        if (!staged.isSuccess()) {
            throw new IllegalStateException(entry.title() + " was refused: " + (staged.getError() == null ? "no reason given" : staged.getError().getMessage()));
        }
        Map<String, List<Object>> changes = new LinkedHashMap<>();
        lspEdits.addStaged(staged, changes, entry.title());
        if (entry.tool().equals("move")) {
            return withTheFileMove(uri, file, inputs.path("targetPackage").asText(), changes);
        }
        return Map.of("changes", changes);
    }

    /**
     * The workspace edit of a class moved to another package: the staged edits of the references, the edits to the moved file itself that the
     * engine's move leaves to the file operation (its package line and the imports of its old neighbours), and the move of the file into the
     * target package's folder under the same source root, as a rename entry after the text edits.
     */
    private Object withTheFileMove(String uri, Path file, String target, Map<String, List<Object>> changes) {
        ICompilationUnit unit = lspEdits.unit(uri);
        if (unit == null) {
            throw new IllegalStateException("The model holds no unit for " + file.getFileName() + ", so the class cannot be moved.");
        }
        Path root = file.getParent();
        try {
            IPackageDeclaration[] declared = unit.getPackageDeclarations();
            for (int part = declared.length == 0 ? 0 : declared[0].getElementName().split("\\.").length; part > 0; part--) {
                root = root.getParent();
            }
        } catch (JavaModelException e) {
            throw new IllegalStateException("The package of " + file.getFileName() + " could not be read: " + e.getMessage(), e);
        }
        Path to = root;
        for (String part : target.split("\\.")) {
            to = to.resolve(part);
        }
        to = to.resolve(file.getFileName());
        moved.packageLine(unit, file, target, changes);
        moved.neighbourImports(unit, file, changes);
        List<Object> documents = new ArrayList<>();
        changes.forEach((changed, found) -> documents.add(Map.of("textDocument", Map.of("uri", changed), "edits", found)));
        documents.add(Map.of("kind", "rename", "oldUri", uri, "newUri", to.toUri().toString()));
        return Map.of("documentChanges", documents);
    }

    /**
     * Whether the cursor is on the name of the top-level type called {@code name} in the file: the engine answers the type for any place inside
     * its body, and a refactoring of the type itself is offered at its name only. False where the model holds no unit for the file.
     */
    private boolean onTheNameOf(String name, String filePath, int line, int column) {
        ICompilationUnit unit = lspEdits.unit(Path.of(filePath).toUri().toString());
        if (unit == null) {
            return false;
        }
        try {
            int offset = JavaRanges.linesOf(unit.getSource()).offsetOf(line, column);
            for (IType type : unit.getTypes()) {
                ISourceRange at = type.getNameRange();
                if (type.getElementName().equals(name) && offset >= at.getOffset() && offset <= at.getOffset() + at.getLength()) {
                    return true;
                }
            }
            return false;
        } catch (JavaModelException e) {
            throw new IllegalStateException("The name of the type at the cursor could not be read: " + e.getMessage(), e);
        }
    }

    private static Map<String, Object> askingFor(RefactoringCatalogue.Entry entry, String uri, int line, int column, int endLine, int endColumn) {
        List<Map<String, Object>> questions = new ArrayList<>();
        for (RefactoringCatalogue.Input input : entry.inputs()) {
            questions.add(Map.of("name", input.name(), "prompt", input.prompt(), "choices", input.choices()));
        }
        return Map.of("id", entry.id(), "uri", uri, "line", line, "column", column, "endLine", endLine, "endColumn", endColumn, "inputs", questions);
    }

    private static ObjectNode argumentsOf(RefactoringCatalogue.Entry entry, String filePath, int line, int column, JsonNode inputs) {
        ObjectNode arguments = JSON.createObjectNode();
        entry.fixed().forEach((name, value) -> arguments.set(name, JSON.valueToTree(value)));
        arguments.put("filePath", filePath).put("line", line).put("column", column).put("auto_apply", false).put("edits", true);
        for (RefactoringCatalogue.Input input : entry.inputs()) {
            arguments.put(input.name(), inputs.path(input.name()).asText());
        }
        return arguments;
    }

    /**
     * What kind of code element the cursor is on, from the engine's own answer: {@code method}, {@code type}, {@code field} or {@code variable};
     * null when the engine does not say, which offers nothing.
     */
    private Set<String> elementAt(String filePath, int line, int column) throws ToolNotFoundException {
        ToolResponse answer = tools.callTool("get_at_position",
            JSON.createObjectNode().put("kind", "symbol").put("filePath", filePath).put("line", line).put("column", column), caller);
        if (!answer.isSuccess()) {
            return null;
        }
        JsonNode data = JSON.valueToTree(answer.getData());
        return switch (data.path("kind").asText("")) {
            case "Method" -> Set.of("method");
            case "Type" -> !data.hasNonNull("declaringType") && onTheNameOf(data.path("name").asText(), filePath, line, column)
                ? Set.of("type", RefactoringCatalogue.TOP_LEVEL) : Set.of("type");
            case "Field" -> Set.of("field");
            case "LocalVariable" -> Set.of("variable");
            default -> null;
        };
    }
}
