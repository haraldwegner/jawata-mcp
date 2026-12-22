package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes Stage 2d, architect finding F1, migration step M2: a seat gives its own answer to "what holds this seat's writes back", as
 * data ({@link SeatHire#writes()}) and as the cell of the program x role table ({@link SeatHire#onItsProgram()}), so no caller needs a
 * running resident's address or a made-up seat to ask it.
 */
class SeatWritesTest {

    private static final SelfEndpoint RESIDENT = new SelfEndpoint("http://localhost/mcp", "probe", null);

    @Test
    @DisplayName("for each of the five programs and each role, the cell a seat gives on its program is the cell the program x role table holds, state and sentence")
    void aSeatsCellIsTheTablesCell() {
        ProgramRoleTable table = ProgramRoleTable.build();
        for (SeatHire.Brain brain : SeatHire.Brain.programs()) {
            for (ProgramRoleTable.Role role : ProgramRoleTable.Role.values()) {
                SeatHire seat = new SeatHire(role.word(), brain, null, role.tools(), HiredBrain.Ceilings.none(), "");
                assertEquals(table.cell(brain, role), seat.onItsProgram(), brain + " | " + role.word());
            }
        }
    }

    @Test
    @DisplayName("the cell of a seat the program cannot carry is a refusal with the sentence of the refusal, never a warning or a run")
    void aSeatTheProgramCannotCarryIsRefused() {
        ProgramRoleTable.Role role = ProgramRoleTable.Role.WRITER;
        ProgramRoleTable.Cell cell = new SeatHire(role.word(), SeatHire.Brain.CODEX, null, role.tools(), HiredBrain.Ceilings.none(), "").onItsProgram();
        assertEquals(ProgramRoleTable.State.REFUSED, cell.state());
        assertEquals(ProgramRoleTable.refusalOf(role.tools(), SeatHire.Brain.CODEX).orElseThrow(), cell.sentence());
    }

    @Test
    @DisplayName("a writer seat has writes that are not read-only, and a seat that must not write has read-only writes, on the programs whose plan mode follows the seat")
    void theWritesFollowWhetherTheSeatMayWrite() {
        for (SeatHire.Brain brain : List.of(SeatHire.Brain.CLAUDE_CODE, SeatHire.Brain.CURSOR)) {
            ProgramRoleTable.Role writer = ProgramRoleTable.Role.WRITER;
            ProgramRoleTable.Role silent = ProgramRoleTable.Role.MUST_NOT_WRITE;
            assertFalse(new SeatHire(writer.word(), brain, null, writer.tools(), HiredBrain.Ceilings.none(), "").writes().readOnly(), brain + " writer");
            assertTrue(new SeatHire(silent.word(), brain, null, silent.tools(), HiredBrain.Ceilings.none(), "").writes().readOnly(), brain + " must-not-write");
        }
        ProgramRoleTable.Role reader = ProgramRoleTable.Role.READER;
        AcpAdapter.Writes onClaude = new SeatHire(reader.word(), SeatHire.Brain.CLAUDE_CODE, null, reader.tools(), HiredBrain.Ceilings.none(), "").writes();
        assertTrue(onClaude.residentAttached(), "a real hire has the resident attached");
        assertEquals(List.of("Read"), onClaude.builtIns(), "the readers the seat lists are the built-ins it is offered");
    }

    @Test
    @DisplayName("the writes of a Claude Code seat that lists the experience tool are read-only, because the seat may not write and the CLI's own editors are not offered when the resident is attached, and its cell is a run on that mechanism")
    void aClaudeSeatThatListsExperienceHasItsEditorsWithheldAndIsRun() {
        SeatHire seat = new SeatHire("probe", SeatHire.Brain.CLAUDE_CODE, null, List.of("inspect", "experience"), HiredBrain.Ceilings.none(), "");
        assertTrue(seat.writes().readOnly());
        assertTrue(seat.writes().residentAttached());
        assertEquals(ProgramRoleTable.State.RUN, seat.onItsProgram().state());
        assertTrue(seat.onItsProgram().sentence().contains("writes REFUSED by a mechanism"), seat.onItsProgram().sentence());
    }

    @Test
    @DisplayName("a dialect's own answer equals its program's adapter asked with the seat's writes, for every program and role, and for a Claude Code seat that lists experience")
    void theDialectAnswersWhatTheAdapterAnswersForTheSeatsWrites() {
        for (SeatHire.Brain brain : SeatHire.Brain.programs()) {
            for (ProgramRoleTable.Role role : ProgramRoleTable.Role.values()) {
                SeatHire seat = new SeatHire(role.word(), brain, null, role.tools(), HiredBrain.Ceilings.none(), "");
                if (brain == SeatHire.Brain.ANTIGRAVITY && !seat.writes().readOnly()) {
                    // the one exception, finding 28hb-318: the hook guard is the adapter's claim and is not measured, so the dialect keeps the answer it was measured with
                    assertEquals(ProgramRoleTable.Role.WRITER, role, "only the writing role is the exception");
                    assertEquals("NONE", seat.dialect(RESIDENT, List.of()).writeContainment().basis().name(), brain + " | " + role.word() + " dialect");
                    assertEquals("MECHANISM", brain.adapter().writeContainment(seat.writes()).basis().name(), brain + " | " + role.word() + " adapter");
                    continue;
                }
                assertEquals(brain.adapter().writeContainment(seat.writes()), seat.dialect(RESIDENT, List.of()).writeContainment(), brain + " | " + role.word());
            }
        }
        SeatHire claude = new SeatHire("probe", SeatHire.Brain.CLAUDE_CODE, null, List.of("inspect", "experience"), HiredBrain.Ceilings.none(), "");
        assertEquals(SeatHire.Brain.CLAUDE_CODE.adapter().writeContainment(claude.writes()), claude.dialect(RESIDENT, List.of()).writeContainment());
    }
}
