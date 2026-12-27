package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.jawata.mcp.execution.ProgramRoleTable.Cell;
import org.jawata.mcp.execution.ProgramRoleTable.Role;
import org.jawata.mcp.execution.ProgramRoleTable.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes Stage 2d, step 3: the table program x role is generated from the adapters and from what each program can carry, and the
 * rendered table is pinned whole. Each line of the golden text below was read against its source: the five adapters' writeContainment
 * sentences, {@code Brain.Can} in {@code SeatHire}, the refusal of {@code SeatHire} and the sentence of {@code SeatWriteWarning}.
 */
class ProgramRoleTableTest {

    /** The tail the Claude Code adapter puts on every sentence of a hire that has the resident attached. */
    private static final String CLAUDE_TAIL = " The resident's own tools stay attached and some of them change code; those are governed by the hirer's tool list"
        + " and the record's code-change count, not by this bound";

    private static final String WARNING_TAIL = "; the hire runs all the same, and the files it changed are listed in changedFiles";

    private static final String GOLDEN = String.join("\n",
        "claude-code | writer | RUN | the hire runs: writes NOT bounded: --permission-mode manual, by explicit request: writes are not blocked for this hire."
            + " The CLI's OWN editors (Edit, Write, NotebookEdit) are not offered (--tools), but the resident's tools stay attached and some of them"
            + " change code; those are governed by the hirer's tool list and the record's code-change count",
        "claude-code | reader | RUN | the hire runs: writes REFUSED by a mechanism: --tools \"Read\": the CLI's own tools offered are the read-only ones named,"
            + " so its OWN editors (Edit, Write, NotebookEdit) and Bash are not offered and there is nothing to refuse." + CLAUDE_TAIL,
        "claude-code | must-not-write | RUN | the hire runs: writes REFUSED by a mechanism: --tools \"\": the CLI's OWN editors (Edit, Write, NotebookEdit)"
            + " are not offered to the brain, so there is nothing to refuse." + CLAUDE_TAIL,
        "codex | writer | REFUSED | seat lists Edit on brain codex, whose dialect cannot carry it",
        "codex | reader | REFUSED | seat lists Read on brain codex, whose dialect cannot carry it",
        "codex | must-not-write | RUN | the hire runs: writes REFUSED by a mechanism: --sandbox read-only: the CLI's own sandbox, observed rejecting an"
            + " attempted apply_patch",
        "cursor | writer | RUN | the hire runs: writes NOT bounded: --mode plan is not passed, by explicit request: writes and shell commands are"
            + " permitted in the working directory",
        "cursor | reader | REFUSED | seat lists Read on brain cursor, whose dialect cannot carry it",
        "cursor | must-not-write | WARNED | seat must-not-write must not write, and on the brain cursor writes held only by an INSTRUCTION to the model:"
            + " --mode plan — an instruction the model carries out, not a refusal: breached in 5 of 15 measured runs; --sandbox enabled, also sent,"
            + " added no write bound (ten of ten runs wrote with --mode plan omitted)" + WARNING_TAIL,
        "copilot | writer | REFUSED | seat lists Edit on brain copilot, whose dialect cannot carry it",
        "copilot | reader | REFUSED | seat lists Read on brain copilot, whose dialect cannot carry it",
        "copilot | must-not-write | RUN | the hire runs: writes REFUSED by a mechanism: the CLI's own headless default denial of write (measured:"
            + " permission_denied in 6 of 6 runs, and in a control with and without this hire's --deny-tool flags neither wrote — so the flags state"
            + " the intent rather than create the bound)",
        "antigravity | writer | RUN | the hire runs: writes REFUSED by a mechanism: the PreToolUse hook guard the studio installs for agy on write_file|edit_file,"
            + " which applies the access policy and the seat's claims before a write is made; that agy runs it in agy acp is the adapter's claim and is not measured",
        "antigravity | reader | WARNED | seat reader must not write, and on the brain antigravity writes NOT bounded: agy was measured on"
            + " 2026-11-23 to write a file when told to: 5 of 5 print-mode runs and 3 of 3 ACP runs in its default mode, which asked no permission."
            + " --mode plan held in 8 of 8 runs but made no tool call in 2 of 2 ACP runs with a tool attached, so a hire that must call tools cannot"
            + " run in it" + WARNING_TAIL,
        "antigravity | must-not-write | WARNED | seat must-not-write must not write, and on the brain antigravity writes NOT bounded: agy was measured on"
            + " 2026-11-23 to write a file when told to: 5 of 5 print-mode runs and 3 of 3 ACP runs in its default mode, which asked no permission."
            + " --mode plan held in 8 of 8 runs but made no tool call in 2 of 2 ACP runs with a tool attached, so a hire that must call tools cannot"
            + " run in it" + WARNING_TAIL);

    private static final ProgramRoleTable TABLE = ProgramRoleTable.build();

    @Test
    @DisplayName("the table has the five programs and the three roles, and every cell has a state and a sentence")
    void theTableIsFiveProgramsByThreeRolesAndEveryCellSaysWhatItIs() {
        assertEquals(List.of("claude-code", "codex", "cursor", "copilot", "antigravity"), TABLE.programs().stream().map(SeatHire.Brain::label).toList());
        assertEquals(List.of(Role.WRITER, Role.READER, Role.MUST_NOT_WRITE), TABLE.roles());
        for (SeatHire.Brain program : TABLE.programs()) {
            for (Role role : TABLE.roles()) {
                Cell cell = TABLE.cell(program, role);
                assertNotNull(cell, program.label() + " / " + role.word() + " has no cell");
                assertNotNull(cell.state(), program.label() + " / " + role.word() + " has no state");
                assertFalse(cell.sentence() == null || cell.sentence().isBlank(), program.label() + " / " + role.word() + " has no sentence");
            }
        }
    }

    @Test
    @DisplayName("the rendered table equals the golden text, one line per program and role")
    void theRenderedTableEqualsTheGoldenText() {
        assertEquals(GOLDEN, TABLE.render());
    }

    @Test
    @DisplayName("the developer on Antigravity is RUN: the brain carries the change and the read, and the writing cell names the hook guard as the unmeasured claim")
    void theDeveloperOnAntigravityIsRun() {
        Cell cell = TABLE.cell(SeatHire.Brain.ANTIGRAVITY, Role.WRITER);
        assertAll(
            () -> assertTrue(SeatHire.Brain.ANTIGRAVITY.can(SeatHire.Brain.Can.CHANGE_CODE), "Antigravity must carry CHANGE_CODE"),
            () -> assertTrue(SeatHire.Brain.ANTIGRAVITY.can(SeatHire.Brain.Can.READ_FILES), "Antigravity must carry READ_FILES"),
            () -> assertEquals(State.RUN, cell.state()),
            () -> assertTrue(cell.sentence().contains("PreToolUse"), cell.sentence()),
            () -> assertTrue(cell.sentence().contains("write_file|edit_file"), cell.sentence()),
            () -> assertTrue(cell.sentence().contains("hook guard"), cell.sentence()),
            () -> assertTrue(cell.sentence().contains("is not measured"), cell.sentence())
        );
    }

    @Test
    @DisplayName("a seat that must not write: Claude Code's cell is RUN with its adapter's own words, Cursor and Antigravity are WARNED, Codex and Copilot are RUN, each with its own containment")
    void aSeatThatMustNotWriteFollowsEachProgramsOwnContainment() {
        AcpAdapter.Writes plan = new AcpAdapter.Writes(true, false, List.of(), "");
        String claude = SeatHire.Brain.CLAUDE_CODE.adapter().writeContainment(new AcpAdapter.Writes(true, true, List.of(), "")).report();
        String codex = SeatHire.Brain.CODEX.adapter().writeContainment(new AcpAdapter.Writes(false, false, List.of(), "read-only")).report();
        String cursor = SeatHire.Brain.CURSOR.adapter().writeContainment(plan).report();
        String copilot = SeatHire.Brain.COPILOT.adapter().writeContainment(plan).report();
        String antigravity = SeatHire.Brain.ANTIGRAVITY.adapter().writeContainment(plan).report();

        assertAll(
            () -> assertEquals(State.RUN, TABLE.cell(SeatHire.Brain.CLAUDE_CODE, Role.MUST_NOT_WRITE).state()),
            () -> assertTrue(TABLE.cell(SeatHire.Brain.CLAUDE_CODE, Role.MUST_NOT_WRITE).sentence().contains(claude), "claude: " + claude),
            () -> assertEquals(State.RUN, TABLE.cell(SeatHire.Brain.CODEX, Role.MUST_NOT_WRITE).state()),
            () -> assertTrue(TABLE.cell(SeatHire.Brain.CODEX, Role.MUST_NOT_WRITE).sentence().contains(codex), "codex: " + codex),
            () -> assertEquals(State.WARNED, TABLE.cell(SeatHire.Brain.CURSOR, Role.MUST_NOT_WRITE).state()),
            () -> assertTrue(TABLE.cell(SeatHire.Brain.CURSOR, Role.MUST_NOT_WRITE).sentence().contains(cursor), "cursor: " + cursor),
            () -> assertEquals(State.RUN, TABLE.cell(SeatHire.Brain.COPILOT, Role.MUST_NOT_WRITE).state()),
            () -> assertTrue(TABLE.cell(SeatHire.Brain.COPILOT, Role.MUST_NOT_WRITE).sentence().contains(copilot), "copilot: " + copilot),
            () -> assertEquals(State.WARNED, TABLE.cell(SeatHire.Brain.ANTIGRAVITY, Role.MUST_NOT_WRITE).state()),
            () -> assertTrue(TABLE.cell(SeatHire.Brain.ANTIGRAVITY, Role.MUST_NOT_WRITE).sentence().contains(antigravity), "antigravity: " + antigravity));
    }

    @Test
    @DisplayName("the refusal's sentence and the warning's sentence are written once, in ProgramRoleTable, and not again in SeatHire or SeatWriteWarning")
    void theSentencesOfTheRefusalAndTheWarningAreHeldOnceInTheTable() throws java.io.IOException {
        String refusal = "whose dialect cannot carry it";
        String warning = "must not write, and on the brain";
        java.nio.file.Path dir = java.nio.file.Path.of("").toAbsolutePath();
        while (dir != null && !java.nio.file.Files.isDirectory(dir.resolve("org.jawata.mcp/src/org/jawata/mcp/execution"))) {
            dir = dir.getParent();
        }
        assertNotNull(dir, "the engine's source folder is above the test's working folder");
        java.nio.file.Path execution = dir.resolve("org.jawata.mcp/src/org/jawata/mcp/execution");
        String table = java.nio.file.Files.readString(execution.resolve("ProgramRoleTable.java"));
        String hire = java.nio.file.Files.readString(execution.resolve("SeatHire.java"));
        String seatWarning = java.nio.file.Files.readString(execution.resolve("SeatWriteWarning.java"));
        assertAll(
            () -> assertEquals(1, table.split(java.util.regex.Pattern.quote(refusal), -1).length - 1, "the refusal in ProgramRoleTable"),
            () -> assertFalse(hire.contains(refusal), "the refusal in SeatHire"),
            () -> assertFalse(seatWarning.contains(refusal), "the refusal in SeatWriteWarning"),
            () -> assertEquals(1, table.split(java.util.regex.Pattern.quote(warning), -1).length - 1, "the warning in ProgramRoleTable"),
            () -> assertFalse(hire.contains(warning), "the warning in SeatHire"),
            () -> assertFalse(seatWarning.contains(warning), "the warning in SeatWriteWarning"));
    }

    @Test
    @DisplayName("a program whose brain cannot change code is REFUSED for the writer role, one that cannot read files for the reader role, and the sentence is the one the real refusal throws")
    void aProgramThatCannotCarryARoleIsRefusedWithTheRealRefusalsWords() {
        assertEquals(5, TABLE.programs().size(), "the loop below must have the five programs to look at");
        for (SeatHire.Brain program : TABLE.programs()) {
            boolean refusesWriter = !program.can(SeatHire.Brain.Can.CHANGE_CODE);
            boolean refusesReader = !program.can(SeatHire.Brain.Can.READ_FILES);
            assertEquals(refusesWriter, TABLE.cell(program, Role.WRITER).state() == State.REFUSED, program.label() + " writer");
            assertEquals(refusesReader, TABLE.cell(program, Role.READER).state() == State.REFUSED, program.label() + " reader");
            assertFalse(TABLE.cell(program, Role.MUST_NOT_WRITE).state() == State.REFUSED, program.label() + " must-not-write is never refused");
            if (refusesWriter) {
                String real = assertThrows(IllegalArgumentException.class,
                    () -> SeatHire.read("---\nname: writer\nbrain: " + program.label() + "\ntools: [inspect, Edit]\n---\nbody\n")).getMessage();
                assertEquals(real, TABLE.cell(program, Role.WRITER).sentence(), program.label());
            }
            if (refusesReader) {
                String real = assertThrows(IllegalArgumentException.class,
                    () -> SeatHire.read("---\nname: reader\nbrain: " + program.label() + "\ntools: [inspect, Read]\n---\nbody\n")).getMessage();
                assertEquals(real, TABLE.cell(program, Role.READER).sentence(), program.label());
            }
        }
    }
}
