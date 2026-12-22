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
     * The one verdict of a call, asked for once and held: its refusal comes before the call's ticket and its stamp after the tool ran. Empty
     * for a tool with no language or one that needs no project, which is never asked about. A verdict that cannot be computed is not
     * skipped: it is the undecided verdict, which refuses the call and says so.
     */
    Optional<Held> judge(Tool tool, JsonNode arguments) {
        if (tool.routedThroughProviders() && tool.languages().isEmpty()) {
            return Optional.of(new Held(Applicability.noAnsweringLanguage(tool.getName()), Map.of()));
        }
        if (tool.languages().isEmpty() || !tool.requiresProject()) {
            return Optional.empty();
        }
        try {
            BoundLanguages snapshot = languages.get();
            return Optional.of(new Held(verdictOf(snapshot, tool, arguments), buildFilesByLanguage(snapshot)));
        } catch (RuntimeException e) {
            log.error("The applicability of {} could not be judged; the call is refused", tool.getName(), e);
            return Optional.of(new Held(Applicability.undecided(tool.getName(), e), Map.of()));
        }
    }

    /** The verdict of one call, with the build-file names its refusal needs. */
    record Held(Applicability verdict, Map<String, Set<String>> buildFiles) {

        /** The answer that refuses the call of the tool, or empty when the tool runs. */
        Optional<ToolResponse> refusal(Tool tool) {
            return switch (verdict.kind()) {
                case LOADING -> Optional.of(ToolResponse.projectLoading());
                case FAILED -> Optional.of(ToolResponse.projectLoadFailed(EngineState.current().loadingError()));
                case NOT_APPLICABLE, UNDECIDED -> verdict.refusal(tool.getName(), buildFiles);
                case APPLIES -> Optional.empty();
            };
        }

        /** What the call searched, by language, for the answer's meta: narrowed to the call's projectKey when it names one. */
        Map<String, Object> searched(JsonNode arguments) {
            String key = arguments != null && arguments.hasNonNull("projectKey") ? arguments.get("projectKey").asText() : "";
            return verdict.searched(key);
        }
    }

    /** The one verdict of a call, for the refusal and for the stamp alike: the same places rule and the same loading state. */
    private static Applicability verdictOf(BoundLanguages snapshot, Tool tool, JsonNode arguments) {
        // a request naming a symbol without a position is about the symbol, not its file: no place is judged for it
        List<java.nio.file.Path> places = org.jawata.mcp.tools.shared.UnresolvedFile.namesASymbolWithoutAPosition(arguments)
            ? List.of() : org.jawata.mcp.access.CallPlaces.absolute(arguments);
        return snapshot.verdictFor(tool.languages(), places, EngineState.current().loading());
    }

    private static Map<String, Set<String>> buildFilesByLanguage(BoundLanguages snapshot) {
        Map<String, Set<String>> byLanguage = new LinkedHashMap<>();
        for (BoundLanguages.Bound bound : snapshot.bounds()) {
            byLanguage.computeIfAbsent(bound.language(), language -> new TreeSet<>()).addAll(bound.buildFiles());
        }
        return byLanguage;
    }
}
