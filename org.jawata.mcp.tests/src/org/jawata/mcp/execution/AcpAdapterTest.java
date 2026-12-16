package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes Stage 2d (C26-17): the rules that belong to one program live in that program's adapter, and the session asks the adapter
 * by the brain id its program carries. Each test reads one rule from the adapter of the program that has it, and shows that the other
 * programs' adapters, and the neutral one for an id nobody knows, do not apply it.
 */
class AcpAdapterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> OTHERS = List.of("cursor", "antigravity", "codex", "copilot", "some-unknown-brain");

    /** The adapter of the program a brain id names, and the neutral adapter for any other id, as the session asks for it. */
    private static AcpAdapter adapterOf(String brain) {
        return SeatHire.Brain.named(brain).map(SeatHire.Brain::adapter).orElse(AcpAdapter.NEUTRAL);
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(item -> out.add(item.asText()));
        return out;
    }

    private static ObjectNode optionsOf(String brain, AcpBrainSession.OwnTools ownTools) {
        ObjectNode params = JSON.createObjectNode();
        adapterOf(brain).sessionOptions(params, ownTools);
        return params;
    }

    @Test
    @DisplayName("Claude's adapter answers the session options its program takes: its own settings only, no bypass, and the own tools left out as the session withholds them")
    void claudesAdapterAnswersItsSessionOptions() {
        JsonNode kept = optionsOf("claude-code", AcpBrainSession.OwnTools.KEPT).path("_meta").path("claudeCode").path("options");
        assertTrue(kept.path("strictMcpConfig").asBoolean(false), "strictMcpConfig is not set");
        assertEquals(List.of("user"), texts(kept.path("settingSources")));
        assertTrue(kept.has("allowDangerouslySkipPermissions") && !kept.path("allowDangerouslySkipPermissions").asBoolean(true));
        assertEquals(AcpBrainSession.OWN_SHELL, texts(kept.path("disallowedTools")), "a kept brain has only its shell disallowed");

        JsonNode withheld = optionsOf("claude-code", AcpBrainSession.OwnTools.WITHHELD).path("_meta").path("claudeCode").path("options");
        assertEquals(AcpBrainSession.OWN_WRITERS, texts(withheld.path("disallowedTools")), "a withheld brain has its editors and shell disallowed");
        assertTrue(withheld.path("strictMcpConfig").asBoolean(false));
    }

    @Test
    @DisplayName("the other four programs and an unknown id carry no claudeCode block in their session options")
    void theOtherAdaptersAddNoClaudeOptions() {
        for (String brain : OTHERS) {
            for (AcpBrainSession.OwnTools own : AcpBrainSession.OwnTools.values()) {
                ObjectNode params = optionsOf(brain, own);
                assertTrue(params.path("_meta").path("claudeCode").isMissingNode(), brain + " " + own + " carries a claudeCode block: " + params);
            }
        }
    }

    @Test
    @DisplayName("28h-bugfixes 2e W5: Claude's adapter asks a hire's session to list no skill, to load no CLAUDE.md file and no memory file, and "
        + "leaves the options every session carries as they are; the other programs' adapters add nothing for a hire")
    void claudesAdapterCutsTheSkillListingAndTheInstructionFilesForAHire() {
        ObjectNode params = optionsOf("claude-code", AcpBrainSession.OwnTools.KEPT);
        adapterOf("claude-code").hireOptions(params);
        JsonNode options = params.path("_meta").path("claudeCode").path("options");

        assertTrue(options.path("skills").isArray() && options.path("skills").isEmpty(), "THE CLAIM: a hire is not asked to list no skill: " + options);
        assertEquals(List.of("**/CLAUDE.md"), texts(options.path("settings").path("claudeMdExcludes")), "a hire still loads CLAUDE.md files: " + options);
        assertTrue(options.path("settings").has("autoMemoryEnabled") && !options.path("settings").path("autoMemoryEnabled").asBoolean(true),
            "a hire still loads the memory file: " + options);
        // what carries the guard: the person's own settings stay the one source, and nothing of the options every session has is lost
        assertEquals(List.of("user"), texts(options.path("settingSources")), "the person's settings, with the guard hooks, are no longer loaded");
        assertTrue(options.path("strictMcpConfig").asBoolean(false), "strictMcpConfig was lost");
        assertEquals(AcpBrainSession.OWN_SHELL, texts(options.path("disallowedTools")), "the withheld tools were lost");
        assertFalse(options.path("settings").has("hooks") || options.path("settings").has("permissions"),
            "the hire's own settings layer touches the hooks or the permissions, which are the person's: " + options);

        for (String brain : OTHERS) {
            ObjectNode others = optionsOf(brain, AcpBrainSession.OwnTools.KEPT);
            String before = others.toString();
            adapterOf(brain).hireOptions(others);
            assertEquals(before, others.toString(), brain + " adds options for a hire");
        }
    }

    @Test
    @DisplayName("28h-bugfixes 2e W7 (row 28hb-260): Copilot's adapter names its program's switch against instruction files for a hire's start; "
        + "Claude's, which has session options for it, and the other programs' adapters name none")
    void copilotsAdapterNamesItsSwitchForAHire() {
        assertEquals(List.of("--no-custom-instructions"), adapterOf("copilot").hireSwitches(), "Copilot's adapter names no switch for a hire");
        for (String brain : List.of("claude-code", "cursor", "codex", "antigravity", "a-brain-nobody-knows")) {
            assertEquals(List.of(), adapterOf(brain).hireSwitches(), brain + " names a start switch for a hire");
        }
        assertTrue(HireSwitches.lists("      --no-custom-instructions\n          Disable loading", "--no-custom-instructions"));
        assertFalse(HireSwitches.lists("  --no-custom-instructions-file <path>", "--no-custom-instructions"), "a longer switch that begins like it");
        assertFalse(HireSwitches.lists("", "--no-custom-instructions"), "a program that printed no help");
    }

    @Test
    @DisplayName("a Claude call is named by _meta.claudeCode.toolName for its editor, its shell and its reader, and the other programs keep the name they were given")
    void aClaudeCallIsNamedByItsMeta() throws Exception {
        JsonNode editor = json("{\"sessionUpdate\":\"tool_call\",\"kind\":\"edit\",\"title\":\"Preparing file\",\"_meta\":{\"claudeCode\":{\"toolName\":\"Write\"}}}");
        JsonNode shell = json("{\"sessionUpdate\":\"tool_call\",\"kind\":\"execute\",\"title\":\"ls -la\",\"_meta\":{\"claudeCode\":{\"toolName\":\"Bash\"}}}");
        JsonNode reader = json("{\"sessionUpdate\":\"tool_call\",\"kind\":\"read\",\"title\":\"Read File\",\"_meta\":{\"claudeCode\":{\"toolName\":\"Read\"}}}");
        AcpAdapter claude = adapterOf("claude-code");
        assertEquals("Write", claude.openedCallName(editor, "Preparing file"));
        assertEquals("Bash", claude.openedCallName(shell, "ls -la"));
        assertEquals("Read", claude.openedCallName(reader, "Read File"));
        for (String brain : OTHERS) {
            assertEquals("Preparing file", adapterOf(brain).openedCallName(editor, "Preparing file"), brain);
            assertEquals("ls -la", adapterOf(brain).openedCallName(shell, "ls -la"), brain);
            assertEquals("Read File", adapterOf(brain).openedCallName(reader, "Read File"), brain);
        }
    }

    @Test
    @DisplayName("a Cursor call is named by providerIdentifier and toolName in a later update, as mcp__server__tool, and no other adapter reads that form")
    void aCursorCallIsNamedByItsProvider() throws Exception {
        JsonNode update = json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\",\"rawInput\":{\"providerIdentifier\":\"jawata\",\"toolName\":\"health_check\",\"args\":{\"a\":1}}}");
        Optional<ToolCall> call = adapterOf("cursor").callOfUpdate(update);
        assertTrue(call.isPresent(), "Cursor's call was not read");
        assertEquals("mcp__jawata__health_check", call.get().name());
        assertEquals(json("{\"a\":1}"), call.get().arguments());
        for (String brain : List.of("claude-code", "antigravity", "codex", "copilot", "some-unknown-brain")) {
            assertTrue(adapterOf(brain).callOfUpdate(update).isEmpty(), brain + " read Cursor's form");
        }
    }

    @Test
    @DisplayName("an Antigravity call is named by ServerName and ToolName in its input, or by its Run mcp_ title, as mcp__server__tool, and no other adapter reads either form")
    void anAntigravityCallIsNamedByItsInputOrItsTitle() throws Exception {
        ToolCall byInput = new ToolCall("MCP Tool experience",
            json("{\"Arguments\":{\"kind\":\"stats\"},\"ServerName\":\"jawata-javata-dev\",\"ToolName\":\"experience\"}"));
        ToolCall byTitle = new ToolCall("Run mcp_jawata-javata-dev_find_references", json("{}"));
        AcpAdapter antigravity = adapterOf("antigravity");
        assertEquals("mcp__jawata-javata-dev__experience", antigravity.callSpelledByProgram(byInput).name());
        assertEquals(json("{\"kind\":\"stats\"}"), antigravity.callSpelledByProgram(byInput).arguments(), "the call's arguments are the Arguments of its input");
        assertEquals("mcp__jawata-javata-dev__find_references", antigravity.callSpelledByProgram(byTitle).name());
        for (String brain : List.of("claude-code", "cursor", "codex", "copilot", "some-unknown-brain")) {
            assertEquals(byInput, adapterOf(brain).callSpelledByProgram(byInput), brain + " read Antigravity's input");
            assertEquals(byTitle, adapterOf(brain).callSpelledByProgram(byTitle), brain + " read Antigravity's title");
        }
    }

    @Test
    @DisplayName("only Claude's adapter reports a compaction beginning and ending; the other four report none for the same updates")
    void onlyClaudeReportsACompaction() throws Exception {
        JsonNode began = json("{\"sessionUpdate\":\"tool_call\",\"status\":\"in_progress\",\"_meta\":{\"claudeCode\":{\"toolName\":\"compact\"}}}");
        JsonNode ended = json("{\"sessionUpdate\":\"tool_call_update\",\"status\":\"completed\",\"_meta\":{\"claudeCode\":{\"toolName\":\"compact\"}}}");
        assertEquals(Optional.of(true), adapterOf("claude-code").compactionIn(began));
        assertEquals(Optional.of(false), adapterOf("claude-code").compactionIn(ended));
        for (String brain : OTHERS) {
            assertEquals(Optional.empty(), adapterOf(brain).compactionIn(began), brain);
            assertEquals(Optional.empty(), adapterOf(brain).compactionIn(ended), brain);
        }
    }

    @Test
    @DisplayName("Claude's adapter reads its own session name from a session_info_update; the other four read none from the same update, and Claude reads none from any other update")
    void onlyClaudeReadsItsOwnSessionName() throws Exception {
        JsonNode named = json("{\"sessionUpdate\":\"session_info_update\",\"title\":\"Analyze latency\",\"updatedAt\":\"2026-10-18T21:45:51.060Z\"}");
        JsonNode untitled = json("{\"sessionUpdate\":\"session_info_update\",\"updatedAt\":\"2026-10-18T21:45:51.060Z\"}");
        JsonNode other = json("{\"sessionUpdate\":\"agent_message_chunk\",\"title\":\"Analyze latency\"}");
        assertEquals(Optional.of("Analyze latency"), adapterOf("claude-code").sessionTitleIn(named));
        assertEquals(Optional.empty(), adapterOf("claude-code").sessionTitleIn(untitled));
        assertEquals(Optional.empty(), adapterOf("claude-code").sessionTitleIn(other));
        for (String brain : OTHERS) {
            assertEquals(Optional.empty(), adapterOf(brain).sessionTitleIn(named), brain);
        }
    }

    @Test
    @DisplayName("Cursor's and Antigravity's adapters each read their own title of the resident's tool, and a tool of another server is never taken for the resident")
    void eachAdapterReadsItsOwnResidentTitle() throws Exception {
        assertEquals("health_check", adapterOf("cursor").residentToolIn("jawata-health_check: health_check"));
        assertNull(adapterOf("cursor").residentToolIn("Run mcp_jawata-javata-dev_experience"), "Cursor's adapter read Antigravity's title");
        assertNull(adapterOf("cursor").residentToolIn("other-inspect: inspect"), "a tool of another server was taken for ours");
        assertEquals("find_references", adapterOf("antigravity").residentToolIn("Run mcp_jawata_find_references"));
        assertNull(adapterOf("antigravity").residentToolIn("jawata-health_check: health_check"), "Antigravity's adapter read Cursor's title");
        assertNull(adapterOf("antigravity").residentToolIn("Run mcp_fake_experience"), "a foreign server's tool was taken for ours");

        JsonNode own = json("{\"ServerName\":\"jawata-javata-dev\",\"ToolName\":\"experience\",\"Arguments\":{}}");
        JsonNode foreign = json("{\"ServerName\":\"someone-else\",\"ToolName\":\"experience\"}");
        assertEquals("experience", adapterOf("antigravity").residentToolOf(own));
        assertNull(adapterOf("antigravity").residentToolOf(foreign));
        for (String brain : List.of("claude-code", "cursor", "codex", "copilot", "some-unknown-brain")) {
            assertNull(adapterOf(brain).residentToolOf(own), brain + " read Antigravity's raw input");
        }
    }

    @Test
    @DisplayName("the model value of a display name: \"Haiku 5.5\" is \"haiku\" for claude-code, and a Cursor display name is passed as it is")
    void theModelValueOfADisplayName() {
        assertEquals("haiku", adapterOf("claude-code").commandLineModel("Haiku 5.5"));
        assertEquals("haiku", adapterOf("Claude-Code").commandLineModel("Haiku 5.5"), "the brain id is read ignoring case");
        assertEquals("sonnet", adapterOf("claude-code").commandLineModel("sonnet"));
        assertEquals("GPT 5.5 Fast", adapterOf("cursor").commandLineModel("GPT 5.5 Fast"));
        assertEquals("Haiku 5.5", adapterOf("some-unknown-brain").commandLineModel("Haiku 5.5"));
        assertEquals("haiku", AcpBrainSession.commandLineModelIn("{}", "claude-code", "Haiku 5.5"));
        assertEquals("Haiku 5.5", AcpBrainSession.commandLineModelIn("{}", "cursor", "Haiku 5.5"));
    }

    @Test
    @DisplayName("the usage report's note names Claude's adapter only in Claude's adapter")
    void theUsageNoteNamesClaudesAdapterOnlyInClaudes() {
        assertTrue(adapterOf("claude-code").usageNote().contains("Claude's adapter"));
        for (String brain : OTHERS) {
            assertFalse(adapterOf(brain).usageNote().contains("Claude"), brain);
        }
    }

    @Test
    @DisplayName("only the programs the studio installs the hook guard for carry it: claude-code and antigravity; cursor, codex, copilot and the neutral adapter do not (FX-E4)")
    void onlyTheProgramsWithTheHookGuardCarryIt() {
        assertTrue(adapterOf("claude-code").carriesHookGuard(), "claude-code");
        assertTrue(adapterOf("antigravity").carriesHookGuard(), "antigravity");
        assertFalse(adapterOf("cursor").carriesHookGuard(), "cursor");
        assertFalse(adapterOf("codex").carriesHookGuard(), "codex");
        assertFalse(adapterOf("copilot").carriesHookGuard(), "copilot");
        assertFalse(AcpAdapter.NEUTRAL.carriesHookGuard(), "the neutral adapter asks");
        assertFalse(adapterOf("some-unknown-brain").carriesHookGuard(), "an unknown id gets the neutral adapter");
    }

    @Test
    @DisplayName("the lookup answers each program's own adapter by its brain id, and a neutral one for any other id")
    void theLookupAnswersEachProgramsAdapter() {
        for (String brain : List.of("claude-code", "cursor", "antigravity", "codex", "copilot")) {
            assertEquals(brain, adapterOf(brain).brain());
        }
        assertEquals("", adapterOf("some-unknown-brain").brain(), "an unknown id gets the neutral adapter");
        assertEquals("", adapterOf(null).brain());
    }

    @Test
    @DisplayName("each brain holds its program's adapter, which names the program's id, and the script brain holds the neutral adapter (28h-bugfixes 2d, F1 M1)")
    void everyBrainHoldsItsProgramsAdapter() {
        assertEquals("claude-code", SeatHire.Brain.CLAUDE_CODE.adapter().brain());
        assertEquals("cursor", SeatHire.Brain.CURSOR.adapter().brain());
        assertEquals("antigravity", SeatHire.Brain.ANTIGRAVITY.adapter().brain());
        assertEquals("codex", SeatHire.Brain.CODEX.adapter().brain());
        assertEquals("copilot", SeatHire.Brain.COPILOT.adapter().brain());
        assertSame(AcpAdapter.NEUTRAL, SeatHire.Brain.SCRIPT.adapter());
        for (SeatHire.Brain program : SeatHire.Brain.programs()) {
            assertSame(AcpAdapter.known().stream().filter(known -> known.brain().equals(program.adapter().brain())).findFirst().orElseThrow(),
                program.adapter(), program + " holds an adapter that is not the one the known list holds");
        }
    }

    @Test
    @DisplayName("a session program built for each program id asks that program's adapter, and a program of an unknown id the neutral one")
    void aSessionProgramAsksItsProgramsAdapter() {
        for (SeatHire.Brain program : SeatHire.Brain.programs()) {
            assertSame(program.adapter(), new AcpBrainSession.Program(List.of(), java.util.Map.of(), program.adapter().brain()).adapter(), program.toString());
        }
        assertSame(AcpAdapter.NEUTRAL, new AcpBrainSession.Program(List.of(), java.util.Map.of(), "some-unknown-brain").adapter());
        assertSame(AcpAdapter.NEUTRAL, new AcpBrainSession.Program(List.of(), java.util.Map.of()).adapter());
    }

    @Test
    @DisplayName("AcpBrainSession names no program in its source: it holds none of claudeCode, Run mcp_, providerIdentifier, ServerName, \"claude-code\"")
    void theSessionNamesNoProgram() throws Exception {
        Path root = null;
        for (Path candidate = Path.of("").toAbsolutePath(); candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve("org.jawata.mcp/src"))) {
                root = candidate;
                break;
            }
        }
        assumeTrue(root != null, "sources are not present in this run: the rule that the session names no program is UNPROVEN here, not passing");
        String source = Files.readString(root.resolve("org.jawata.mcp/src/org/jawata/mcp/execution/AcpBrainSession.java"), StandardCharsets.UTF_8);
        for (String spelling : List.of("claudeCode", "Run mcp_", "providerIdentifier", "ServerName", "\"claude-code\"")) {
            assertFalse(source.contains(spelling), "AcpBrainSession.java still names a program's spelling: " + spelling);
        }
        for (String adapter : List.of("ClaudeCodeAcpAdapter", "CursorAcpAdapter", "AntigravityAcpAdapter", "CodexAcpAdapter", "CopilotAcpAdapter")) {
            assertFalse(source.contains(adapter), "AcpBrainSession.java names the adapter class " + adapter + ", it may name only AcpAdapter");
        }
    }

    @Test
    @DisplayName("Claude's adapter carries exactly one command of its own, compact, with a description (row 28hb-286)")
    void claudesAdapterCarriesTheCompactCommand() {
        List<AdapterCommand> commands = adapterOf("claude-code").ownCommands();
        assertEquals(1, commands.size(), "Claude's adapter carries " + commands);
        assertEquals("compact", commands.get(0).name());
        assertFalse(commands.get(0).description().isBlank(), "compact has no description");
    }

    @Test
    @DisplayName("the adapters of Cursor, Codex, Copilot and Antigravity carry no command of their own, and so does the neutral one (row 28hb-286)")
    void theOtherAdaptersCarryNoCommandOfTheirOwn() {
        for (String brain : List.of("cursor", "codex", "copilot", "antigravity")) {
            assertTrue(adapterOf(brain).ownCommands().isEmpty(), brain + " carries " + adapterOf(brain).ownCommands());
        }
        assertTrue(AcpAdapter.NEUTRAL.ownCommands().isEmpty());
    }
}
