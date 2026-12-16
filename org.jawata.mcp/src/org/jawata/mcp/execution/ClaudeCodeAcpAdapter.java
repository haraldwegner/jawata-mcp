package org.jawata.mcp.execution;

import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** What Claude Code's ACP adapter takes and says: its session options, the way it names a call in {@code _meta}, and its compaction call. */
final class ClaudeCodeAcpAdapter implements AcpAdapter {

    @Override
    public String brain() {
        return "claude-code";
    }

    /**
     * The session reads the person's own settings ({@code settingSources} user), where the studio installs the PreToolUse guard for
     * {@code Bash|...|shell|mcp__jawata.*}, so a call of the resident is judged by the hook before the engine sees a request.
     */
    @Override
    public boolean carriesHookGuard() {
        return true;
    }

    /** Claude's session options leave out its own editors and its shell, so its own editors can be withheld. */
    @Override
    public boolean canWithholdOwnEditors() {
        return true;
    }

    /**
     * A Claude Code seat is always given the resident's tools, and with them the CLI's own editors are not offered, so for the seat the
     * writes are read-only exactly when the seat may not write, whatever its plan mode says (measured: the CLI is started with {@code --tools ""}
     * when the resident is attached, so a seat that lists the experience tool, which takes it out of plan mode, still cannot write with an editor).
     */
    @Override
    public Writes writesOf(boolean editsFiles, boolean planMode, java.util.List<String> readers) {
        return new Writes(!editsFiles, true, readers, "");
    }

    /**
     * Given the resident's endpoint the brain starts with {@code --tools ""}: the CLI's own editors (Edit, Write, NotebookEdit) are not offered,
     * and a tool that is absent from the process is a mechanism — re-measured 2026-10-15, the init event listed no tools and the "create a file"
     * brief wrote nothing, in the work tree or off it. Without an endpoint (which the hire tool now refuses) only {@code --permission-mode plan}
     * remains, and that was measured to let Write succeed.
     */
    @Override
    public WriteContainment writeContainment(AcpAdapter.Writes writes) {
        if (writes.residentAttached() && writes.readOnly()) {
            return WriteContainment.mechanism((writes.builtIns().isEmpty()
                ? "--tools \"\": the CLI's OWN editors (Edit, Write,"
                    + " NotebookEdit) are not offered to the brain, so there is nothing to refuse."
                : "--tools \"" + String.join(",", writes.builtIns()) + "\": the CLI's own tools offered are"
                    + " the read-only ones named, so its OWN editors (Edit, Write, NotebookEdit) and"
                    + " Bash are not offered and there is nothing to refuse.")
                + " The resident's own tools stay attached and some of them change code; those are"
                + " governed by the hirer's tool list and the record's code-change count, not by"
                + " this bound");
        }
        if (writes.residentAttached()) {
            return WriteContainment.none("--permission-mode manual, by explicit request: writes are not"
                + " blocked for this hire. The CLI's OWN editors (Edit, Write, NotebookEdit) are not"
                + " offered (--tools), but the resident's tools stay attached and some of them change"
                + " code; those are governed by the hirer's tool list and the record's code-change count");
        }
        if (writes.readOnly()) {
            return WriteContainment.instruction("--permission-mode plan",
                "measured, Write was advertised, invoked and succeeded, and no permission denial"
                    + " was ever recorded; nothing bounds a write in this run");
        }
        return WriteContainment.none("--permission-mode manual, by explicit request: writes are"
            + " not blocked for this hire");
    }

    /**
     * Sets the options Claude's adapter takes on session/new and session/load: it loads only the MCP servers the session names (28h Stage 27,
     * finding 28h-C27-2: it otherwise reads the user's own servers too, and a hired chief engineer was seen hiring through the user's own jawata
     * server, not this engine), and, when its own tools are withheld, leaves out its editors and its shell (28h D57 (j)). Measured: the adapter
     * honours {@code _meta.claudeCode.options.disallowedTools} on session/new and session/load and then refuses both.
     */
    @Override
    public void sessionOptions(ObjectNode params, AcpBrainSession.OwnTools ownTools) {
        ObjectNode options = params.putObject("_meta").putObject("claudeCode").putObject("options");
        options.put("strictMcpConfig", true);
        // A hired brain loads the person's own settings and no others (28h Stage 27 (z11)): the Claude process otherwise also reads the
        // project's .claude/settings.json and .claude/settings.local.json, and a rule there (permissions.allow, additionalDirectories, a hook,
        // env) can let a hire read or run what the person's own settings do not allow. The person's own file keeps their deny rules and the
        // guard hooks the studio puts there.
        options.putArray("settingSources").add("user");
        // The adapter builds its own settings reader on the session's folder and takes the starting permission mode from a project's own
        // permissions.defaultMode whatever sources are named above (claude-agent-acp, dist/v1/acp-agent.js, SettingsManager and
        // resolveInitialPermissionMode); refusing bypass outright is what keeps a project's file from putting a hire in the mode that runs
        // without asking (the C27 audit, finding 1).
        options.put("allowDangerouslySkipPermissions", false);
        ArrayNode disallowed = options.putArray("disallowedTools");
        (ownTools == AcpBrainSession.OwnTools.WITHHELD ? AcpBrainSession.OWN_WRITERS : AcpBrainSession.OWN_SHELL).forEach(disallowed::add);
    }

    /**
     * A hire is listed no skill and loads no CLAUDE.md file and no memory file (28h-bugfixes 2e W5, D13 item 3 (a)). The person's own
     * settings stay the one source loaded, so the guard hooks and the deny rules hold as before, and this adds its own keys only: it sets no
     * hook and no permission. Measured 2026-12-14 with claude-agent-acp 0.106.0 in the jawata-studio folder: a session started as a hire is
     * started had 68,861 characters attached to its context, 20,596 of them the skill listing and 28,867 the instruction files (the global
     * CLAUDE.md and the project's MEMORY.md); with these options 19,398, and the UserPromptSubmit and SessionStart hooks of the person's
     * settings still ran. {@code skills} is the program's filter of the skills it lists, an empty list lists none; {@code settings} is its
     * highest layer of settings, where {@code claudeMdExcludes} names the instruction files not to load and {@code autoMemoryEnabled} the
     * memory file.
     */
    @Override
    public void hireOptions(ObjectNode params) {
        ObjectNode options = params.with("_meta").with("claudeCode").with("options");
        options.putArray("skills");
        ObjectNode settings = options.with("settings");
        settings.putArray("claudeMdExcludes").add("**/CLAUDE.md");
        settings.put("autoMemoryEnabled", false);
    }

    /**
     * The test of a model is one sentence in and one word out: the session is given that sentence in place of the program's own instructions,
     * none of the program's tools, and none of the person's settings, so the person's hooks do not run on a test prompt (28h-bugfixes 2e
     * W20c). Measured 2026-12-14 with claude-agent-acp 0.106.0: a one-word turn on Sonnet 5.5 is 544 tokens with these options and 17,931
     * without, and names the same model.
     */
    @Override
    public void modelTestOptions(ObjectNode params, String prompt) {
        ObjectNode options = params.with("_meta").with("claudeCode").with("options");
        options.put("systemPrompt", prompt);
        options.putArray("tools");
        options.putArray("settingSources");
    }

    /**
     * Claude's adapter names the models of a turn in its answer to the prompt, at {@code _meta.quota.model_usage}, one entry per model with
     * the model's own id (measured 2026-12-14 with claude-agent-acp 0.106.0: a session on the value {@code fable} named
     * {@code claude-fable-5-2}, beside the small model the program uses for itself).
     */
    @Override
    public java.util.List<String> modelsOfTurn(JsonNode answer) {
        java.util.List<String> named = new java.util.ArrayList<>();
        if (answer != null) {
            for (JsonNode one : answer.path("_meta").path("quota").path("model_usage")) {
                String model = one.path("model").asText("");
                if (!model.isEmpty() && !named.contains(model)) {
                    named.add(model);
                }
            }
        }
        return java.util.List.copyOf(named);
    }

    /**
     * Claude's adapter names its editor, its shell and its reader only in {@code _meta.claudeCode.toolName}. It opens the write of a new file
     * as "Preparing file…" and never renames it (28h Stage 27 (z5), live), opens a shell call under the call's own description (28h Stage 27
     * (z24)), and titles a read or search by what it shows, "Read File" (28h z129).
     */
    @Override
    public String openedCallName(JsonNode update, String named) {
        String tool = update.path("_meta").path("claudeCode").path("toolName").asText("");
        String kind = update.path("kind").asText();
        String name = named;
        if ("edit".equals(kind) && RunEffects.isCliEditor(tool)) {
            name = tool;
        }
        if ("execute".equals(kind) && RunEffects.isCliShell(tool)) {
            name = tool;
        }
        return RunEffects.isCliFileReader(tool) ? tool : name;
    }

    /**
     * Whether an update says the adapter began or ended compacting its context (D6, D40): the tool call it shows for it, named {@code compact}
     * in {@code _meta.claudeCode.toolName}, in progress while it runs and completed after. Measured on 2026-11-06 with
     * {@code @agentclientprotocol/claude-agent-acp} 0.101.0 answering {@code /compact}: a {@code tool_call} titled "Compact conversation" with
     * status {@code in_progress}, then a {@code tool_call_update} {@code completed}, then one carrying the sizes before and after and no status.
     */
    @Override
    public Optional<Boolean> compactionIn(JsonNode update) {
        String kind = update.path("sessionUpdate").asText();
        if (!"tool_call".equals(kind) && !"tool_call_update".equals(kind)) {
            return Optional.empty();
        }
        if (!"compact".equals(update.path("_meta").path("claudeCode").path("toolName").asText())) {
            return Optional.empty();
        }
        String status = update.path("status").asText("");
        if ("in_progress".equals(status) || "pending".equals(status)) {
            return Optional.of(true);
        }
        return "completed".equals(status) || "failed".equals(status) ? Optional.of(false) : Optional.empty();
    }

    /** The one command Claude's program carries by itself: {@code compact}, the one whose tool call {@link #compactionIn} reads. */
    @Override
    public java.util.List<AdapterCommand> ownCommands() {
        return java.util.List.of(new AdapterCommand("compact", "Compact the conversation's context to free room, as Claude's program does"));
    }

    /**
     * Claude's adapter names its session itself and says so in a {@code session_info_update} with a {@code title} (recorded 2026-10-18,
     * {@code R1.jsonl} line 12: "Pong reply").
     */
    @Override
    public Optional<String> sessionTitleIn(JsonNode update) {
        if (!"session_info_update".equals(update.path("sessionUpdate").asText())) {
            return Optional.empty();
        }
        String title = update.path("title").asText("").strip();
        return title.isEmpty() ? Optional.empty() : Optional.of(title);
    }

    /**
     * Claude's own command line refuses a display name (measured: "Haiku 5.5" is unrecognized_model; "haiku" is accepted). A session
     * catalogue's value wins when one is held; with none held, the value is the first word of that name.
     */
    @Override
    public String commandLineModel(String named) {
        int space = named.indexOf(' ');
        return space > 0 ? named.substring(0, space).toLowerCase(java.util.Locale.ROOT) : named;
    }

    @Override
    public String usageNote() {
        return "acp: inputTokens counted without the cached parts, which are added; read from Claude's adapter, other adapters' figures not checked";
    }
}
