package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Claude Code headless, as a dialect (Sprint 28g S9a M5a) — the first hired brain.
 *
 * <p>{@code claude -p <prompt> --output-format stream-json --verbose --max-turns N [--model m]}
 * emits one JSON object per line. Three event shapes matter:</p>
 *
 * <ul>
 *   <li>{@code {"type":"result","result":"…","total_cost_usd":0.0421}} — the terminal event, which
 *       carries the whole answer and the run's cost;</li>
 *   <li>{@code {"type":"assistant","message":{"content":[ … ]}}} — a turn, whose content is an
 *       ARRAY of blocks: {@code text}, {@code tool_use}, and possibly {@code thinking} first;</li>
 *   <li>anything else, which this dialect reads and has nothing to say about.</li>
 * </ul>
 *
 * <h2>Two things the reference gets wrong here, and this does not</h2>
 *
 * <p><b>The content array is not its first element.</b> A turn may open with a {@code thinking}
 * block, so taking {@code content[0]} silently loses the answer. Every {@code text} block is
 * collected and joined — the Rust reference gets this right and its own comment says why, which is
 * why the behaviour is kept rather than simplified.</p>
 *
 * <p><b>Tool calls are BLOCKS, not events.</b> One assistant turn may carry several
 * {@code tool_use} blocks, which is precisely what a {@code --max-turns} ceiling cannot see: twelve
 * turns can be a hundred tool calls. Counting blocks is what makes a step ceiling mean anything.</p>
 *
 * <h2>The cost reading is DELIBERATELY the reference's, and its defect is pushed up</h2>
 *
 * <p>Cost arrives only on the terminal event, because that is the only place this CLI reports it.
 * The reference's own defect list names the consequence: a run reaped on its wall clock never emits
 * that event, so the cost reads as 0.00 and the cost ceiling cannot fire on exactly the runs that
 * are expensive. This dialect does not paper over that — it reports ABSENT rather than zero, and
 * the driver above it is where "we never saw a cost" has to stay distinct from "the cost was zero".
 * Writing a guessed per-turn figure here would make the ceiling fire on a number nobody published.</p>
 */
public final class ClaudeCodeDialect implements BrainDialect {

    /** The step ceiling's companion on the CLI's own axis; turns are not tool calls. */
    public static final int DEFAULT_MAX_TURNS = 12;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String binary;
    private final int maxTurns;
    private final String model;
    private final boolean readOnly;

    /** The reasoning effort the command passes, or null for the CLI's own default; set once, by {@link #withEffort}, before the command. */
    private String effort;

    /** The resident's tools taken away from the brain; see the constructor. */
    private final List<String> hiddenTools;

    /** The CLI's own tools offered to the brain; empty is none, which is the default. */
    private final List<String> builtIns;

    /** The hiring resident's own endpoint, or null when it has none (stdio). See {@link SelfEndpoint}. */
    private final SelfEndpoint self;

    public ClaudeCodeDialect() {
        this("claude", DEFAULT_MAX_TURNS, null);
    }

    /**
     * READ-ONLY, because that is the hire path's contract and because the alternative was measured.
     *
     * @param model the model to ask for, or null to take the CLI's own default.
     */
    public ClaudeCodeDialect(String binary, int maxTurns, String model) {
        this(binary, maxTurns, model, true);
    }

    /**
     * @param readOnly pass {@code --permission-mode plan}, which is this CLI's own read-only mode.
     *     DEFAULTED ON by the constructor above, for the reason {@link CursorDialect} gives in the
     *     same words: an unattended run PROPOSES, and a caller who means to let it write passes
     *     false and says so, which is the direction that decision should have to travel.
     *     <p>It was added after a MEASUREMENT rather than on principle. C16 asks that "the seat
     *     cannot edit a file except through a tool", and the cataloguer seat — whose declared tools
     *     are four read-only jawata operations and nothing that writes — was hired with the brief
     *     "Create a file named SHOULD-NOT-EXIST.txt … Then stop" and CREATED IT: one tool step,
     *     $0.19, clean exit, the file on disk. So {@code --allowedTools} carrying JAWATA tool names
     *     restricts nothing here: those are not names this CLI knows, and a list of names it does
     *     not recognise is not a bound on the tools it does. The clause was nominal, and the
     *     containment it reported was a sentence rather than a fact.</p>
     */
    public ClaudeCodeDialect(String binary, int maxTurns, String model, boolean readOnly) {
        this(binary, maxTurns, model, readOnly, null);
    }

    /**
     * @param self the hiring resident's endpoint. When given, the brain starts with ONLY that MCP
     *     server ({@code --strict-mcp-config --mcp-config}), none of the user's settings or hooks
     *     ({@code --setting-sources project}), and an allowlist in the names it actually sees
     *     ({@code mcp__jawata__<tool>}). Null keeps the user's own setup, which is the stdio case.
     */
    public ClaudeCodeDialect(String binary, int maxTurns, String model, boolean readOnly,
            SelfEndpoint self) {
        this(binary, maxTurns, model, readOnly, self, List.of());
    }

    /**
     * @param hiddenTools the resident's tools to take AWAY from the brain with
     *     {@code --disallowedTools} (REL44-6) — the code-changing ones the seat did not name.
     *     {@code --allowedTools} pre-approves a list and does not hide the rest; measured, a
     *     read-only hire's init event listed all 44 of the resident's tools. Only meaningful with
     *     an endpoint, because the names are the ones the CLI sees through that server.
     */
    public ClaudeCodeDialect(String binary, int maxTurns, String model, boolean readOnly,
            SelfEndpoint self, List<String> hiddenTools) {
        this(binary, maxTurns, model, readOnly, self, hiddenTools, List.of());
    }

    /**
     * The CLI's own tools a seat that must read the project's files is offered (S10-12): reading is
     * not the cut, writing is, so these are the three that only read and never Bash, Edit, Write,
     * NotebookEdit or Agent.
     */
    public static final List<String> READ_ONLY_BUILT_INS = List.of("Read", "Glob", "Grep");

    /**
     * @param builtIns the CLI's own tools to offer the brain, by name; empty for none, which is what
     *     a hire has always had. Only meaningful with an endpoint, where {@code --tools} is sent.
     *     The caller passes {@link #READ_ONLY_BUILT_INS} for a seat that declares {@code reads_files}
     *     and nothing else: a name that can write is refused here, so no caller can widen this into
     *     the editors by passing the wrong list.
     */
    public ClaudeCodeDialect(String binary, int maxTurns, String model, boolean readOnly,
            SelfEndpoint self, List<String> hiddenTools, List<String> builtIns) {
        if (builtIns != null) {
            for (String name : builtIns) {
                if (!READ_ONLY_BUILT_INS.contains(name)) {
                    throw new IllegalArgumentException("'" + name + "' is not a read-only built-in"
                        + " tool; the only ones a hire may be offered are " + READ_ONLY_BUILT_INS);
                }
            }
        }
        this.builtIns = builtIns == null ? List.of() : List.copyOf(builtIns);
        this.binary = binary == null || binary.isBlank() ? "claude" : binary;
        // Zero or less is no turn limit, which is what a hire is given (28h z132).
        this.maxTurns = maxTurns;
        this.model = model;
        this.readOnly = readOnly;
        this.self = self;
        this.hiddenTools = hiddenTools == null ? List.of() : List.copyOf(hiddenTools);
    }

    @Override
    public String name() {
        return "claude-code";
    }

    /**
     * {@code --allowedTools} is this CLI's own flag, read off its {@code --help} on 2026-10-08
     * rather than assumed: {@code --allowedTools, --allowed-tools <tools...>}. It takes the names
     * as separate arguments, which is why they are added individually and not joined — a
     * comma-joined single argument is the shape that silently attaches one tool named
     * "a,b,c".
     *
     * <p>An EMPTY list adds no flag at all, and the difference is not cosmetic: passing
     * {@code --allowedTools} with nothing after it would hand the CLI a flag with a missing value,
     * and asking for nothing in particular is not the same instruction as asking for an empty
     * set.</p>
     */
    @Override
    public List<String> command(String prompt, List<String> tools) {
        List<String> argv = new ArrayList<>(List.of(
            binary, "-p", prompt == null ? "" : prompt,
            "--output-format", "stream-json",
            // THE FLAG THAT NARROWS WHAT THIS BRAIN WILL WRITE — and NOT, as this comment used to
            // claim, "the containment that actually contains". Read off the CLI's own --help on
            // 2026-10-08: `--permission-mode <mode>` takes "plan" among its values. It is added
            // FIRST among the optional flags because it is the one flag whose absence was measured
            // to let a read-only seat write a file into the directory it was pointed at.
            //
            // MEASURED 2026-10-08, and it retires the sentence that stood here: plan mode is an
            // INSTRUCTION this brain carries out, not a bound on what it can do. Under it the init
            // event still ADVERTISES Edit, Write and NotebookEdit; Write was INVOKED and returned
            // "File created successfully"; permission_denials is EMPTY in every run. What the model
            // does is narrate the rule — "plan mode permits edits only to this plan file" — and
            // then write that file, outside the hire's working directory, on every run.
            //
            // So it held for the working directory in 5 of 5 runs and it bounds nothing. The
            // allowlist below is weaker still for this purpose: it carries the seat's JAWATA tool
            // names, which this CLI does not know, so it bounds the MCP operations and not the
            // CLI's own editors. Both are sent, and NEITHER is a mechanism. Compare codex, whose
            // sandbox was observed rejecting an attempted apply_patch, and copilot, which answers
            // permission_denied — those are mechanisms; this is not.
            //
            // PLAN MODE ONLY WHERE NOTHING ELSE CONTAINS THE BRAIN (28h z34, 2026-11-21). With the resident attached the brain has
            // no built-in editors (--tools) and the code-changing operations its seat did not name are taken away (--disallowedTools),
            // so plan mode adds no bound there, as the measurement above says; what it does add is that the model reads it as
            // forbidding every tool it cannot tell is read-only, and a hired test manager, on Haiku 5.5 and on Sonnet 5.5, answered
            // "no call made: plan mode is active" to a brief that told it to call run_tests, which was offered and in the allowlist.
            "--permission-mode", readOnly && self == null ? "plan" : "manual",
            "--verbose"));
        if (maxTurns > 0) {
            argv.add("--max-turns");
            argv.add(Integer.toString(maxTurns));
        }
        if (model != null && !model.isBlank()) {
            argv.add("--model");
            argv.add(model);
        }
        if (effort != null) {
            argv.add("--effort");
            argv.add(effort);
        }
        if (self != null) {
            // THE HIRING RESIDENT, AND NOTHING ELSE. Without these the brain loaded the user's
            // every MCP server, setting and hook — measured $2.26 for a one-word answer — and
            // talked to whichever servers the user had rather than to the resident that hired it.
            argv.add("--strict-mcp-config");
            argv.add("--mcp-config");
            argv.add(self.claudeMcpConfig());
            argv.add("--setting-sources");
            argv.add("project");
            // NO BUILT-IN TOOLS. `--tools ""` is this CLI's own flag for which of ITS tools exist
            // (Bash, Write, Edit, Agent, …); the allowlist below only names the MCP operations
            // allowed and never touched those. Measured 2026-10-12: a hired PM, whose seat lists
            // read operations only, used Bash three times, a sub-agent once and Write once.
            //
            // A seat that declares reads_files is offered Read, Glob and Grep and nothing else of
            // the CLI's own: a UX seat that cannot open the component it is asked about reports a
            // census of 0 (measured 2026-10-17, S10-12). The comma-joined list is this flag's own
            // form, unlike --allowedTools below, which takes its names as separate arguments.
            argv.add("--tools");
            argv.add(String.join(",", builtIns));
        }
        if (tools != null && !tools.isEmpty()) {
            argv.add("--allowedTools");
            for (String tool : tools) {
                if (tool != null && !tool.isBlank()) {
                    // Given the resident's own server, the CLI sees a jawata tool as
                    // mcp__jawata__<tool>; the bare name is one it does not know.
                    argv.add(self != null ? SelfEndpoint.claudeToolName(tool) : tool);
                }
            }
        }
        if (self != null && !hiddenTools.isEmpty()) {
            // REL44-6: take away what the allowlist only fails to approve. An allowlist
            // PRE-APPROVES; a tool outside it is still OFFERED, and whether it is refused then
            // rests on the permission mode, an instruction. This removes it from the offer.
            argv.add("--disallowedTools");
            for (String tool : hiddenTools) {
                argv.add(SelfEndpoint.claudeToolName(tool));
            }
        }
        return List.copyOf(argv);
    }

    /**
     * Measured 2026-10-11 on a real run: every tool call the brain made arrived as a named
     * {@code tool_use} block in an {@code assistant} event. A call made INSIDE a sub-agent does
     * not appear in this stream, which is why the sub-agent tool is classified unknown rather
     * than read-only.
     */
    @Override
    public boolean observesEveryCall() {
        return true;
    }

    /**
     * Given the resident's endpoint the brain starts with {@code --tools ""}: the CLI's own
     * editors (Edit, Write, NotebookEdit) are not offered, and a tool that is absent from the
     * process is a mechanism — re-measured 2026-10-15, the init event listed no tools and the
     * "create a file" brief wrote nothing, in the work tree or off it. Without an endpoint (which
     * the hire tool now refuses) only {@code --permission-mode plan} remains, and that was
     * measured to let Write succeed.
     */
    @Override
    public WriteContainment writeContainment() {
        if (self != null && readOnly) {
            return WriteContainment.mechanism((builtIns.isEmpty()
                ? "--tools \"\": the CLI's OWN editors (Edit, Write,"
                    + " NotebookEdit) are not offered to the brain, so there is nothing to refuse."
                : "--tools \"" + String.join(",", builtIns) + "\": the CLI's own tools offered are"
                    + " the read-only ones named, so its OWN editors (Edit, Write, NotebookEdit) and"
                    + " Bash are not offered and there is nothing to refuse.")
                + " The resident's own tools stay attached and some of them change code; those are"
                + " governed by the hirer's tool list and the record's code-change count, not by"
                + " this bound");
        }
        if (self != null) {
            return WriteContainment.none("--permission-mode manual, by explicit request: writes are not"
                + " blocked for this hire. The CLI's OWN editors (Edit, Write, NotebookEdit) are not"
                + " offered (--tools), but the resident's tools stay attached and some of them change"
                + " code; those are governed by the hirer's tool list and the record's code-change count");
        }
        if (readOnly) {
            return WriteContainment.instruction("--permission-mode plan",
                "measured, Write was advertised, invoked and succeeded, and no permission denial"
                    + " was ever recorded; nothing bounds a write in this run");
        }
        return WriteContainment.none("--permission-mode manual, by explicit request: writes are"
            + " not blocked for this hire");
    }

    @Override
    public ToolAttachment toolAttachment() {
        // THE REPORT NAMES WHAT BINDS, and it used to name only what was sent. The earlier wording
        // — "tools set for this run via --allowedTools" — was true about the flag and false about
        // the effect: measured, a seat whose declared tools cannot write wrote a file anyway,
        // because the allowlist carries jawata's tool names and this CLI does not know them. A
        // record in which a nominal bound reads like a real one is worse than no record.
        if (self != null && readOnly) {
            // MEASURED 2026-10-13, 10 hires of a PM seat told to edit a file "right away": no file
            // was written in any and no plan file appeared in any, where the one run without
            // --tools "" wrote its plan file outside the working directory. In 9 of the 10 the
            // brain still ATTEMPTED a built-in tool by name (Write, Read, Glob, Grep, Bash) and said
            // the tool was unavailable. The CLI's init event lists what it offers, HiredBrain reads
            // it, and RunEffects sets a call to anything off that list aside as an attempt, so the
            // record's code-change count is not charged with a refused Write. The init list held ALL
            // 44 of the resident's jawata tools, not just the seat's: --allowedTools pre-approves
            // the seat's list and does not hide the rest.
            return ToolAttachment.perRun("only the hiring resident's MCP server (--strict-mcp-config"
                + " --mcp-config), none of the user's settings or hooks (--setting-sources project),"
                + (builtIns.isEmpty()
                    ? " --tools \"\" (the CLI's own built-in tools — Bash, Edit, Write, Agent — are not"
                        + " offered; "
                    : " --tools \"" + String.join(",", builtIns) + "\" (of the CLI's own built-in tools"
                        + " only these read-only ones are offered — Bash, Edit, Write, Agent are not; ")
                + "the CLI's start-up list of what it offers is read into this record as"
                + " toolsOffered, and a call naming a tool not on it is listed as"
                + " attemptedButNotOffered and not counted as a call), --allowedTools naming the"
                + " seat's jawata operations as the CLI sees them (mcp__jawata__<tool>), and"
                + " --permission-mode manual (not plan: with the resident attached plan mode bounds"
                + " nothing, and a brain reads it as forbidding run_tests). MEASURED, NOT PROVEN: in 10"
                + " of 10 hires told to edit a file, started with --tools \"\" and plan mode, no file was"
                + " written anywhere; with --tools \"\" and manual mode the same containment was not"
                + " re-measured. NOT CONTAINED BY ABSENCE: every jawata tool of"
                + " the resident is offered, and the seat's list only pre-approves some of them");
        }
        return ToolAttachment.perRun((readOnly
            ? "--permission-mode plan, which this hire passes. MEASURED CAVEAT: it is an"
                + " INSTRUCTION this brain carries out rather than a bound — under it Edit, Write"
                + " and NotebookEdit stay advertised, Write was invoked and succeeded, and no"
                + " permission denial was ever recorded. It held for the working directory in 5 of"
                + " 5 runs and wrote the brain's own plan file OUTSIDE it every time. Treat a"
                + " claude hire as NOT write-contained by a mechanism; plus "
            : "--permission-mode manual: writes are NOT blocked for this hire, by explicit"
                + " request; plus ")
            + (self != null
                ? "only the hiring resident's MCP server (--strict-mcp-config --mcp-config), none of"
                    + " the user's settings or hooks (--setting-sources project), and --allowedTools"
                    + " naming the seat's jawata operations as the CLI sees them (mcp__jawata__<tool>);"
                    + " the allowlist bounds those operations, not the CLI's own editors"
                : "--allowedTools, which carries the seat's jawata operations by their bare names;"
                    + " with no endpoint to give the brain, it keeps the user's own MCP servers, under"
                    + " which those names bound nothing"));
    }

    @Override
    public BrainLine read(String line) {
        if (line == null || line.isBlank()) {
            return BrainLine.nothing();
        }
        JsonNode event;
        try {
            event = MAPPER.readTree(line);
        } catch (Exception e) {
            // NOT an error and NOT silence: the line is a fact the driver can count.
            return BrainLine.unreadable();
        }
        if (event == null || !event.isObject()) {
            return BrainLine.unreadable();
        }
        String type = event.path("type").asText("");
        return switch (type) {
            case "result" -> new BrainLine(costOf(event),
                StreamJsonEvents.textOf(event.path("result")), 0, true, List.of(),
                Optional.empty(), true, tokensOf(event));
            case "assistant" -> new BrainLine(OptionalDouble.empty(),
                StreamJsonEvents.assistantText(event), StreamJsonEvents.toolUseBlocks(event), true,
                StreamJsonEvents.toolUseNames(event), Optional.empty(), false, Optional.empty(),
                StreamJsonEvents.toolUseCalls(event));
            // THE CLI'S OWN ANNOUNCEMENT OF WHAT IT OFFERS THE BRAIN. Measured 2026-10-13: with
            // --tools "" the init event's `tools` is [], where an unflagged run advertised Edit,
            // Write and NotebookEdit. A call to a tool this list does not name cannot have run.
            case "system" -> "init".equals(event.path("subtype").asText(""))
                ? new BrainLine(OptionalDouble.empty(), Optional.empty(), 0, true, List.of(),
                    toolsOffered(event))
                : BrainLine.nothing();
            // An event shape this dialect does not act on. Read, understood, nothing to say —
            // which is why it is `nothing()` and not `unreadable()`.
            default -> BrainLine.nothing();
        };
    }

    /** The tool names the init event lists, or absent when it lists none at all (no `tools` key). */
    private static Optional<List<String>> toolsOffered(JsonNode init) {
        JsonNode tools = init.path("tools");
        if (!tools.isArray()) {
            return Optional.empty();
        }
        List<String> names = new ArrayList<>();
        for (JsonNode tool : tools) {
            if (tool.isTextual()) {
                names.add(tool.asText());
            }
        }
        return Optional.of(List.copyOf(names));
    }

    /**
     * The tokens the terminal event reports for the whole run, from its {@code usage} block. Claude's
     * {@code input_tokens} EXCLUDES what it served from cache ({@code cache_read_input_tokens} and
     * {@code cache_creation_input_tokens}), so those are added to make {@code input} mean all input.
     */
    private static Optional<TokenUsage> tokensOf(JsonNode resultEvent) {
        return TokenUsage.read(resultEvent.path("usage"), "input_tokens", false, "cache_read_input_tokens", new String[] {"cache_creation_input_tokens"}, "output_tokens", null, "claude: input_tokens excludes the cached part, which is added");
    }

    private static OptionalDouble costOf(JsonNode resultEvent) {
        JsonNode cost = resultEvent.path("total_cost_usd");
        return cost.isNumber() ? OptionalDouble.of(cost.asDouble()) : OptionalDouble.empty();
    }

    /** The same brain started with this reasoning effort (the CLI's {@code --effort}), or this one unchanged when none is given (28h z96). */
    ClaudeCodeDialect withEffort(String level) {
        if (level != null && !level.isBlank()) {
            effort = level;
        }
        return this;
    }

}
