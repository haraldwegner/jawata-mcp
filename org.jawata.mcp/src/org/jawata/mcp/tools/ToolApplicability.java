package org.jawata.mcp.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

import org.jawata.mcp.engine.Applicability;
import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.EngineState;
import org.jawata.mcp.models.ToolResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Whether a tool applies to the workspace it is called in: asks the bound languages for the verdict at each call and turns a refusal
 * into the tool's answer. A tool with no language, or one that needs no project, is never asked about.
 */
final class ToolApplicability {

    private static final Logger log = LoggerFactory.getLogger(ToolApplicability.class);

    private final Supplier<BoundLanguages> languages;

    ToolApplicability(Supplier<BoundLanguages> languages) {
        this.languages = languages;
    }

    /**
     * The answer that refuses the call of the tool, or empty when the tool runs. A failure to read the bound languages or to judge them
     * is logged and the call goes on: the tool's own gate still answers.
     */
    Optional<ToolResponse> refusalFor(Tool tool, JsonNode arguments) {
        if (tool.languages().isEmpty() || !tool.requiresProject()) {
            return Optional.empty();
        }
        try {
            BoundLanguages snapshot = languages.get();
            Applicability verdict = verdictOf(snapshot, tool, arguments);
            return switch (verdict.kind()) {
                case LOADING -> Optional.of(ToolResponse.projectLoading());
                case FAILED -> Optional.of(ToolResponse.projectLoadFailed(EngineState.current().loadingError()));
                case NOT_APPLICABLE -> verdict.refusal(tool.getName(), buildFilesByLanguage(snapshot));
                case APPLIES -> Optional.empty();
            };
        } catch (RuntimeException e) {
            log.error("The applicability of {} could not be judged; the call goes on to the tool's own gate", tool.getName(), e);
            return Optional.empty();
        }
    }

    /** What the call searched, by language, for the answer's meta; empty where nothing was searched. */
    Map<String, Object> searchedFor(Tool tool, JsonNode arguments) {
        if (tool.languages().isEmpty() || !tool.requiresProject()) {
            return Map.of();
        }
        try {
            Applicability verdict = verdictOf(languages.get(), tool, arguments);
            if (verdict.kind() != Applicability.Kind.APPLIES) {
                return Map.of();
            }
            Map<String, Object> searched = verdict.searched();
            String key = arguments != null && arguments.hasNonNull("projectKey") ? arguments.get("projectKey").asText() : "";
            if (key.isBlank()) {
                return searched;
            }
            Map<String, Object> narrowed = new LinkedHashMap<>();
            searched.keySet().forEach(language -> narrowed.put(language, Map.of("projects", List.of(key))));
            return narrowed;
        } catch (RuntimeException e) {
            log.error("What {} searched could not be told; the answer goes out without it", tool.getName(), e);
            return Map.of();
        }
    }

    /** The one verdict of a call, for the refusal and for the stamp alike: the same places rule and the same loading state. */
    private static Applicability verdictOf(BoundLanguages snapshot, Tool tool, JsonNode arguments) {
        // a request naming a symbol without a position is about the symbol, not its file: no place is judged for it
        List<java.nio.file.Path> places = org.jawata.mcp.tools.shared.UnresolvedFile.namesASymbolWithoutAPosition(arguments)
            ? List.of() : org.jawata.mcp.access.CallPlaces.absolute(arguments);
        return snapshot.verdictFor(tool.languages(), true, places, EngineState.current().loading());
    }

    private static Map<String, Set<String>> buildFilesByLanguage(BoundLanguages snapshot) {
        Map<String, Set<String>> byLanguage = new LinkedHashMap<>();
        for (BoundLanguages.Bound bound : snapshot.bounds()) {
            byLanguage.computeIfAbsent(bound.language(), language -> new TreeSet<>()).addAll(bound.buildFiles());
        }
        return byLanguage;
    }
}
