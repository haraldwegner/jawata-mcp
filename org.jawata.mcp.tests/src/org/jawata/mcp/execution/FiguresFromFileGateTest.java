package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 28h-bugfixes H19 (his word 2026-12-05): a lead accepts figures only from the evidence file, never from a worker's report line. */
class FiguresFromFileGateTest {

    @Test
    @DisplayName("28h-bugfixes H19: an answer that quotes test figures and names no evidence file is refused; one that names the file passes; one with no figure passes")
    void figuresAreAcceptedOnlyWithTheirEvidenceFile() {
        List<String> fromAReportLine = FiguresFromFileGate.refusals("Accepted: the developer says 12 of 12 tests passed and 0 survived.");
        List<String> fromTheFile = FiguresFromFileGate.refusals(
            "Accepted: 12 of 12 tests passed, 0 survived, read from 28h-bugfixes-evidence/h19-figures.md.");
        List<String> spikeLine = FiguresFromFileGate.refusals("SPIKE-TESTS total=9 succeeded=9 failed=0");
        List<String> noFigure = FiguresFromFileGate.refusals("Accepted the piece; the commit is a1b2c3d.");

        assertAll(
            () -> assertEquals(1, fromAReportLine.size(), "THE CLAIM: figures from a report line were accepted"),
            () -> assertTrue(fromAReportLine.get(0).contains("evidence file"), "the refusal does not say what is missing: " + fromAReportLine),
            () -> assertEquals(List.of(), fromTheFile, "figures read from the evidence file were refused"),
            () -> assertEquals(1, spikeLine.size(), "a runner's summary line quoted with no file was accepted"),
            () -> assertEquals(List.of(), noFigure, "CONTROL: an answer that quotes no figure was refused"));
    }
}
