package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.access.LookupDriver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A seat says which brain it is hired as, and under what bounds (Sprint 28g S16, D37).
 *
 * <p><b>The frontmatter below is the SHIPPED text of jawata-studio's own seats</b>, copied verbatim
 * on 2026-10-08 — multi-line comments, blank tool list, quoted cron and all. It is not a fixture
 * written to match the reader: these four files are the whole population this code has to read
 * today, so a reader that cannot take them is not a reader, and a change to one of them that breaks
 * the hire path breaks here.</p>
 */
class SeatHireTest {

    /** jawata-studio/seats/pm.md, verbatim — note the FOUR-LINE comment inside the frontmatter. */
    private static final String PM = """
        ---
        name: pm
        model: claude-sonnet-5
        kind: code
        # tier justification (the product is a JUDGEMENT — is this stage done, is this instruction
        # unambiguous, may this slice have another attempt — the same family as the architect's and
        # /main's, and wrong here costs a whole stage rather than one finding. No schedule: a human's
        # message or a seat's hand-back is the trigger.)
        effort: high
        tools: [compile_workspace, get_diagnostics, search_symbols, find_references, inspect, analyze, find_quality_issue, experience]
        gates: []
        ttl_secs: 900
        max_iterations: 1
        cost_budget_usd: 2.0
        max_tool_steps: 60
        ---

        You are the PM seat.
        """;

    /** jawata-studio/seats/spec-auditor.md, verbatim — the seat whose tool list is EMPTY. */
    private static final String SPEC_AUDITOR = """
        ---
        name: spec-auditor
        model: claude-sonnet-5
        kind: text
        # tier justification (POLICY, UNMEASURED: adversarial judgment work assigned the strong tier by rule, not by a measured table — no auditing-fixture probe exists yet)
        effort: high
        tools: []
        gates: []
        ttl_secs: 600
        max_iterations: 1
        cost_budget_usd: 2.0
        max_tool_steps: 30
        ---

        You are the spec-auditor seat.
        """;

    /** jawata-studio/seats/architect.md, verbatim — the one with a quoted cron. */
    private static final String ARCHITECT = """
        ---
        name: architect
        model: claude-sonnet-5
        kind: code
        # tier justification (judgment IS the product + the small-tier protocol-adherence weakness family)
        effort: high
        schedule: "0 6 * * *"
        tools: [find_quality_issue, find_references, inspect, analyze, compile_workspace, experience, refactoring]
        gates: []
        ttl_secs: 600
        max_iterations: 1
        cost_budget_usd: 2.0
        max_tool_steps: 80
        ---

        You are the architect seat.
        """;

    /** jawata-studio/seats/test-manager.md, verbatim — the small-tier seat. */
    private static final String TEST_MANAGER = """
        ---
        name: test-manager
        model: claude-haiku-4-5
        kind: code
        # tier justification (every question this seat answers is MECHANICAL — the engine computes
        # reach, collision and mutation survival, and the seat's job is to drive the instrument and
        # report what it said.)
        effort: low
        tools: [run_tests, compile_workspace, get_diagnostics, find_references, get_call_hierarchy, inspect, experience]
        gates: []
        ttl_secs: 600
        max_iterations: 1
        cost_budget_usd: 1.0
        max_tool_steps: 60
        ---

        You are the test-manager seat.
        """;

    @Test
    @DisplayName("28h z132: the limit lines a seat file still carries limit nothing, and the rest of the seat is read")
    void aSeatsLimitLinesLimitNothing() {
        SeatHire pm = SeatHire.read(PM);

        assertAll(
            () -> assertEquals("pm", pm.seat()),
            () -> assertEquals("claude-sonnet-5", pm.model()),
            // The fixture still declares 900 s, 60 steps and $2: none of them is a limit on the hire.
            () -> assertEquals(HiredBrain.Ceilings.none(), pm.ceilings()),
            // And the tool list, in the seat's own order, which is what the dialect attaches.
            () -> assertEquals(List.of("compile_workspace", "get_diagnostics", "search_symbols",
                "find_references", "inspect", "analyze", "find_quality_issue", "experience"),
                pm.tools()));
    }

    @Test
    @DisplayName("the slash command a seat file names is read, and is null for a seat that names none")
    void theCommandTheSeatFileNamesIsReadAndKept() {
        SeatHire named = SeatHire.read(PM.replace("kind: code\n", "kind: code\n        command: refactor\n"));
        SeatHire unnamed = SeatHire.read(PM);

        assertAll(
            () -> assertEquals("refactor", named.command()),
            () -> assertNull(unnamed.command()));
    }

    @Test
    @DisplayName("a four-line prose comment above the real fields does not disturb them")
    void aCommentDoesNotDisturbTheFieldsBelowIt() {
        SeatHire pm = SeatHire.read(PM);

        // Every shipped seat carries a prose tier-justification comment, and three of its four
        // lines contain a colon.
        //
        // THIS CASE IS WEAKER THAN IT LOOKS AND SAYS SO. A mutation deleting the comment skip left
        // it GREEN, which is the finding: a comment CANNOT shadow a real field, because
        // `# model: x` splits at its own colon into the key "# model" rather than "model". So what
        // keeps the fields below intact is the `#` landing inside the key, not the skip — and an
        // earlier version of this comment claimed the opposite. The clauses below are therefore a
        // REGRESSION LOCK on reading a real seat whole, not a proof that the skip is load-bearing.
        assertAll(
            () -> assertEquals("claude-sonnet-5", pm.model(),
                "the real model survived the comment above it"),
            () -> assertEquals(8, pm.tools().size(),
                "and the real tool list did too: " + pm.tools()),
            () -> assertFalse(pm.tools().stream().anyMatch(t -> t.startsWith("#")),
                "no comment fragment arrived as a tool: " + pm.tools()));
    }

    @Test
    @DisplayName("an EMPTY tool list is empty, not a seat with one blank tool")
    void anEmptyToolListReadsAsNoTools() {
        SeatHire auditor = SeatHire.read(SPEC_AUDITOR);

        // tools: [] is how the spec-auditor says it uses none. A reader splitting "[]" naively
        // yields one empty-string tool, which would reach the CLI as a blank argument after
        // --allowedTools and ask for a tool whose name is nothing.
        assertAll(
            () -> assertEquals(List.of(), auditor.tools()),
            () -> assertEquals("spec-auditor", auditor.seat()));
    }

    @Test
    @DisplayName("all four shipped seats read, and none of them is limited")
    void everyShippedSeatReads() {
        List<SeatHire> seats = List.of(SeatHire.read(PM), SeatHire.read(SPEC_AUDITOR),
            SeatHire.read(ARCHITECT), SeatHire.read(TEST_MANAGER));

        assertAll(
            () -> assertEquals(List.of("pm", "spec-auditor", "architect", "test-manager"),
                seats.stream().map(SeatHire::seat).toList()),
            // 28h z132: no seat's file limits its hire.
            () -> assertTrue(seats.stream().allMatch(s ->
                HiredBrain.Ceilings.none().equals(s.ceilings())),
                "no seat carries a limit"),
            // Old assertion, withdrawn: allMatch brain == CLAUDE_CODE, "none of them declares a brain, and claude-code is what they all mean".
            // A missing line is no brain yet. These four fixtures name none, so none is Claude.
            () -> assertTrue(seats.stream().allMatch(s -> s.brain() == null),
                "none of them declares a brain, and a missing line is not filled in as claude-code"),
            // The architect's quoted cron sits in the same frontmatter and must not disturb the lines below it.
            () -> assertFalse(seats.get(2).tools().isEmpty()));
    }

    @Test
    @DisplayName("the brain is NOT derived from the model name, and copilot is why")
    void theBrainIsItsOwnFieldRatherThanTheModelsPrefix() {
        // THE MEASURED CASE. Running copilot on 2026-10-08 produced
        // session.auto_mode_resolved with "chosenModel":"claude-haiku-4.5" — a claude MODEL on the
        // copilot BRAIN, picked by copilot's own router. A reader deriving the brain from the
        // model's prefix would spawn `claude` for this seat and never notice.
        SeatHire copilotSeat = SeatHire.read("""
            ---
            name: router-seat
            brain: copilot
            model: claude-haiku-4.5
            ttl_secs: 600
            max_tool_steps: 20
            ---
            """);

        assertAll(
            () -> assertEquals(SeatHire.Brain.COPILOT, copilotSeat.brain(),
                "the declared brain wins over a model name that looks like another vendor's"),
            () -> assertInstanceOf(CopilotDialect.class, copilotSeat.dialect(null, List.of())),
            // And the model is NOT passed to copilot, because copilot routes its own — passing one
            // would be a flag invented rather than measured.
            () -> assertEquals("claude-haiku-4.5", copilotSeat.model(),
                "the seat's declaration is still carried, for the record"),
            () -> assertFalse(copilotSeat.dialect(null, List.of()).command("brief", List.of())
                .contains("claude-haiku-4.5"),
                "but it does not reach the argv: " + copilotSeat.dialect(null, List.of()).command("brief",
                    List.of())));
    }

    @Test
    @DisplayName("a missing or blank brain line is no brain yet, never claude-code")
    void aMissingOrBlankBrainLineIsNotClaude() {
        SeatHire missing = SeatHire.read("---\nname: developer\n---\n\nbody\n");
        SeatHire blank = SeatHire.read("---\nname: developer\nbrain:\n---\n\nbody\n");
        SeatHire spaces = SeatHire.read("---\nname: developer\nbrain:   \n---\n\nbody\n");

        assertAll(
            () -> assertNull(missing.brain(), "a missing brain line was filled in as " + missing.brain()),
            () -> assertNull(blank.brain(), "a blank brain line was filled in as " + blank.brain()),
            () -> assertNull(spaces.brain(), "a whitespace brain line was filled in as " + spaces.brain()));
    }

    @Test
    @DisplayName("a brain this product cannot start is REFUSED, never defaulted")
    void anUnknownBrainRefusesRatherThanBecomingClaude() {
        // The whole point of the default is that an ABSENT brain means claude-code. A MISSPELLED
        // one must not land in the same place: a seat hired as a brain it did not ask for is worse
        // than one that will not start, because it runs and reports success.
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
            () -> SeatHire.read("""
                ---
                name: typo-seat
                brain: cursor-agnet
                ---
                """));

        assertAll(
            () -> assertTrue(refused.getMessage().contains("cursor-agnet"),
                "it quotes what was written: " + refused.getMessage()),
            () -> assertTrue(refused.getMessage().contains("claude-code"),
                "and names what it could have meant: " + refused.getMessage()));
    }

    @Test
    @DisplayName("...while the two spellings of one brain are the same brain")
    void aBrainMayBeNamedByItsProductOrItsBinary() {
        // A seat is written by a human who will reasonably write either name. Refusing one would
        // be a rule about our vocabulary rather than about the vendor's.
        assertAll(
            () -> assertEquals(SeatHire.Brain.CURSOR,
                SeatHire.read("---\nname: a\nbrain: cursor\n---\n").brain()),
            () -> assertEquals(SeatHire.Brain.CURSOR,
                SeatHire.read("---\nname: a\nbrain: cursor-agent\n---\n").brain()),
            () -> assertEquals(SeatHire.Brain.CURSOR,
                SeatHire.read("---\nname: a\nbrain:   CURSOR  \n---\n").brain(),
                "case and space are the writer's, not a declaration"),
            () -> assertEquals(SeatHire.Brain.CLAUDE_CODE,
                SeatHire.read("---\nname: a\nbrain: claude\n---\n").brain()));
    }

    @Test
    @DisplayName("S16-6: a seat can hire the script escape hatch, and names the executable it runs")
    void aSeatCanHireAScriptByNamingIt() {
        // ScriptDialect's own javadoc says it exists so a CLI with no dialect is still hireable —
        // and until S16-6 no seat could name it, so the escape hatch was unreachable. The seat
        // file is where an executable may be named (S16-12 removed every other place).
        SeatHire seat = SeatHire.read("""
            ---
            name: fixture-seat
            brain: script
            script: /opt/brains/answer.sh
            ---
            """);

        assertAll(
            () -> assertEquals(SeatHire.Brain.SCRIPT, seat.brain()),
            () -> assertInstanceOf(ScriptDialect.class, seat.dialect(null, List.of())),
            () -> assertEquals(List.of("/opt/brains/answer.sh", "the brief"),
                seat.dialect(null, List.of()).command("the brief", List.of()),
                "the declared executable is what runs, with the prompt as its last argument"));
    }

    @Test
    @DisplayName("S16-6: a script brain with no executable, or an executable on another brain, is refused")
    void aScriptDeclarationThatCannotTakeEffectIsRefused() {
        IllegalArgumentException noExecutable = assertThrows(IllegalArgumentException.class,
            () -> SeatHire.read("---\nname: a\nbrain: script\n---\n"));
        // The S16-12 shape: a declaration the hire would IGNORE lets its writer believe they chose
        // what runs. A script named on a claude seat would be silently dropped, so it is refused.
        IllegalArgumentException ignored = assertThrows(IllegalArgumentException.class,
            () -> SeatHire.read("---\nname: a\nbrain: claude-code\nscript: /opt/x.sh\n---\n"));

        assertAll(
            () -> assertTrue(noExecutable.getMessage().contains("script:"),
                "it says which line is missing: " + noExecutable.getMessage()),
            () -> assertTrue(ignored.getMessage().contains("claude-code"),
                "and names the brain that would ignore it: " + ignored.getMessage()));
    }

    @Test
    @DisplayName("each brain gets its own dialect, and only the two that take a model are told one")
    void theDialectFollowsTheDeclaredBrain() {
        String seat = "---\nname: s\nbrain: %s\nmodel: some-model\n---\n";

        assertAll(
            () -> assertInstanceOf(ClaudeCodeDialect.class,
                SeatHire.read(seat.formatted("claude")).dialect(null, List.of())),
            () -> assertInstanceOf(CursorDialect.class,
                SeatHire.read(seat.formatted("cursor")).dialect(null, List.of())),
            () -> assertInstanceOf(CopilotDialect.class,
                SeatHire.read(seat.formatted("copilot")).dialect(null, List.of())),
            () -> assertInstanceOf(CodexDialect.class,
                SeatHire.read(seat.formatted("codex")).dialect(null, List.of())),
            // claude and cursor both accept --model; the model reaches their argv.
            () -> assertTrue(SeatHire.read(seat.formatted("claude")).dialect(null, List.of())
                .command("b", List.of()).contains("some-model")),
            () -> assertTrue(SeatHire.read(seat.formatted("cursor")).dialect(null, List.of())
                .command("b", List.of()).contains("some-model")),
            // codex's model is config, out of band — so nothing here invents a flag for it.
            () -> assertFalse(SeatHire.read(seat.formatted("codex")).dialect(null, List.of())
                .command("b", List.of()).contains("some-model")));
    }

    @Test
    @DisplayName("4.4.1: the seat's own rules are asked of the brain ahead of the brief, and its frontmatter is not")
    void theStanceIsPartOfWhatTheBrainIsAsked() {
        String asked = SeatHire.read(PM).prompt("Decide whether stage 3 is done.", List.of(), "");

        assertAll(
            () -> assertTrue(asked.startsWith("You are the PM seat."), asked),
            () -> assertTrue(asked.endsWith("Decide whether stage 3 is done."), asked),
            () -> assertFalse(asked.contains("cost_budget_usd"),
                "the frontmatter is the hire's bounds, not the brain's instructions: " + asked),
            () -> assertFalse(asked.contains("tier justification"),
                "nor its comments: " + asked));
    }

    @Test
    @DisplayName("S14 D16: the ground sits after the rules and before the brief, and a null or blank ground adds nothing")
    void theGroundSitsBetweenTheRulesAndTheBrief() {
        SeatHire seat = SeatHire.read(PM);
        String asked = seat.prompt("Do the stage.", List.of("keep it short"), "JAWATA MAP — what this code is\n  job:  a.B#c (src/a/B.java:3) — does c");

        assertAll(
            () -> assertTrue(asked.indexOf("keep it short") < asked.indexOf("## The ground you work on"), asked),
            () -> assertTrue(asked.indexOf("## The ground you work on") < asked.indexOf("src/a/B.java:3"), asked),
            () -> assertTrue(asked.indexOf("src/a/B.java:3") < asked.indexOf("## Your brief"), asked),
            () -> assertTrue(asked.endsWith("Do the stage."), asked),
            () -> assertEquals(seat.prompt("Do the stage.", List.of(), ""), seat.prompt("Do the stage.", List.of(), null),
                "a null ground is no ground"),
            () -> assertEquals(seat.prompt("Do the stage.", List.of(), ""), seat.prompt("Do the stage.", List.of(), "  \n"),
                "and so is a blank one"),
            () -> assertFalse(seat.prompt("Do the stage.", List.of(), "").contains("The ground you work on")));
    }

    @Test
    @DisplayName("S14 D16: a seat with no stance and no rules still carries its ground, before the brief")
    void aSeatWithNeitherStanceNorRulesStillCarriesItsGround() {
        String asked = SeatHire.read("---\nname: s\n---\n").prompt("the brief", List.of(), "JAWATA MAP — a.B#c (src/a/B.java:3) — does c");

        assertAll(
            () -> assertTrue(asked.contains("## The ground you work on"), asked),
            () -> assertTrue(asked.contains("src/a/B.java:3"), asked),
            () -> assertTrue(asked.indexOf("src/a/B.java:3") < asked.indexOf("## Your brief"), asked),
            () -> assertTrue(asked.endsWith("the brief"), asked));
    }

    @Test
    @DisplayName("...a seat with no rules is asked the brief alone, and an unclosed fence holds no rules")
    void noStanceMeansTheBriefAlone() {
        assertAll(
            () -> assertEquals("the brief",
                SeatHire.read("---\nname: s\n---\n").prompt("the brief", List.of(), "")),
            // What follows an opening fence that never closes is frontmatter nobody finished, not
            // rules anybody wrote — sending it would hand the brain half a settings block.
            () -> assertEquals("the brief",
                SeatHire.read("---\nname: s\nmodel: x\n").prompt("the brief", List.of(), "")));
    }

    @Test
    @DisplayName("a file with no frontmatter at all still refuses for the right reason")
    void aFileWithNoFrontmatterFailsOnItsName() {
        // An empty map rather than a throw inside the reader, so the CALLER decides which absent
        // field is fatal — and only the name and the brain are. This pins which complaint arrives.
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
            () -> SeatHire.read("You are a seat with no frontmatter.\n"));

        assertTrue(refused.getMessage().contains("no name"), refused.getMessage());
    }

    @Test
    @DisplayName("C11-6: the seat file's on/off switch is read, absent means on, and a misspelling is refused")
    void theOnOffSwitchIsReadStrictlyFromTheSeatFile() {
        // studio writes `enabled: false` under the name line when the user switches a seat off.
        String off = PM.replace("name: pm\n", "name: pm\nenabled: false\n");
        assertAll(
            () -> assertFalse(SeatHire.read(off).enabled(), "enabled: false reads as off"),
            () -> assertTrue(SeatHire.read(PM).enabled(),
                "a shipped seat with no line is on — a seat nobody switched off is on"),
            () -> assertTrue(SeatHire.read(PM.replace("name: pm\n", "name: pm\nenabled: true\n"))
                .enabled(), "and true is on"),
            () -> assertThrows(IllegalArgumentException.class,
                () -> SeatHire.read(PM.replace("name: pm\n", "name: pm\nenabled: no\n")),
                "a switch that is neither true nor false is refused, not read as on"));
    }

    /** The value after {@code --permission-mode} in the argv a seat's claude hire would start with. */
    private static String permissionModeOf(String seatMarkdown) {
        List<String> argv = SeatHire.read(seatMarkdown).dialect(null, List.of()).command("b", List.of());
        return argv.get(argv.indexOf("--permission-mode") + 1);
    }

    // 28hb-202 P4a2: theSeatDecidesWhichCodeChangingToolsTheBrainLoses, changesCodeOnABrainThatCannotCarryItIsRefused and
    // aSeatThatChangesCodeIsTheOnlyOneNotHiredReadOnly pinned the changes_code flag; the list now decides, and
    // theListDecidesWhichCodeChangingToolsAreHidden (C1), aListNamingAToolItsBrainCannotCarryIsRefused (F1),
    // theOldKeysLoadAndDecideNothing (G1) and thePermissionModeFollowsTheList (E1) pin the same behaviours through it.

    @Test
    @DisplayName("S24 R4: a seat whose list holds the experience tool is hired outside plan mode, which blocks that tool wholesale, and edits no files and is offered no built-in one")
    void aSeatListingTheExperienceToolIsNotHiredInPlanModeAndStillEditsNoFiles() {
        String governess = "---\nname: rottenmeier\nbrain: claude-code\ntools: [experience, rename_symbol]\n---\n";
        List<String> engineChanges = List.of("rename_symbol", "extract");
        assertAll(
            () -> assertEquals("manual", permissionModeOf(governess),
                "measured 2026-10-19: in plan mode every experience call was refused, reads included, "
                    + "so the seat could read none of his turns and write no rule"),
            () -> assertFalse(SeatHire.read(governess).editsFiles(),
                "reading and writing the store is not editing files"),
            () -> assertEquals(List.of("extract"), SeatHire.read(governess).toolsToHide(engineChanges),
                "a code-changing tool the list does not name is still taken away"),
            () -> assertEquals("", builtInsOf(governess), "and no built-in tool of the CLI's own is offered"),
            () -> assertEquals("plan", permissionModeOf("---\nname: pm\nbrain: claude-code\ntools: [rename_symbol]\n---\n"),
                "THE CONTROL: without the experience tool the seat is still hired in plan mode"));
    }

    /** The value after {@code --tools} in the argv a claude seat's hire starts with, given an endpoint. */
    private static String builtInsOf(String seatMarkdown) {
        List<String> argv = SeatHire.read(seatMarkdown)
            .dialect(new SelfEndpoint("http://127.0.0.1:1/mcp", "t"), List.of()).command("b", List.of());
        return argv.get(argv.indexOf("--tools") + 1);
    }

    // 28hb-202 P4a2: aSeatThatReadsFilesIsOfferedOnlyTheReadOnlyBuiltIns and readsFilesIsStrictAndRefusedWhereItCannotBeHonoured pinned the
    // reads_files flag; theBuiltInsOfferedAreTheReadersTheListNames (B1) and aListNamingAToolItsBrainCannotCarryIsRefused (F1) pin
    // the same behaviours through the list.

    @Test
    @DisplayName("S10-12: the dialect refuses a built-in that can write, so no caller can widen the offer into the editors")
    void theDialectRefusesABuiltInThatCanWrite() {
        SelfEndpoint self = new SelfEndpoint("http://127.0.0.1:1/mcp", "t");
        assertAll(
            () -> assertThrows(IllegalArgumentException.class,
                () -> new ClaudeCodeDialect("claude", 12, null, true, self, List.of(), List.of("Read", "Write"))),
            () -> assertThrows(IllegalArgumentException.class,
                () -> new ClaudeCodeDialect("claude", 12, null, true, self, List.of(), List.of("Bash"))),
            () -> assertEquals("Read,Grep",
                new ClaudeCodeDialect("claude", 12, null, true, self, List.of(), List.of("Read", "Grep"))
                    .command("b", List.of()).get(
                        new ClaudeCodeDialect("claude", 12, null, true, self, List.of(), List.of("Read", "Grep"))
                            .command("b", List.of()).indexOf("--tools") + 1)));
    }

    /** The argv a claude seat's hire would start with. */
    private static List<String> argvOf(String seatMarkdown) {
        return SeatHire.read(seatMarkdown).dialect(null, List.of()).command("b", List.of());
    }

    @Test
    @DisplayName("28h z96: a claude seat's effort line is passed to the command; a seat without one passes none")
    void aSeatsEffortReachesTheClaudeCommand() {
        List<String> low = argvOf("---\nname: tester\nbrain: claude-code\neffort: low\n---\n");
        List<String> none = argvOf("---\nname: tester\nbrain: claude-code\n---\n");

        assertAll(
            () -> assertEquals("low", low.contains("--effort") ? low.get(low.indexOf("--effort") + 1) : null, "the command: " + low),
            () -> assertFalse(none.contains("--effort"), "CONTROL: a seat with no effort line passes one: " + none));
    }

    @Test
    @DisplayName("28h z132: no hired claude seat is started with a turn limit, whether it reads files or not and whatever its file says")
    void noClaudeSeatIsGivenATurnLimit() {
        assertAll(
            () -> assertFalse(argvOf("---\nname: ux\nbrain: claude-code\ntools: [Read, Glob, Grep]\nmax_tool_steps: 60\n---\n")
                .contains("--max-turns")),
            () -> assertFalse(argvOf("---\nname: ux\nbrain: claude-code\ntools: [Read, Glob, Grep]\n---\n").contains("--max-turns")),
            () -> assertFalse(argvOf("---\nname: pm\nbrain: claude-code\nmax_tool_steps: 5\n---\n").contains("--max-turns")));
    }

    @Test
    @DisplayName("S10-12: the hire's attachment report names the built-ins it offered, and the default report still says none")
    void theAttachmentReportNamesTheBuiltInsOffered() {
        SelfEndpoint self = new SelfEndpoint("http://127.0.0.1:1/mcp", "t");
        String reading = new ClaudeCodeDialect("claude", 12, null, true, self, List.of(),
            ClaudeCodeDialect.READ_ONLY_BUILT_INS).toolAttachment().report();
        String none = new ClaudeCodeDialect("claude", 12, null, true, self, List.of()).toolAttachment().report();
        assertAll(
            () -> assertTrue(reading.contains("Read,Glob,Grep"), "the offer is named: " + reading),
            () -> assertTrue(reading.contains("Bash, Edit, Write, Agent are not"), "and what is still absent: " + reading),
            () -> assertTrue(none.contains("--tools \"\""), "the default is unchanged: " + none),
            () -> assertTrue(new ClaudeCodeDialect("claude", 12, null, true, self, List.of(),
                    ClaudeCodeDialect.READ_ONLY_BUILT_INS).writeContainment().enforcedBy().contains("Read,Glob,Grep"),
                "and so is the write containment's account"),
            // The sentence both accounts share, after the part that differs: it once bound to only
            // one branch of the choice and the default report lost it.
            () -> assertTrue(new ClaudeCodeDialect("claude", 12, null, true, self, List.of(),
                    ClaudeCodeDialect.READ_ONLY_BUILT_INS).writeContainment().enforcedBy()
                    .contains("resident's own tools stay attached"), "the reading account keeps it"),
            () -> assertTrue(new ClaudeCodeDialect("claude", 12, null, true, self, List.of())
                    .writeContainment().enforcedBy().contains("resident's own tools stay attached"),
                "and so does the default account"));
    }

    @Test
    @DisplayName("S10-13: every on/off switch in a seat file is read by the one strict reader, so a misspelling is refused for each by name")
    void everySwitchIsReadStrictlyByTheSameReader() {
        for (String key : List.of("enabled", "accepts_uncontained_writes")) {
            String seat = "---\nname: x\nbrain: claude-code\n" + key + ": yes\n---\nbody";
            IllegalArgumentException refused = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> SeatHire.read(seat), key + ": yes is not read as either answer");
            assertTrue(refused.getMessage().contains(key) && refused.getMessage().contains("expected true or false"),
                "the refusal names the key: " + refused.getMessage());
        }
        // The defaults differ and are each stated: a seat is on unless it says off, and holds no
        // other grant unless it says so.
        SeatHire bare = SeatHire.read("---\nname: x\nbrain: claude-code\n---\nbody");
        assertAll(
            () -> assertTrue(bare.enabled(), "absent enabled reads as on"),
            () -> assertFalse(bare.acceptsUncontainedWrites(), "absent accepts_uncontained_writes reads as no"),
            () -> assertTrue(SeatHire.read("---\nname: x\nbrain: claude-code\naccepts_uncontained_writes: true\n---\nb")
                .acceptsUncontainedWrites(), "and true is true"));
    }

    @Test
    @DisplayName("28h D58 (c): a seat's replace_at line sets the context size at which its hire is replaced; 512k when it says nothing, none for no limit, kept by the stored choice")
    void theReplaceAtLineSetsTheLimit() {
        String seat = "---\nname: x\nbrain: claude-code\n%s---\nbody";
        java.util.function.Function<String, Long> at = line -> SeatHire.read(String.format(seat, line)).replaceAtTokens();

        assertAll(
            () -> assertEquals(512_000L, at.apply(""), "no line"),
            () -> assertEquals(256_000L, at.apply("replace_at: 256k\n")),
            () -> assertEquals(768_000L, at.apply("replace_at: 768k\n")),
            () -> assertEquals(0L, at.apply("replace_at: none\n"), "no limit"),
            () -> assertThrows(IllegalArgumentException.class, () -> at.apply("replace_at: 128k\n"), "below the smallest size"),
            () -> assertEquals(256_000L, SeatHire.read(String.format(seat, "replace_at: 256k\n"))
                .apply(SeatHire.Brain.CLAUDE_CODE, "m", "m").replaceAtTokens(), "the stored choice dropped the limit"));
    }

    @Test
    @DisplayName("28h-bugfixes D3: a program's description says whether a compaction size can take effect, and gives the variable only to the one that takes it")
    void theProgramsDescriptionSaysWhetherACompactionSizeTakesEffect() {
        assertAll(
            () -> assertTrue(SeatHire.Brain.CLAUDE_CODE.takesACompactionSize()),
            () -> assertEquals(Map.of("CLAUDE_CODE_AUTO_COMPACT_WINDOW", "256000"), SeatHire.Brain.CLAUDE_CODE.compactionAt(256_000L)),
            () -> assertEquals(Map.of(), SeatHire.Brain.CLAUDE_CODE.compactionAt(0L), "none is no size"),
            () -> assertEquals(java.util.List.of(), SeatHire.Brain.programs().stream().filter(brain -> brain != SeatHire.Brain.CLAUDE_CODE)
                .filter(SeatHire.Brain::takesACompactionSize).toList(), "a program described as taking a size nobody measured"),
            () -> assertEquals(Map.of(), SeatHire.Brain.CURSOR.compactionAt(256_000L), "a program that takes none was given one"));
    }

    @Test
    @DisplayName("28hb-202 P4a1 A1: a seat whose list holds no editor edits no files, and its program's own editors are withheld")
    void aSeatWithoutAnEditorInItsListGetsNoEditor() {
        SeatHire seat = SeatHire.read("---\nname: r\ntools: [search_symbols, rename_symbol]\n---\n");
        assertAll(
            () -> assertFalse(seat.editsFiles()),
            () -> assertEquals(AcpBrainSession.OwnTools.WITHHELD, HiredRun.ownToolsFor(seat.editsFiles())));
    }

    @Test
    @DisplayName("28hb-202 P4a1 A2: a seat whose list holds Edit edits files, and its program's own editors are kept")
    void aSeatWithEditInItsListKeepsItsEditors() {
        SeatHire seat = SeatHire.read("---\nname: w\ntools: [search_symbols, Edit]\n---\n");
        assertAll(
            () -> assertTrue(seat.editsFiles()),
            () -> assertEquals(AcpBrainSession.OwnTools.KEPT, HiredRun.ownToolsFor(seat.editsFiles())));
    }

    @Test
    @DisplayName("28hb-202 P4a1 A3: the editors category in a list gives the four editors beside the other names, and the readers category gives no editor")
    void aCategoryOfEditorsInTheListGivesTheEditors() {
        SeatHire editors = SeatHire.read("---\nname: w\ntools: [@editors, inspect]\n---\n");
        SeatHire readers = SeatHire.read("---\nname: r\ntools: [@readers]\n---\n");
        assertAll(
            () -> assertTrue(editors.editsFiles()),
            () -> assertEquals(java.util.Set.of("Edit", "MultiEdit", "NotebookEdit", "Write", "inspect"), java.util.Set.copyOf(editors.tools())),
            () -> assertEquals(5, editors.tools().size()),
            () -> assertFalse(readers.editsFiles()),
            () -> assertEquals(List.of("Read", "Glob", "Grep"), readers.tools()));
    }

    @Test
    @DisplayName("28hb-202 P4a1 B: an unknown category in a seat's tools is refused by name")
    void anUnknownCategoryInTheToolsIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
            () -> SeatHire.read("---\nname: s\ntools: [@nope]\n---\n"));
        assertEquals("unknown category @nope", refused.getMessage());
    }

    @Test
    @DisplayName("28hb-202 P4a1 C: the category table reaches exactly the seats that name it, and a changed table changes only them")
    void theCategoryTableReachesExactlyTheSeatsNamingIt() {
        SeatCategories two = SeatCategories.of(Map.of("coders", List.of("a", "b"), "viewers", List.of("v")));
        SeatCategories three = SeatCategories.of(Map.of("coders", List.of("a", "b", "c"), "viewers", List.of("v")));
        String one = "---\nname: one\ntools: [@coders]\n---\n";
        String withX = "---\nname: two\ntools: [@coders, x]\n---\n";
        String viewers = "---\nname: three\ntools: [@viewers]\n---\n";
        assertAll(
            () -> assertEquals(List.of("a", "b"), SeatHire.read(one, two).tools()),
            () -> assertEquals(List.of("a", "b", "x"), SeatHire.read(withX, two).tools()),
            () -> assertEquals(List.of("v"), SeatHire.read(viewers, two).tools()),
            () -> assertEquals(List.of("a", "b", "c"), SeatHire.read(one, three).tools()),
            () -> assertEquals(List.of("a", "b", "c", "x"), SeatHire.read(withX, three).tools()),
            () -> assertEquals(List.of("v"), SeatHire.read(viewers, three).tools()));
    }

    @Test
    @DisplayName("28hb-202 P4a2 B1: the built-ins a claude hire is offered are the readers its tool list names, in reader order, and never an editor")
    void theBuiltInsOfferedAreTheReadersTheListNames() {
        String head = "---\nname: s\nbrain: claude-code\ntools: [";
        assertAll(
            () -> assertEquals("Read,Glob,Grep", builtInsOf(head + "Read, Glob, Grep]\n---\n")),
            () -> assertEquals("Read,Glob,Grep", builtInsOf(head + "@readers]\n---\n")),
            () -> assertEquals("Glob", builtInsOf(head + "Glob]\n---\n")),
            () -> assertEquals("", builtInsOf(head + "search_symbols]\n---\n")),
            () -> assertEquals("", builtInsOf(head + "Edit]\n---\n"), "an editor is never offered through --tools"));
    }

    @Test
    @DisplayName("28hb-202 P4a2 C1: a seat's list shows the engine code-changing tools it names and hides the rest")
    void theListDecidesWhichCodeChangingToolsAreHidden() {
        List<String> engineChanges = List.of("extract", "format", "rename_symbol");
        assertAll(
            () -> assertEquals(List.of("extract", "format"),
                SeatHire.read("---\nname: r\ntools: [search_symbols, rename_symbol]\n---\n").toolsToHide(engineChanges),
                "a named tool is shown, also for a seat with no editor"),
            () -> assertEquals(List.of("extract", "format", "rename_symbol"),
                SeatHire.read("---\nname: r\ntools: [search_symbols]\n---\n").toolsToHide(engineChanges)),
            () -> assertEquals(List.of("extract", "format"),
                SeatHire.read("---\nname: r\ntools: [Edit, rename_symbol]\n---\n").toolsToHide(engineChanges)));
    }

    @Test
    @DisplayName("28hb-202 P4a2 D1: the lookup rule is in the prompt of a seat whose list holds an editor and not in the prompt of one whose list holds only engine tools")
    void theLookupRuleFollowsTheEditorInTheList() {
        String withEdit = SeatHire.read("---\nname: w\ntools: [search_symbols, Edit]\n---\n").prompt("brief", List.of(), "");
        String without = SeatHire.read("---\nname: r\ntools: [search_symbols]\n---\n").prompt("brief", List.of(), "");
        assertAll(
            () -> assertTrue(withEdit.contains("## How you look things up\n\n" + LookupDriver.RULE), withEdit),
            () -> assertFalse(without.contains("## How you look things up"), without),
            () -> assertEquals("brief", without));
    }

    @Test
    @DisplayName("28hb-202 P4a2 E1: a claude hire is in plan mode unless its list holds an own editor or the experience tool")
    void thePermissionModeFollowsTheList() {
        String head = "---\nname: s\nbrain: claude-code\ntools: [";
        assertAll(
            () -> assertEquals("plan", permissionModeOf(head + "search_symbols, rename_symbol]\n---\n")),
            () -> assertEquals("manual", permissionModeOf(head + "search_symbols, Write]\n---\n")),
            () -> assertEquals("manual", permissionModeOf(head + "experience]\n---\n")),
            () -> assertFalse(SeatHire.read(head + "experience]\n---\n").editsFiles(), "the experience tool grants no editor"),
            () -> assertEquals("manual", permissionModeOf(head + "@editors]\n---\n")));
    }

    @Test
    @DisplayName("28hb-202 P4a2 F1: a list that names a tool its brain's dialect cannot carry is refused in one sentence, at read and at apply")
    void aListNamingAToolItsBrainCannotCarryIsRefused() {
        String sentence = "seat lists %s on brain %s, whose dialect cannot carry it";
        assertAll(
            () -> assertEquals(sentence.formatted("Edit", "codex"), assertThrows(IllegalArgumentException.class,
                () -> SeatHire.read("---\nname: s\nbrain: codex\ntools: [Edit]\n---\n")).getMessage()),
            () -> assertEquals(sentence.formatted("Edit", "copilot"), assertThrows(IllegalArgumentException.class,
                () -> SeatHire.read("---\nname: s\nbrain: copilot\ntools: [Edit]\n---\n")).getMessage()),
            () -> assertEquals(sentence.formatted("Edit", "antigravity"), assertThrows(IllegalArgumentException.class,
                () -> SeatHire.read("---\nname: s\nbrain: antigravity\ntools: [Edit]\n---\n")).getMessage()),
            () -> assertEquals(sentence.formatted("Edit", "script"), assertThrows(IllegalArgumentException.class,
                () -> SeatHire.read("---\nname: s\nbrain: script\nscript: /bin/true\ntools: [Edit]\n---\n")).getMessage()),
            () -> assertEquals(sentence.formatted("Read", "cursor"), assertThrows(IllegalArgumentException.class,
                () -> SeatHire.read("---\nname: s\nbrain: cursor\ntools: [Read]\n---\n")).getMessage()),
            () -> assertEquals(List.of("Edit", "Read"), SeatHire.read("---\nname: s\nbrain: claude-code\ntools: [Edit, Read]\n---\n").tools()),
            () -> assertEquals(List.of("Edit"), SeatHire.read("---\nname: s\nbrain: cursor\ntools: [Edit]\n---\n").tools()),
            () -> assertEquals(List.of("Edit"), SeatHire.read("---\nname: s\ntools: [Edit]\n---\n").tools()),
            () -> assertEquals(sentence.formatted("Write", "copilot"), assertThrows(IllegalArgumentException.class,
                () -> SeatHire.read("---\nname: s\ntools: [Write]\n---\n").apply(SeatHire.Brain.COPILOT, "m", "m")).getMessage()));
    }

    @Test
    @DisplayName("28hb-202 P4a2 G1: the keys kind, changes_code, reads_files and writes_store are no longer read, so a seat file still carrying them loads and they decide nothing")
    void theOldKeysLoadAndDecideNothing() {
        SeatHire carrying = SeatHire.read("---\nname: s\nkind: text\nchanges_code: yes\nreads_files: maybe\nwrites_store: 1\n---\n");
        SeatHire onCodex = SeatHire.read("---\nname: s\nbrain: codex\nchanges_code: true\n---\n");
        assertAll(
            () -> assertEquals("s", SeatHire.read("---\nname: s\n---\n").seat()),
            () -> assertEquals("s", carrying.seat()),
            () -> assertFalse(carrying.editsFiles()),
            () -> assertEquals("s", onCodex.seat()),
            () -> assertFalse(onCodex.editsFiles(), "the flag decides nothing"));
    }

    @Test
    @DisplayName("28h-bugfixes D3: a hire is started with no compaction size of its own, so it is replaced at its replacement size and never compacts below it")
    void aHireIsStartedWithNoCompactionSize() throws java.io.IOException {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("jawata-hire-env-");
        try {
            AcpBrainSession.Program claude = new AcpBrainSession.Program(java.util.List.of("claude-agent-acp"), Map.of());
            assertEquals(null, AcpBrainSession.Conversation.environmentOf(HireSite.in(dir), claude).get("CLAUDE_CODE_AUTO_COMPACT_WINDOW"));
        } finally {
            java.nio.file.Files.delete(dir);
        }
    }
}
