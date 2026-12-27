package org.jawata.mcp.java.lsp;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.JavaModelException;
import org.jawata.core.BufferStore;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.java.JavaCompletions;
import org.jawata.mcp.java.JavaRanges;
import org.jawata.mcp.lsp.LanguageAnswers;
import org.jawata.mcp.lsp.LspRequests;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.protocol.JsonRpcMessage;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What Java answers to a language-server conversation (Sprint 35a, M5): the engine's JDT model, the editor's open buffers in its
 * {@link BufferStore}, and every {@code Lsp*} feature class. The conversation itself, which owns the protocol, is
 * {@link org.jawata.mcp.lsp.LanguageServerConversation}.
 */
final class JavaLanguageAnswers implements LanguageAnswers {

    private static final int SEVERITY_ERROR = 1;
    private static final int SEVERITY_WARNING = 2;

    /** How often a running test session is looked at for the progress the editor is told of. */
    private static final long TEST_POLL_MILLIS = 500;

    private final Supplier<IJdtService> service;
    private final ToolCalls tools;
    private final CallerIdentity caller;

    JavaLanguageAnswers(Supplier<IJdtService> service, ToolCalls tools, CallerIdentity caller) {
        this.service = service;
        this.tools = tools;
        this.caller = caller;
    }

    @Override
    public boolean holds(String uri) {
        return savedUnit(uri) != null;
    }

    @Override
    public void open(String uri, String text) throws JavaModelException {
        buffers().open(savedUnit(uri), text);
    }

    @Override
    public boolean change(String uri, JsonNode contentChanges) throws JavaModelException {
        ICompilationUnit saved = savedUnit(uri);
        if (saved != null && buffers().view(saved).isPresent()) {
            String text = buffers().view(saved).get().getSource();
            buffers().change(saved, DocumentChanges.apply(text, DocumentChanges.parse(contentChanges)));
            return true;
        }
        return false;
    }

    @Override
    public boolean close(String uri) {
        ICompilationUnit saved = savedUnit(uri);
        return saved != null && buffers().close(saved);
    }

    @Override
    public Optional<String> textOf(String uri) throws JavaModelException {
        ICompilationUnit saved = savedUnit(uri);
        if (saved == null || buffers().view(saved).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(buffers().view(saved).get().getSource());
    }

    @Override
    public List<Map<String, Object>> diagnostics(String text, List<Map<String, Object>> rows) {
        JavaRanges.Lines lines = JavaRanges.linesOf(text);
        List<Map<String, Object>> diagnostics = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            diagnostics.add(diagnosticOf(row, lines));
        }
        return diagnostics;
    }

    /** Whether a project the engine holds contains {@code folder}, or lies inside it. */
    @Override
    public boolean holdsFolder(Path folder) {
        IJdtService engine = service.get();
        if (engine == null) {
            return false;
        }
        Path wanted = folder.toAbsolutePath().normalize();
        for (LoadedProject project : engine.allProjects()) {
            Path root = project.projectRoot().toAbsolutePath().normalize();
            if (wanted.startsWith(root) || root.startsWith(wanted)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public List<String> watchedGlobs() {
        return List.of("**/*.java", "**/pom.xml", "**/build.gradle*", "**/.classpath");
    }

    @Override
    public List<Map<String, Object>> renameFileFilters() {
        return List.of(
            Map.of("pattern", Map.of("glob", "**/*.java")),
            Map.of("pattern", Map.of("glob", "**", "matches", "folder")));
    }

    // ---- requests -----------------------------------------------------------------------------------------------------------------------

    /** The requests Java answers, each with the capability that tells the editor it may ask. */
    @Override
    public void register(LspRequests requests, Consumer<JsonRpcMessage> out, Predicate<String> editorHasOpen) {
        requests.register("textDocument/completion", "completionProvider", Map.of("triggerCharacters", List.of(".")), this::complete);
        LspNavigation navigation = new LspNavigation(tools, caller, service);
        requests.register("textDocument/hover", "hoverProvider", true, navigation::hover);
        requests.register("textDocument/definition", "definitionProvider", true, navigation::definition);
        requests.register("textDocument/declaration", "declarationProvider", true, navigation::definition);
        requests.register("textDocument/references", "referencesProvider", true, navigation::references);
        requests.register("textDocument/implementation", "implementationProvider", true, navigation::implementations);
        requests.register("textDocument/documentHighlight", "documentHighlightProvider", true, navigation::documentHighlight);
        requests.register("textDocument/documentSymbol", "documentSymbolProvider", true, navigation::documentSymbol);
        requests.register("workspace/symbol", "workspaceSymbolProvider", true, navigation::workspaceSymbol);
        requests.register("textDocument/signatureHelp", "signatureHelpProvider",
            Map.of("triggerCharacters", List.of("(", ",")), navigation::signatureHelp);
        requests.register("textDocument/typeDefinition", "typeDefinitionProvider", true, navigation::typeDefinition);
        requests.register("textDocument/prepareCallHierarchy", "callHierarchyProvider", true, navigation::prepareCallHierarchy);
        requests.register("callHierarchy/incomingCalls", null, null, navigation::incomingCalls);
        requests.register("callHierarchy/outgoingCalls", null, null, navigation::outgoingCalls);
        requests.register("textDocument/prepareTypeHierarchy", "typeHierarchyProvider", true, navigation::prepareTypeHierarchy);
        requests.register("typeHierarchy/supertypes", null, null, navigation::supertypes);
        requests.register("typeHierarchy/subtypes", null, null, navigation::subtypes);
        requests.register("java/classFileContents", null, null, navigation::classFileContents);
        requests.register("jawata/javaProjects", null, null, new LspProjects(service)::projects);
        LspTests tests = new LspTests(tools, caller, service, out, TEST_POLL_MILLIS);
        requests.register("jawata/tests/list", null, null, tests::list);
        requests.register("jawata/tests/run", null, null, tests::run);
        requests.register("jawata/profile", null, null, new LspProfile(tools, caller, service)::profile);
        LspEdits lspEdits = new LspEdits(this::viewOf, uri -> hasUnsavedText(uri, editorHasOpen));
        MovedFileEdits movedFileEdits = new MovedFileEdits(lspEdits);
        LspRename rename = new LspRename(tools, caller, lspEdits, movedFileEdits);
        requests.register("textDocument/prepareRename", "renameProvider", Map.of("prepareProvider", true), rename::prepareRename);
        requests.register("textDocument/rename", "renameProvider", Map.of("prepareProvider", true), rename::rename);
        LspCodeActions codeActions = new LspCodeActions(tools, caller, lspEdits);
        List<String> actionKinds = new ArrayList<>(List.of("quickfix", "source.organizeImports"));
        actionKinds.addAll(RefactoringCatalogue.kinds());
        requests.register("textDocument/codeAction", "codeActionProvider", Map.of("codeActionKinds", actionKinds), codeActions::codeAction);
        requests.register("jawata/refactor/stage", null, null, codeActions.refactorings()::stage);
        LspFileOperations fileOperations = new LspFileOperations(tools, caller, lspEdits, movedFileEdits);
        LspEditorCommands editorCommands = new LspEditorCommands(fileOperations, service);
        List<String> commands = new ArrayList<>(navigation.commands());
        commands.add(LspRefactorings.COMMAND);
        commands.addAll(editorCommands.names());
        requests.register("workspace/executeCommand", "executeCommandProvider", Map.of("commands", commands),
            params -> executeCommand(params, navigation, codeActions.refactorings(), editorCommands));
        requests.register("workspace/willRenameFiles", null, null, fileOperations::willRenameFiles); // announced under workspace.fileOperations, which the conversation's initializeResult owns
        LspFormatting formatting = new LspFormatting(lspEdits);
        requests.register("textDocument/onTypeFormatting", "documentOnTypeFormattingProvider",
            Map.of("firstTriggerCharacter", "}", "moreTriggerCharacter", List.of(";", "\n")), formatting::onTypeFormatting);
        requests.register("textDocument/formatting", "documentFormattingProvider", true, formatting::formatting);
        requests.register("textDocument/rangeFormatting", "documentRangeFormattingProvider", true, formatting::rangeFormatting);
        LspStructure structure = new LspStructure(this::viewOf);
        requests.register("textDocument/foldingRange", "foldingRangeProvider", true, structure::foldingRange);
        requests.register("textDocument/selectionRange", "selectionRangeProvider", true, structure::selectionRange);
        LspColour colour = new LspColour(this::viewOf);
        requests.register("textDocument/semanticTokens/full", "semanticTokensProvider",
            Map.of("legend", LspColour.legend(), "full", true, "range", true), colour::full);
        requests.register("textDocument/semanticTokens/range", null, null, colour::range);
        LspHints hints = new LspHints(tools, caller, this::viewOf);
        requests.register("textDocument/inlayHint", "inlayHintProvider", true, hints::inlayHint);
        requests.register("textDocument/codeLens", "codeLensProvider", Map.of("resolveProvider", true), hints::codeLens);
        requests.register("codeLens/resolve", null, null, hints::resolveLens);
    }

    /**
     * Runs a listed command: the refactor command goes to the staging of the catalogue, an editor command (28l S10c) to the editor
     * commands, every other listed command to the navigation's tools.
     */
    private static Object executeCommand(JsonNode params, LspNavigation navigation, LspRefactorings refactorings, LspEditorCommands editors)
            throws Exception {
        if (LspRefactorings.COMMAND.equals(params.path("command").asText())) {
            return refactorings.stage(params.path("arguments").path(0));
        }
        if (editors.serves(params.path("command").asText())) {
            return editors.run(params.path("command").asText(), params.path("arguments").path(0));
        }
        return navigation.executeCommand(params);
    }

    /** The editor's Java runtimes and the JDT annotation-processing option are taken from the editor's settings (28l S10c). */
    @Override
    public void configurationChanged(JsonNode settings) {
        org.jawata.mcp.runtime.EditorRuntimes.apply(settings);
        org.jawata.mcp.tools.shared.HeadlessJdtConfig.reapplyAnnotationProcessing();
    }

    /** Whether the editor has this file open with text that is not saved. */
    private boolean hasUnsavedText(String uri, Predicate<String> editorHasOpen) {
        ICompilationUnit saved = savedUnit(uri);
        if (saved == null || !editorHasOpen.test(uri)) {
            return false;
        }
        try {
            return buffers().isDirty(saved);
        } catch (JavaModelException e) {
            throw new IllegalStateException("whether " + uri + " has unsaved text could not be read: " + e.getMessage(), e);
        }
    }

    /** What could be typed at the position: JDT code assist on the editor's text, unsaved or not. */
    private Object complete(JsonNode params) throws JavaModelException {
        ICompilationUnit unit = viewOf(params.path("textDocument").path("uri").asText());
        List<Map<String, Object>> items = unit == null ? List.of()
            : JavaCompletions.at(unit, params.path("position").path("line").asInt(), params.path("position").path("character").asInt());
        return Map.of("isIncomplete", false, "items", items);
    }

    /** The unit a request reads: the open buffer's working copy when the editor has the file open, else the saved unit; null for a file the model does not hold. */
    private ICompilationUnit viewOf(String uri) {
        ICompilationUnit saved = savedUnit(uri);
        return saved == null ? null : buffers().view(saved).orElse(saved);
    }

    private BufferStore buffers() {
        return service.get().buffers().orElseThrow(() -> new IllegalStateException("this engine holds no editor buffers"));
    }

    /**
     * The saved unit of the file an editor's URI names, or null when no loaded project holds it. The model hands out the open buffer's
     * working copy for a file that is open; the store is keyed by the saved unit, so the primary unit is asked for.
     */
    private ICompilationUnit savedUnit(String uri) {
        IJdtService engine = service.get();
        ICompilationUnit unit = engine == null ? null : engine.getCompilationUnit(Path.of(URI.create(uri)));
        return unit == null ? null : unit.getPrimary();
    }

    private static Map<String, Object> diagnosticOf(Map<String, Object> row, JavaRanges.Lines lines) {
        int line = ((Number) row.get("line")).intValue();
        JavaRanges.Range range;
        if (row.get("startOffset") instanceof Number start && row.get("endOffset") instanceof Number end) {
            range = lines.span(start.intValue(), Math.max(1, end.intValue() - start.intValue() + 1)); // the engine's end offset is the last character
        } else {
            range = new JavaRanges.Range(line, 0, line, 0);
        }
        Map<String, Object> diagnostic = new LinkedHashMap<>();
        diagnostic.put("range", range.toProtocol());
        diagnostic.put("severity", "error".equals(row.get("severity")) ? SEVERITY_ERROR : SEVERITY_WARNING);
        diagnostic.put("source", "jawata");
        diagnostic.put("message", String.valueOf(row.get("message")));
        if (row.get("problemId") != null) {
            diagnostic.put("code", row.get("problemId"));
        }
        return diagnostic;
    }
}
