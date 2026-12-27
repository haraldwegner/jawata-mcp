package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NamesAndCountsMeasurementTest {

    private static Path write(Path dir, String name, String text) throws IOException {
        Path file = dir.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void checkPeriodSavesTheHandFigureFromTheTuneCounts(@TempDir Path dir) throws IOException {
        Path tune = write(dir, "tune.txt", "compile compile compose\n");
        Path check = write(dir, "check.txt", "compose\ncompile it\n");
        Path names = write(dir, "names.txt", "");
        Dictionary dictionary = new Dictionary(Set.of("compile", "compose", "it"));
        NamesAndCountsMeasurement.Measurement m =
            NamesAndCountsMeasurement.measure(tune, check, names, dictionary, 5);
        assertEquals(2, m.onCheck().messages());
        assertEquals(17, m.onCheck().typed());
        assertEquals(12, m.onCheck().saved());
    }

    @Test
    void theCountsComeFromTheTuneFileOnly(@TempDir Path dir) throws IOException {
        Path tune = write(dir, "tune.txt", "");
        Path check = write(dir, "check.txt", "compile compile\n");
        Path names = write(dir, "names.txt", "");
        Dictionary dictionary = new Dictionary(Set.of("compile", "compose", "it"));
        NamesAndCountsMeasurement.Measurement m =
            NamesAndCountsMeasurement.measure(tune, check, names, dictionary, 5);
        assertEquals(0, m.onCheck().saved());
    }

    @Test
    void aNameFromTheNamesFileIsOffered(@TempDir Path dir) throws IOException {
        Path tune = write(dir, "tune.txt", "");
        Path check = write(dir, "check.txt", "zebrafish\n");
        Path withName = write(dir, "names.txt", "zebrafish\n");
        Path withoutName = write(dir, "none.txt", "");
        Dictionary dictionary = new Dictionary(Set.of("compile"));
        // "zebrafish" is 9 letters; typing "z" then accepting saves 9 - 1 - 1 = 7.
        NamesAndCountsMeasurement.Measurement offered =
            NamesAndCountsMeasurement.measure(tune, check, withName, dictionary, 5);
        assertEquals(9, offered.onCheck().typed());
        assertEquals(7, offered.onCheck().saved());
        NamesAndCountsMeasurement.Measurement notOffered =
            NamesAndCountsMeasurement.measure(tune, check, withoutName, dictionary, 5);
        assertEquals(0, notOffered.onCheck().saved());
    }

    @Test
    void blankLinesInTheNamesFileAreSkipped(@TempDir Path dir) throws IOException {
        Path tune = write(dir, "tune.txt", "");
        Path check = write(dir, "check.txt", "zebrafish\n");
        Path names = write(dir, "names.txt", "zebrafish\n\n   \nquokka\n");
        Dictionary dictionary = new Dictionary(Set.of("compile"));
        NamesAndCountsMeasurement.Measurement m =
            NamesAndCountsMeasurement.measure(tune, check, names, dictionary, 5);
        assertEquals(2, m.names());
    }

    @Test
    void percentSavedIsOneHundredTimesSavedOverTyped() {
        assertEquals(100.0 * 12 / 17,
            NamesAndCountsMeasurement.percentSaved(new ReplayHarness.Result(2, 17, 12)), 1e-9);
        assertEquals(0.0,
            NamesAndCountsMeasurement.percentSaved(new ReplayHarness.Result(0, 0, 0)));
    }
}
