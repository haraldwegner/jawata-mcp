package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.tools.Tool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28h-bugfixes 2e W20b (row 28hb-259): the tree the shipped seat files declare is not refused. The engine built from the tree logged at
 * every start, four times, "seat tree refused, the signed tree is in force", for architect, ux, debugger and profiler: each is a reviewer
 * whose file lists the engine's shell, and the tree's rule refused every seat that is no worker and lists a tool that changes code. The
 * reviewers were given the shell on purpose (28h z31: their instruments run through it), so the rule and the files it reads disagreed,
 * and every hire's answer carried the four lines.
 *
 * <p>Read with the engine's own answer to which tools change code (each shipped tool's flag), so the test fails when either side moves:
 * a seat file that lists a tool it may not hold, or a tool that newly says it changes code.</p>
 */
class TheShippedSeatFilesDeclareAnAcceptedTreeTest {

    @Test
    @DisplayName("2e W20b: the seat files the build carries, read with the tools the engine says change code, declare a tree the engine accepts: no refusal, no unreadable file")
    void theTreeOfTheShippedSeatFilesIsNotRefused(@TempDir Path folder) throws Exception {
        Set<String> changeCode = InertShippedTools.tools().stream().filter(Tool::changesCode).map(Tool::getName).collect(Collectors.toSet());
        List<SeatFiles.SeatFile> shipped = SeatFiles.sealed(SeatFiles.class).seats();
        for (SeatFiles.SeatFile seat : shipped) {
            Files.writeString(folder.resolve(seat.name() + ".md"), seat.text());
        }

        SeatTree.Loaded loaded = SeatTree.in(folder, changeCode);

        assertAll(
            () -> assertTrue(shipped.size() > 10, "CONTROL: the build carries its seat files: " + shipped.size()),
            () -> assertTrue(changeCode.contains("shell") && changeCode.contains("rename_symbol"),
                "CONTROL: the engine says its shell and its rename change code: " + changeCode),
            () -> assertEquals(List.of(), loaded.refusals(), "THE CLAIM: the tree the shipped seat files declare is refused"),
            () -> assertEquals(List.of(), loaded.unreadable(), "a shipped seat file could not be read"));
    }
}
