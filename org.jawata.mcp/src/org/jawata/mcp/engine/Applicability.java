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
        NOT_APPLICABLE
    }

    private final Kind kind;
    private final List<String> toolLanguages;
    private final List<String> languagesServed;
    private final List<String> languagesHere;
    private final String reason;
    private final String place;
    private final Map<String, Map<String, Object>> perLanguage;
    private final Map<String, List<String>> projectsSearched;

    Applicability(Kind kind, List<String> toolLanguages, List<String> languagesServed, List<String> languagesHere, String reason,
            String place, Map<String, Map<String, Object>> perLanguage, Map<String, List<String>> projectsSearched) {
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

    public List<String> toolLanguages() {
        return toolLanguages;
    }

    public List<String> languagesServed() {
        return languagesServed;
    }

    public List<String> languagesHere() {
        return languagesHere;
    }

    /** The reason of a refusal, or null for an answer that is not one. */
    public String reason() {
        return reason;
    }

    /** The place the refusal names, or null when no place is named. */
    public String place() {
        return place;
    }

    public Map<String, Map<String, Object>> perLanguage() {
        return perLanguage;
    }

    /**
     * The refusal as the NOT_APPLICABLE answer, or empty for any other kind. The build-file names come from the caller, per language.
     */
    public Optional<ToolResponse> refusal(String toolName, Map<String, Set<String>> buildFilesByLanguage) {
        if (kind != Kind.NOT_APPLICABLE) {
            return Optional.empty();
        }
        String names = toolNames();
        String buildSentence = buildFileSentence(buildFilesByLanguage);
        String message;
        String hint;
        if (place == null) {
            message = "This tool answers about " + names + "; this workspace has no " + names + " project. "
                    + "Languages with a project here: " + hereText() + " (jawata serves: " + String.join(", ", languagesServed) + ").";
            hint = capitalise(buildSentence) + " makes a folder a " + names + " project; the file tools answer for any file.";
        } else {
            message = "'" + place + "' belongs to no " + names + " project; " + buildSentence + " makes it one. "
                    + "Languages with a project here: " + hereText() + " (jawata serves: " + String.join(", ", languagesServed) + ").";
            hint = "Read or change it with the file tools.";
        }
        Map<String, Object> data = new LinkedHashMap<>();
        if (toolName != null) {
            data.put("tool", toolName);
        }
        data.put("toolLanguages", toolLanguages);
        data.put("languagesServed", languagesServed);
        data.put("languagesHere", languagesHere);
        data.put("reason", reason);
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

    public static Applicability outsideEveryProject(String language, String place, List<String> languagesServed) {
        String reason = "OUTSIDE_EVERY_PROJECT_OF_LANGUAGE";
        return new Applicability(Kind.NOT_APPLICABLE, List.of(language), languagesServed.stream().sorted().toList(), List.of(),
                reason, place, Map.of(language, Map.<String, Object>of("applies", false, "reason", reason)), Map.of());
    }
}
