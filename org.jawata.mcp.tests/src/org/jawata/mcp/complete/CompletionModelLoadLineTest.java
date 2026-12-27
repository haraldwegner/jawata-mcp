package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Pins the one INFO line a completion model logs when it is opened: its text, and that opening the build's weights folder leaves that line with the weights' size and a non-negative number of milliseconds.
 */
class CompletionModelLoadLineTest {

    /**
     * The line names the weights size in bytes and the milliseconds the opening took, in the fixed sentence.
     */
    @Test
    void loadLineNamesTheBytesAndTheMillis() {
        assertEquals("completion model loaded: 352824384 bytes of weights in 1500 ms",
                CompletionModel.loadLine(352824384L, 1500L));
    }

    /**
     * Opening the build's weights folder leaves as its last load line the loadLine text of that folder's model.safetensors size and a non-negative millisecond count; skipped when the weights cache is absent.
     *
     * @throws Exception when the weights cannot be read
     */
    @Test
    void openLeavesTheLoadLineOfTheWeights() throws Exception {
        Path folder = Path.of(System.getProperty("user.dir"), "build", "weights-cache");
        Assumptions.assumeTrue(Files.isRegularFile(folder.resolve("model.safetensors")),
                "weights not found in " + folder);
        long bytes = Files.size(folder.resolve("model.safetensors"));
        try (CompletionModel model = CompletionModel.open(folder)) {
            String line = CompletionModel.lastLoadLine;
            assertNotNull(line);
            assertTrue(line.endsWith(" ms"), line);
            long millis = Long.parseLong(line.substring(line.indexOf(" in ") + 4, line.length() - 3));
            assertTrue(millis >= 0, line);
            assertEquals(CompletionModel.loadLine(bytes, millis), line);
        }
    }
}
