package org.jawata.mcp.tools;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.GatedApply;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.Renaming;
import org.jawata.spi.lang.RenameRefused;
import org.jawata.spi.lang.SymbolAddress;

/**
 * The one rename_symbol the engine publishes. A place owned by the language that produced the wrapped tool goes to that tool, its
 * arguments and answer unchanged; a place owned by another language that offers a renaming takes the gated path: the owner's
 * renaming prepares the change, and the engine's gate applies it as a trial and takes it back when it breaks the compile. With no
 * wrapped tool a call with no filePath is refused. It names no Java type.
 */
public final class RenameSymbolRouter implements Tool {

    private static final String DESCRIPTION = """
        Rename a variable, method, field or type and all its references (a type's file too). Position
        (ZERO-BASED) or symbol, plus newName. Undoable; refuses conflicts.
        """;

    /** The wrapped tool of the language that produced it, or null when no language published one. */
    private final Tool wrapped;
    private final String wrappedLanguage;
    private final RenameRouting renames;
    private final RefactoringChangeCache cache;

    /**
     * Keeps the wrapped language's rename_symbol tool, the owner's renaming routing and the staged change cache, and takes the wrapped tool's language as its own.
     *
     * @param wrapped the language's own rename_symbol tool, or null when none exists
     * @param renames the owner's renaming route, change context and renaming languages
     * @param cache the staged changes and undo handles the rename stages through
     */
    public RenameSymbolRouter(Tool wrapped, RenameRouting renames, RefactoringChangeCache cache) {
        this.wrapped = wrapped;
        this.wrappedLanguage = wrapped == null ? "" : wrapped.languages().stream().findFirst().orElse("");
        this.renames = renames;
        this.cache = cache;
    }

    @Override
    public String getName() {
        return "rename_symbol";
    }

    @Override
    public String getDescription() {
        return wrapped != null ? wrapped.getDescription() : DESCRIPTION;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        if (wrapped != null) {
            return wrapped.getInputSchema();
        }
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Map.of(
            "edits", Map.of("type", "boolean",
                "description", "With auto_apply false: return positioned edits per file for an editor; no changeId."),
            "filePath", Map.of("type", "string", "description", "Source file."),
            "line", Map.of("type", "integer", "description", "Zero-based line."),
            "column", Map.of("type", "integer", "description", "Zero-based column."),
            "newName", Map.of("type", "string", "description", "New name."),
            "symbol", Map.of("type", "string", "description", "type, method or field (locals: position only)"),
            "auto_apply", Map.of("type", "boolean", "description", "Apply the rename now (default); false stages it and answers a changeId for refactoring(action=apply)."),
            "projectKey", Map.of("type", "string", "description", "Project key.")));
        schema.put("required", List.of("newName"));
        return schema;
    }

    @Override
    public Set<String> languages() {
        if (wrapped == null) {
            return Set.of();
        }
        Map<String, Boolean> names = new LinkedHashMap<>();
        wrapped.languages().forEach(language -> names.put(language, true));
        if (renames != null) {
            renames.renamingLanguages().get().forEach(language -> names.put(language, true));
        }
        return Set.copyOf(names.keySet());
    }

    @Override
    public boolean isMechanical() {
        return wrapped != null && wrapped.isMechanical();
    }

    @Override
    public boolean isRevertible() {
        return wrapped != null && wrapped.isRevertible();
    }

    @Override
    public boolean changesCode() {
        return wrapped != null ? wrapped.changesCode() : Tool.super.changesCode();
    }

    @Override
    public boolean isStructural() {
        return wrapped != null ? wrapped.isStructural() : true;
    }

    @Override
    public boolean isGate() {
        return wrapped != null ? wrapped.isGate() : Tool.super.isGate();
    }

    @Override
    public boolean answersAboutJava() {
        return wrapped != null && wrapped.answersAboutJava();
    }

    @Override
    public boolean requiresProject() {
        return wrapped != null ? wrapped.requiresProject() : true;
    }

    @Override
    public boolean routedThroughProviders() {
        return wrapped != null ? wrapped.routedThroughProviders() : Tool.super.routedThroughProviders();
    }

    @Override
    public boolean stampsWhatItSearched(JsonNode arguments) {
        return wrapped != null ? wrapped.stampsWhatItSearched(arguments) : Tool.super.stampsWhatItSearched(arguments);
    }

    @Override
    public ToolResponse execute(JsonNode arguments) {
        String file = text(arguments, "filePath");
        if (file == null) {
            if (wrapped != null) {
                return wrapped.execute(arguments);
            }
            return ToolResponse.invalidParameter("filePath", "C++ is renamed by filePath, line and column, not by symbol");
        }
        Optional<ProviderPorts.RenameRoute> route = renames.route().apply(file);
        if (route.isEmpty()) {
            return ToolResponse.invalidParameter("filePath", "no bound language owns " + file);
        }
        if (wrapped != null && route.get().language().equals(wrappedLanguage)) {
            return wrapped.execute(arguments);
        }
        return gated(arguments, file, route.get().renaming());
    }

    /**
     * The gated path: the owner's renaming prepares the change and it is staged in the cache. With auto_apply false the answer
     * is its change id. Otherwise the staged entry is taken and applied through {@link StagedApply#perform}, which runs the
     * gate as a trial, takes the change back on a break and keeps the undo handle. This method maps the refusal, the
     * validation error and the success to its own answers.
     */
    private ToolResponse gated(JsonNode arguments, String file, Renaming renaming) {
        String newName = text(arguments, "newName");
        if (newName == null) {
            return ToolResponse.invalidParameter("newName", "a new name is required");
        }
        JsonNode autoApply = arguments.get("auto_apply");
        int line = arguments.path("line").asInt(0);
        int column = arguments.path("column").asInt(0);
        Path place = Path.of(file).toAbsolutePath().normalize();
        Renaming.Prepared prepared;
        try {
            prepared = renaming.rename(new SymbolAddress.At(place.toString(), line, column), newName);
        } catch (RenameRefused refused) {
            return ToolResponse.error("RENAME_REFUSED", refused.getMessage(), "choose another name");
        }
        List<String> files = prepared.files().stream().map(Path::toString).toList();
        ChangeContext context = renames.changes().apply(files);
        if (context == null) {
            return ToolResponse.error("RENAME_NO_OWNER", "the files of this rename are not owned by one language", "");
        }
        String summary = String.valueOf(prepared.summary());
        String changeId = cache.put(RefactoringChangeCache.Kind.STAGED, prepared.change(), summary, "", files,
            GatedApply.Mode.UNDO);
        if (autoApply != null && !autoApply.asBoolean(true)) {
            Map<String, Object> staged = new LinkedHashMap<>();
            staged.put("operation", "rename_symbol");
            staged.put("applied", false);
            staged.put("changeId", changeId);
            staged.put("summary", summary);
            staged.put("files", files);
            return ToolResponse.success(staged);
        }
        Optional<RefactoringChangeCache.Entry> entry = cache.take(changeId, RefactoringChangeCache.Kind.STAGED);
        if (entry.isEmpty()) {
            return ToolResponse.error("REFACTORING_FAILED", "the staged rename was not found", "");
        }
        StagedApply.Applied applied = StagedApply.perform(cache, entry.get(), context);
        GatedApply.Result result = applied.gated();
        if (result.refused()) {
            return ToolResponse.error("REFACTORING_BROKE_COMPILE", "rename_symbol " + result.failure(),
                "the files are unchanged", Map.of("introducedErrors", result.introduced(), "undone", result.undone()));
        }
        var outcome = result.outcome();
        if (outcome.validationError() != null) {
            return ToolResponse.error("REFACTORING_FAILED", "rename_symbol failed: " + outcome.validationError(),
                "No files were modified.");
        }
        String undoChangeId = applied.undoChangeId();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("operation", "rename_symbol");
        data.put("applied", true);
        data.put("summary", summary);
        data.put("files", files);
        data.put("filesModified", outcome.modifiedFilePaths());
        data.put("undoChangeId", undoChangeId);
        data.put("compileVerified", result.introduced().isEmpty());
        return ToolResponse.success(data);
    }

    private static String text(JsonNode arguments, String name) {
        JsonNode node = arguments.get(name);
        if (node == null || node.isNull() || node.asText().isBlank()) {
            return null;
        }
        return node.asText();
    }
}
