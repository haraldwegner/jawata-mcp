package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** The build step: an unfetched pin is skipped, and a file already in the cache is copied with no URL opened. */
class FetchWeightsTest {

    /** Runs {@code FetchWeights.main} and returns what it printed on standard output. */
    private static String run(String... args) throws Exception {
        PrintStream saved = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            FetchWeights.main(args);
        } finally {
            System.setOut(saved);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void a_pin_with_source_sha_dash_and_no_property_is_skipped_and_nothing_is_fetched() throws Exception {
        Path folder = WeightsFixtures.folder();
        Path pins = WeightsFixtures.write(folder, "weights.pins", "model.safetensors - -\n".getBytes(StandardCharsets.UTF_8));
        Path cache = Files.createDirectory(folder.resolve("cache"));
        Path target = folder.resolve("target");
        String saved = System.clearProperty("jawata.weights.firstFetch");
        try {
            String out = run(pins.toString(), cache.toString(), target.toString());
            assertTrue(out.contains("no pin for"), out);
            assertFalse(Files.exists(cache.resolve("model.safetensors")), "nothing is fetched");
            assertFalse(Files.exists(target.resolve("model.safetensors")), "nothing is copied");
        } finally {
            if (saved != null) {
                System.setProperty("jawata.weights.firstFetch", saved);
            }
        }
    }

    @Test
    void a_cached_file_that_matches_its_pin_is_copied_to_the_target_with_no_url_opened() throws Exception {
        Path folder = WeightsFixtures.folder();
        Path cache = Files.createDirectory(folder.resolve("cache"));
        byte[] content = WeightsFixtures.valid();
        Path cached = WeightsFixtures.write(cache, "stand-in.safetensors", content);
        String ownSha = WeightsFixtures.sha256(cached);
        // No URL exists for this file name: any fetch attempt fails the test.
        Path pins = WeightsFixtures.write(folder, "weights.pins",
                ("stand-in.safetensors " + "1".repeat(64) + " " + ownSha + "\n").getBytes(StandardCharsets.UTF_8));
        Path target = folder.resolve("target");
        String out = run(pins.toString(), cache.toString(), target.toString());
        assertArrayEquals(content, Files.readAllBytes(target.resolve("stand-in.safetensors")));
        assertFalse(out.contains("PIN "), "nothing was fetched, so no PIN line: " + out);
        try (var files = Files.list(target)) {
            assertEquals(1, files.count());
        }
    }
}
