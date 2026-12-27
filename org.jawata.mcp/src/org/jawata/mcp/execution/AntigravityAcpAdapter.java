package org.jawata.mcp.execution;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** What Antigravity's agent says over ACP: how it names a call of an MCP server, in its title or only in its input, and how it titles a permission request. */
final class AntigravityAcpAdapter implements AcpAdapter {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String RUN_PREFIX = "Run mcp_";

    /**
     * How Antigravity's agent titles a permission request for a tool of an MCP server: "Run mcp_fake_dummy_fake_0" for the tool dummy_fake_0 of
     * the server fake (measured against agy 1.5.15 on 2026-11-24, 28h z64). A server of ours has no underscore in its name, so the tool is what
     * follows the first underscore after the server name.
     */
    private static final Pattern TITLE = Pattern.compile("^" + RUN_PREFIX + SelfEndpoint.SERVER_NAME + "[^_]*_(\\w+)$");

    @Override
    public String brain() {
        return "antigravity";
    }

    /**
     * The studio installs the guard in agy's own {@code hooks.json}, beside the MCP config agy reads, under PreToolUse for
     * {@code run_command|...|call_mcp_tool}, measured to run in {@code agy acp}.
     */
    @Override
    public boolean carriesHookGuard() {
        return true;
    }

    /**
     * Whether the seat may write decides whether its hire is read-only: agy's own plan mode is not what bounds a hire, so the plan mode of the
     * hire says nothing here, and no resident is attached to it.
     */
    @Override
    public AcpAdapter.Writes writesOf(boolean editsFiles, boolean planMode, java.util.List<String> readers) {
        return new AcpAdapter.Writes(!editsFiles, false, java.util.List.of(), "");
    }

    /**
     * A writing seat is held by the hook guard this adapter claims; that agy runs the hook in agy acp is the adapter's claim and is not
     * measured in this stage. A seat that must not write keeps the measured answer: agy writes when told to, so it is not bounded.
     */
    @Override
    public WriteContainment writeContainment(AcpAdapter.Writes writes) {
        if (!writes.readOnly()) {
            return WriteContainment.mechanism("the PreToolUse hook guard the studio installs for agy on write_file|edit_file, which applies the"
                + " access policy and the seat's claims before a write is made; that agy runs it in agy acp is the adapter's claim and is not measured");
        }
        return WriteContainment.none("agy was measured on 2026-11-23 to write a file when told to: 5 of 5 print-mode runs and 3 of 3 ACP runs in its"
            + " default mode, which asked no permission. --mode plan held in 8 of 8 runs but made no tool call in 2 of 2 ACP runs with a tool"
            + " attached, so a hire that must call tools cannot run in it");
    }

    /**
     * 28h z61: Antigravity names a call of an MCP server either in the title ("Run mcp_&lt;server&gt;_&lt;tool&gt;") or only in the input
     * ({ServerName, ToolName, Arguments}), and no rule that reads a call's name knew either form, so a hire's card counted its calls of the
     * engine as other calls. Both are kept as mcp__&lt;server&gt;__&lt;tool&gt;, the form every such rule reads.
     */
    @Override
    public ToolCall callSpelledByProgram(ToolCall call) {
        String called = call.name();
        JsonNode input = call.arguments();
        if (input.hasNonNull("ServerName") && input.hasNonNull("ToolName")) {
            return new ToolCall("mcp__" + input.get("ServerName").asText() + "__" + input.get("ToolName").asText(),
                input.has("Arguments") ? input.get("Arguments") : JSON.createObjectNode());
        }
        String tool = residentToolIn(called);
        if (called.startsWith(RUN_PREFIX) && tool != null) {
            return new ToolCall("mcp__" + called.substring(RUN_PREFIX.length(), called.length() - tool.length() - 1) + "__" + tool, input);
        }
        return call;
    }

    @Override
    public String residentToolIn(String title) {
        Matcher matched = TITLE.matcher(title);
        return matched.matches() ? matched.group(1) : null;
    }

    /**
     * The tool of the resident a permission request names in its raw input, or null: Antigravity's agent titles a call of a server configured in
     * its own files only "MCP Tool experience", with no server in the title, and puts the server and the tool in the raw input as
     * {@code {"ServerName": "jawata-javata-dev", "ToolName": "experience", "Arguments": {...}}} (measured against agy 1.5.15 on 2026-11-24, 28h
     * z64). A server whose name does not begin with ours is never taken for the resident.
     */
    @Override
    public String residentToolOf(JsonNode rawInput) {
        String server = rawInput.path("ServerName").asText("");
        String tool = rawInput.path("ToolName").asText("");
        return server.startsWith(SelfEndpoint.SERVER_NAME) && !tool.isEmpty() ? tool : null;
    }
}
