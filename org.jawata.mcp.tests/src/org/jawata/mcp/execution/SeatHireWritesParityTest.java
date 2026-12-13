package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.engine.SeatSettings;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28h-bugfixes Stage 2d, architect finding F1, step FX-E2a: the warning a Seats row carries for a seat equals the warning the hire's answer
 * carries for the same seat, which the hire tool makes from the seat's own dialect asked with the real endpoint of the resident.
 */
class SeatHireWritesParityTest {

    private static final SelfEndpoint RESIDENT = new SelfEndpoint("http://localhost/mcp", "probe", null);

    @TempDir
    Path folder;

    private final Map<String, String> stored = new HashMap<>();
    private final EngineSettings settings = key -> Optional.ofNullable(stored.get(key));

    /** The seat file of a seat named probe, on the given brain, listing the given tools. */
    private String seatFile(String brain, String tools) {
        return "---\nname: probe\nbrain: " + brain + "\ntools: " + tools + "\n---\nbody\n";
    }

    /** The warning of the hire's answer for the seat file, made the way the hire tool makes it, with a real endpoint; null for none. */
    private static String theHiresWarning(String seatFile) {
        SeatHire seat = SeatHire.read(seatFile);
        return SeatWriteWarning.of(seat.seat(), seat.editsFiles(), seat.brain().label(), seat.dialect(RESIDENT, List.of()).writeContainment())
            .orElse(null);
    }

    /** The warning of the Seats row of the seat the file holds, as the settings door shows it. */
    private String theRowsWarning(String seatFile) throws IOException {
        Files.writeString(folder.resolve("probe.md"), seatFile);
        SeatSettings door = SeatSettingsService.overFolder(folder, settings, Set.of("rename_symbol"));
        return door.seats().seats().stream().filter(row -> row.name().equals("probe")).findFirst().orElseThrow().writeWarning();
    }

    @Test
    @DisplayName("a Claude Code seat that lists only inspect: the Seats row's warning is the warning of the hire's answer")
    void aClaudeSeatListingOnlyInspectIsWarnedAlikeInTheRowAndTheAnswer() throws IOException {
        String file = seatFile("claude-code", "[inspect]");

        assertEquals(theHiresWarning(file), theRowsWarning(file));
    }

    @Test
    @DisplayName("a Claude Code seat that lists inspect and experience: the Seats row's warning is the warning of the hire's answer")
    void aClaudeSeatListingExperienceIsWarnedAlikeInTheRowAndTheAnswer() throws IOException {
        String file = seatFile("claude-code", "[inspect, experience]");

        assertEquals(theHiresWarning(file), theRowsWarning(file));
    }

    @Test
    @DisplayName("about(seat) for a Cursor seat that lists only inspect: present, the text is the seat's own sentence, the basis is INSTRUCTION")
    void theWarningAboutACursorSeatListingOnlyInspectIsTheSeatsCellAndRestsOnAnInstruction() {
        SeatHire seat = new SeatHire("probe", SeatHire.Brain.CURSOR, null, List.of("inspect"), HiredBrain.Ceilings.none(), "");

        Optional<SeatWriteWarning.Warning> warning = SeatWriteWarning.about(seat);

        assertEquals(true, warning.isPresent(), "a Cursor seat that must not write is warned");
        assertEquals(seat.onItsProgram().sentence(), warning.get().text());
        assertEquals(ProgramRoleTable.warningSentence("probe", "cursor",
            SeatHire.Brain.CURSOR.adapter().writeContainment(new AcpAdapter.Writes(true, false, List.of(), ""))), warning.get().text(),
            "the words are the warning's one place of words, not a fixed text");
        assertEquals(WriteContainment.Basis.INSTRUCTION.name(), warning.get().basis());
        assertEquals("probe", warning.get().seat());
        assertEquals("cursor", warning.get().brain());
    }

    @Test
    @DisplayName("about(seat) for a Claude Code seat that lists inspect and experience: empty")
    void noWarningAboutAClaudeSeatListingInspectAndExperience() {
        SeatHire seat = new SeatHire("probe", SeatHire.Brain.CLAUDE_CODE, null, List.of("inspect", "experience"), HiredBrain.Ceilings.none(), "");

        assertEquals(Optional.empty(), SeatWriteWarning.about(seat));
    }

    @Test
    @DisplayName("about(seat) for a Cursor seat that lists inspect and Edit: empty, it may write")
    void noWarningAboutACursorSeatThatMayWrite() {
        SeatHire seat = new SeatHire("probe", SeatHire.Brain.CURSOR, null, List.of("inspect", "Edit"), HiredBrain.Ceilings.none(), "");

        assertEquals(Optional.empty(), SeatWriteWarning.about(seat));
    }

    @Test
    @DisplayName("about(seat) for a Codex seat that lists only inspect: empty, its sandbox holds the writes")
    void noWarningAboutACodexSeatListingOnlyInspect() {
        SeatHire seat = new SeatHire("probe", SeatHire.Brain.CODEX, null, List.of("inspect"), HiredBrain.Ceilings.none(), "");

        assertEquals(Optional.empty(), SeatWriteWarning.about(seat));
    }

    @Test
    @DisplayName("control: a Cursor seat that lists only inspect: the Seats row's warning is the warning of the hire's answer")
    void aCursorSeatListingOnlyInspectIsWarnedAlikeInTheRowAndTheAnswer() throws IOException {
        String file = seatFile("cursor", "[inspect]");

        assertEquals(theHiresWarning(file), theRowsWarning(file));
    }
}
