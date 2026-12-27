package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.jawata.spi.lang.EditingRule;
import org.jawata.spi.lang.LanguageProvider;

/**
 * The one owner of the language half of the rendered rule the studio hook reads, and of the program's own editor and consult-tool
 * lists a role is checked against.
 */
public final class RoleTools {

    /** The consult tools a role may hold, the same names {@link ConsultAccess} holds today. */
    private static final Set<String> CONSULT_TOOLS = Set.of("analyze", "compile_workspace", "get_diagnostics", "find_duplicate_code",
        "find_field_writes", "find_modernization", "find_pattern_usages", "find_quality_issue", "find_references", "find_string_literals",
        "find_tests", "get_at_position", "get_call_hierarchy", "go_to_definition", "health_check", "inspect", "search_symbols",
        "validate_syntax", "lookup", "files", "experience");

    private final List<LanguageProvider> providers;

    public RoleTools(List<LanguageProvider> providers) {
        this.providers = List.copyOf(providers);
    }

    /** The rendered rule the studio hook reads. */
    public String render() {
        List<LanguageProvider> sorted = new ArrayList<>(providers);
        sorted.sort(Comparator.comparing(LanguageProvider::language));
        Map<String, LanguageProvider> claimedBy = new HashMap<>();
        for (LanguageProvider provider : sorted) {
            for (String extension : provider.sourceExtensions()) {
                LanguageProvider first = claimedBy.putIfAbsent(extension, provider);
                if (first != null && !first.editing().equals(provider.editing())) {
                    throw new IllegalStateException("the extension " + extension + " is claimed by the languages " + first.language()
                        + " and " + provider.language() + " with different editing rules");
                }
            }
        }
        StringBuilder json = new StringBuilder("{\"version\":1,\"editors\":[");
        appendStrings(json, new TreeSet<>(ProgramOwnTools.EDITORS));
        json.append("],\"languages\":[");
        boolean firstLanguage = true;
        for (LanguageProvider provider : sorted) {
            if (!firstLanguage) {
                json.append(',');
            }
            firstLanguage = false;
            EditingRule rule = provider.editing();
            json.append("{\"language\":");
            appendString(json, provider.language());
            json.append(",\"extensions\":[");
            appendStrings(json, new TreeSet<>(provider.sourceExtensions()));
            json.append("],\"ownEditor\":");
            appendString(json, rule.ownEditor().name());
            json.append(",\"ownReaders\":");
            appendString(json, rule.ownReaders().name());
            json.append(",\"shellWritesWatched\":").append(rule.shellWritesWatched()).append('}');
        }
        return json.append("]}").toString();
    }

    private static void appendStrings(StringBuilder json, Iterable<String> values) {
        boolean first = true;
        for (String value : values) {
            if (!first) {
                json.append(',');
            }
            first = false;
            appendString(json, value);
        }
    }

    private static void appendString(StringBuilder json, String value) {
        json.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') {
                json.append('\\');
            }
            json.append(c);
        }
        json.append('"');
    }

    /** The program's own editors the main seat holds in Single mode. */
    public static List<String> mainEditors() {
        return ProgramOwnTools.MAIN_EDITORS;
    }

    /** The file editors the program offers: the one owner hands the set out. */
    public static java.util.Set<String> editors() {
        return ProgramOwnTools.EDITORS;
    }

    /** The consult tools a role may hold. */
    public static Set<String> consultTools() {
        return CONSULT_TOOLS;
    }

    /** Whether a role's tool list holds one of the program's own editors. */
    public static boolean holdsEditor(java.util.Collection<String> tools) {
        return ProgramOwnTools.holdsEditor(tools);
    }
}
