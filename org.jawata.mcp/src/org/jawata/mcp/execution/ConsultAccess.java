package org.jawata.mcp.execution;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What a consultant's own calls may reach (28h-bugfixes 1a, M7; his words: "It has no write access", "It should get the jawata analytics tools
 * for analysis of the code", and it reads what the task needs). The consultant of the side panel presents a key of its own on its tool calls;
 * for that key only reading and analysis tools are listed and run: no write, no shell, no hire, no git. A key nobody marked is decided nothing
 * here.
 */
public final class ConsultAccess {

    private static final Set<String> KEYS = ConcurrentHashMap.newKeySet();

    /** The tools that read and analyse; {@code files} and {@code experience} only for what reads. */
    private static final Set<String> TOOLS = Set.of("analyze", "compile_workspace", "get_diagnostics", "find_duplicate_code", "find_field_writes",
        "find_modernization", "find_pattern_usages", "find_quality_issue", "find_references", "find_string_literals", "find_tests",
        "get_at_position", "get_call_hierarchy", "go_to_definition", "health_check", "inspect", "search_symbols", "validate_syntax", "lookup",
        "files", "experience");
    private static final Set<String> FILE_ACTIONS = Set.of("read", "search");
    private static final Set<String> STORE_KINDS = Set.of("recall", "nominate", "decide", "primer", "list", "stats");

    private ConsultAccess() {
    }

    /** Holds the calls under this key to reading from now on. */
    public static void mark(String callerKey) {
        if (callerKey != null && !callerKey.isBlank()) {
            KEYS.add(callerKey);
        }
    }

    /** Forgets the key, when its conversation closes. */
    public static void unmark(String callerKey) {
        if (callerKey != null) {
            KEYS.remove(callerKey);
        }
    }

    /** Whether a consultant has this tool at all. */
    public static boolean reads(String tool) {
        return TOOLS.contains(tool);
    }

    /** Whether the tool is left out of the list this caller is sent. */
    public static boolean hidden(String callerKey, String tool) {
        return callerKey != null && KEYS.contains(callerKey) && !reads(tool);
    }

    /** Why this call is refused to this caller; empty for a call that only reads, and for every caller that is no consultant. */
    public static Optional<String> refuse(String callerKey, String tool, JsonNode arguments) {
        if (callerKey == null || !KEYS.contains(callerKey)) {
            return Optional.empty();
        }
        String asked = arguments == null ? "" : arguments.path("files".equals(tool) ? "action" : "kind").asText("");
        if (!reads(tool)) {
            return Optional.of("the consultant only reads: " + tool + " is not one of its tools");
        }
        if ("files".equals(tool) && !FILE_ACTIONS.contains(asked) || "experience".equals(tool) && !STORE_KINDS.contains(asked)) {
            return Optional.of("the consultant only reads: " + tool + " " + asked + " writes");
        }
        return Optional.empty();
    }
}
