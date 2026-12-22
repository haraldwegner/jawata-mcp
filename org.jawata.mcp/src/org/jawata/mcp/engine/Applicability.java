package org.jawata.mcp.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.models.ToolResponse;

/**
 * The verdict of whether a tool applies to the workspace it is called in: it applies, the answer is still loading or has failed, or it
 * is refused because no language the tool answers about holds a project there. Immutable; built by {@link BoundLanguages#verdictFor}.
 */
public final class Applicability {

    /** What the verdict says about the tool's call. */
    public enum Kind {
        APPLIES,
        LOADING,
        FAILED,
        NOT_APPLICABLE,
        /** The verdict could not be computed; the call is refused and the refusal says so. */
        UNDECIDED
    }

    /** Why a language does not apply; each constant carries the string the refusal publishes, which the studio also reads. */
    public enum Reason {
        NO_PROJECT_OF_LANGUAGE,
        OUTSIDE_EVERY_PROJECT_OF_LANGUAGE,
        NO_ANSWERING_LANGUAGE;

        public String published() {
            return name();
        }
    }

    private final Kind kind;
    private final List<String> toolLanguages;
    private final List<String> languagesServed;
    private final List<String> languagesHere;
    private final Reason reason;
    private final String place;
    private final Map<String, Map<String, Object>> perLanguage;
    private final Map<String, List<String>> projectsSearched;
    private final String undecidedMessage;

    /** The verdict of a routed tool that no bound provider answers: its refusal says nothing is bound that it could run on. */
    public static Applicability noAnsweringLanguage(String toolName) {
        return new Applicability(Kind.NOT_APPLICABLE, List.of(), List.of(), List.of(), Reason.NO_ANSWERING_LANGUAGE, null,
                Map.of(), Map.of());
    }

    /** The verdict of a judgement that could not be made: it refuses the call of the tool and names the failure. */
    public static Applicability undecided(String toolName, RuntimeException cause) {
        return new Applicability(Kind.UNDECIDED, List.of(), List.of(), List.of(), null, null, Map.of(), Map.of(),
                "The applicability of " + toolName + " could not be judged (" + cause + "), so the call is refused.");
    }

    Applicability(Kind kind, List<String> toolLanguages, List<String> languagesServed, List<String> languagesHere, Reason reason,
            String place, Map<String, Map<String, Object>> perLanguage, Map<String, List<String>> projectsSearched) {
        this(kind, toolLanguages, languagesServed, languagesHere, reason, place, perLanguage, projectsSearched, null);
    }

    private Applicability(Kind kind, List<String> toolLanguages, List<String> languagesServed, List<String> languagesHere, Reason reason,
            String place, Map<String, Map<String, Object>> perLanguage, Map<String, List<String>> projectsSearched, String undecidedMessage) {
        this.undecidedMessage = undecidedMessage;
        this.kind = kind;
        this.toolLanguages = List.copyOf(toolLanguages);
        this.languagesServed = List.copyOf(languagesServed);
        this.languagesHere = List.copyOf(languagesHere);
        this.reason = reason;
        this.place = place;
        this.perLanguage = Map.copyOf(perLanguage);
        this.projectsSearched = Map.copyOf(projectsSearched);
    }

    public Kind kind() {
        return kind;
    }

    /**
     * The refusal as the NOT_APPLICABLE answer, or empty for any other kind. The build-file names come from the caller, per language.
     */
    public Optional<ToolResponse> refusal(String toolName, Map<String, Set<String>> buildFilesByLanguage) {
        if (kind == Kind.UNDECIDED) {
            return Optional.of(ToolResponse.error("APPLICABILITY_UNDECIDED", undecidedMessage,
                    "The engine could not read which languages hold a project; ask again, or read health_check."));
        }
        if (kind != Kind.NOT_APPLICABLE) {
            return Optional.empty();
        }
        if (reason == Reason.NO_ANSWERING_LANGUAGE) {
            Map<String, Object> noAnswer = new LinkedHashMap<>();
            noAnswer.put("tool", toolName);
            noAnswer.put("toolLanguages", toolLanguages);
            noAnswer.put("languagesServed", languagesServed);
            noAnswer.put("languagesHere", languagesHere);
            noAnswer.put("reason", reason.published());
            noAnswer.put("place", place);
            noAnswer.put("perLanguage", perLanguage);
            return Optional.of(ToolResponse.error("NOT_APPLICABLE",
                    "No language that answers " + toolName + " is bound in this workspace, so the call has nothing to run on.",
                    "Bind a project of a language this tool serves (project action=add_project), or read health_check for what is bound.",
                    noAnswer));
        }
        String names = toolNames();
        String buildSentence = buildFileSentence(buildFilesByLanguage);
        String message;
        String hint;
        if (place == null) {
            message = "This tool answers about " + names + "; this workspace has no " + names + " project. "
                    + "Languages with a project here: " + hereText() + servesText() + ".";
            hint = capitalise(buildSentence) + " makes a folder a " + names + " project; the file tools answer for any file.";
        } else {
            message = "'" + place + "' belongs to no " + names + " project; " + buildSentence + " makes it one. "
                    + "Languages with a project here: " + hereText() + servesText() + ".";
            hint = "Read or change it with the file tools.";
        }
        Map<String, Object> data = new LinkedHashMap<>();
        if (toolName != null) {
            data.put("tool", toolName);
        }
        data.put("toolLanguages", toolLanguages);
        data.put("languagesServed", languagesServed);
        data.put("languagesHere", languagesHere);
        data.put("reason", reason == null ? null : reason.published());
        data.put("place", place);
        data.put("perLanguage", perLanguage);
        return Optional.of(ToolResponse.error("NOT_APPLICABLE", message, hint, data));
    }

    /**
     * The projects that were searched, per applying language: the keys of its projects, or for more than twenty only the count and
     * {@code "all loaded"}. Empty unless the verdict applies.
     */
    public Map<String, Object> searched() {
        Map<String, Object> out = new LinkedHashMap<>();
        if (kind != Kind.APPLIES) {
            return out;
        }
        for (Map.Entry<String, List<String>> entry : projectsSearched.entrySet()) {
            List<String> keys = entry.getValue();
            if (keys.size() > 20) {
                out.put(entry.getKey(), Map.of("projectCount", keys.size(), "projects", "all loaded"));
            } else {
                out.put(entry.getKey(), Map.of("projects", keys));
            }
        }
        return out;
    }

    /**
     * What the call searched when it was asked about one project: with a blank key the same as {@link #searched()}, with a key every
     * applying language narrowed to that one project. Empty unless the verdict applies.
     */
    public Map<String, Object> searched(String projectKey) {
        Map<String, Object> searched = searched();
        if (projectKey == null || projectKey.isBlank()) {
            return searched;
        }
        Map<String, Object> narrowed = new LinkedHashMap<>();
        searched.keySet().forEach(language -> narrowed.put(language, Map.of("projects", List.of(projectKey))));
        return narrowed;
    }

    /** The " (jawata serves: ...)" clause of the refusal text; none at all when no language is bound. */
    private String servesText() {
        return languagesServed.isEmpty() ? "" : " (jawata serves: " + String.join(", ", languagesServed) + ")";
    }

    private String toolNames() {
        List<String> capitalised = new ArrayList<>();
        for (String language : toolLanguages) {
            capitalised.add(capitalise(language));
        }
        return String.join(" and ", capitalised);
    }

    private String hereText() {
        return languagesHere.isEmpty() ? "none" : String.join(", ", languagesHere);
    }

    /** The build-file names of the tool's languages as "a X, a Y or a Z", sorted case-insensitively. */
    private String buildFileSentence(Map<String, Set<String>> buildFilesByLanguage) {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String language : toolLanguages) {
            names.addAll(buildFilesByLanguage.getOrDefault(language, Set.of()));
        }
        List<String> articled = new ArrayList<>();
        for (String name : names) {
            articled.add("a " + name);
        }
        if (articled.isEmpty()) {
            return "a build file";
        }
        if (articled.size() == 1) {
            return articled.get(0);
        }
        return String.join(", ", articled.subList(0, articled.size() - 1)) + " or " + articled.get(articled.size() - 1);
    }

    private static String capitalise(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
