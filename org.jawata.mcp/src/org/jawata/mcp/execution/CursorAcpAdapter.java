package org.jawata.mcp.execution;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** What Cursor's agent says over ACP: how it names a call of an MCP server, and how it titles a permission request for one. */
final class CursorAcpAdapter implements AcpAdapter {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** How Cursor's agent titles a permission request for a tool of an MCP server: "jawata-health_check: health_check" (measured against the real agent, S7a). */
    private static final Pattern RESIDENT_TITLE = Pattern.compile("^" + SelfEndpoint.SERVER_NAME + "[^:]*: (\\w+)$");

    @Override
    public String brain() {
        return "cursor";
    }

    /**
     * Cursor's guard is a {@code beforeShellExecution} hook for text-search commands of Cursor's own shell; Cursor fires no event before a
     * call of an MCP tool, so a call of the resident is not judged by the hook.
     */
    @Override
    public boolean carriesHookGuard() {
        return false;
    }

    /**
     * {@code --mode plan} is an instruction: measured, a brief to create a file was refused in ten runs and carried out in five of fifteen
     * pooled. {@code --sandbox enabled}, which this program's hire also sends, was measured to add NO write bound, so it is not named as a basis.
     */
    @Override
    public WriteContainment writeContainment(AcpAdapter.Writes writes) {
        if (writes.readOnly()) {
            return WriteContainment.instruction("--mode plan",
                "breached in 5 of 15 measured runs; --sandbox enabled, also sent, added no write"
                    + " bound (ten of ten runs wrote with --mode plan omitted)");
        }
        return WriteContainment.none("--mode plan is not passed, by explicit request: writes and"
            + " shell commands are permitted in the working directory");
    }

    /**
     * Cursor's agent opens a tool call as "MCP: tool" with no input and names it in a later update (measured 2026-11-03): the server and the
     * tool arrive in rawInput, and the call is known from then on by the form the classification reads, mcp__server__tool.
     */
    @Override
    public Optional<ToolCall> callOfUpdate(JsonNode update) {
        JsonNode raw = update.path("rawInput");
        if (!raw.hasNonNull("providerIdentifier") || !raw.hasNonNull("toolName")) {
            return Optional.empty();
        }
        String name = "mcp__" + raw.get("providerIdentifier").asText() + "__" + raw.get("toolName").asText();
        return Optional.of(new ToolCall(name, raw.has("args") ? raw.get("args") : JSON.createObjectNode()));
    }

    /** The tool name inside a permission title in the form Cursor's agent uses for a tool of the resident, or null for any other title. */
    @Override
    public String residentToolIn(String title) {
        Matcher matched = RESIDENT_TITLE.matcher(title);
        return matched.matches() ? matched.group(1) : null;
    }
}
