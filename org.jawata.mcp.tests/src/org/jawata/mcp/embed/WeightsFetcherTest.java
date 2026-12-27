package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** The fetcher: check 1 (name and JSON), the pin (source sha256), check 3 (own sha256 and our own file). */
class WeightsFetcherTest {

    private static String refusedCheck(Executable run) {
        return assertThrows(WeightsRefused.class, run).check;
    }

    private static long entries(Path folder) throws Exception {
        try (Stream<Path> s = Files.list(folder)) {
            return s.count();
        }
    }

    @Test
    void a_name_that_is_neither_safetensors_nor_json_is_refused_with_check_1_before_the_source_is_opened() throws Exception {
        Path folder = WeightsFixtures.folder();
        URI missing = folder.resolve("does-not-exist.bin").toUri();
        WeightsPin pin = WeightsFixtures.pin("model.bin", "00", "");
        // A missing source: a read error would show that the source was opened; the refusal must come first.
        assertEquals("1", refusedCheck(() -> WeightsFetcher.fetch(missing, pin, folder)));
    }

    @Test
    void a_config_json_that_is_not_a_json_object_is_refused_with_check_1() throws Exception {
        Path folder = WeightsFixtures.folder();
        byte[] content = "not json {".getBytes(StandardCharsets.UTF_8);
        Path source = WeightsFixtures.write(folder, "source.json", content);
        WeightsPin pin = WeightsFixtures.pin("config.json", WeightsFixtures.sha256(content), "");
        assertEquals("1", refusedCheck(() -> WeightsFetcher.fetch(source.toUri(), pin, folder)));
    }

    @Test
    void a_valid_json_is_written_back_compact_with_sorted_keys() throws Exception {
        Path folder = WeightsFixtures.folder();
        byte[] content = "{ \"b\": 1, \"a\": { \"y\": 2, \"x\": [1, 2] } }".getBytes(StandardCharsets.UTF_8);
        Path source = WeightsFixtures.write(folder, "source.json", content);
        WeightsPin pin = WeightsFixtures.pin("config.json", WeightsFixtures.sha256(content), "");
        Path out = WeightsFetcher.fetch(source.toUri(), pin, folder);
        assertEquals(folder.resolve("config.json"), out);
        assertEquals("{\"a\":{\"x\":[1,2],\"y\":2},\"b\":1}", Files.readString(out));
    }

    @Test
    void a_source_with_a_different_sha256_is_refused_with_check_pin_and_leaves_no_file() throws Exception {
        Path folder = WeightsFixtures.folder();
        Path source = WeightsFixtures.write(WeightsFixtures.folder(),"pin-source-" + System.nanoTime() + ".safetensors",
                WeightsFixtures.valid());
        WeightsPin pin = WeightsFixtures.pin("model.safetensors", "00".repeat(32), "");
        assertEquals("pin", refusedCheck(() -> WeightsFetcher.fetch(source.toUri(), pin, folder)));
        assertEquals(0, entries(folder));
    }

    @Test
    void trailing_junk_and_metadata_are_dropped_and_the_tensor_bytes_are_kept() throws Exception {
        Path folder = WeightsFixtures.folder();
        byte[] content = WeightsFixtures.withMetadataAndTrailingJunk();
        Path source = WeightsFixtures.write(WeightsFixtures.folder(),"junk-source-" + System.nanoTime() + ".safetensors",
                content);
        WeightsPin pin = WeightsFixtures.pin("model.safetensors", WeightsFixtures.sha256(content), "");

        Path out = WeightsFetcher.fetch(source.toUri(), pin, folder);

        assertEquals(folder.resolve("model.safetensors"), out);
        byte[] ours = Files.readAllBytes(out);
        assertFalse(new String(ours, StandardCharsets.ISO_8859_1).contains("__metadata__"));
        long n = java.nio.ByteBuffer.wrap(ours).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(0);
        assertEquals(8 + n + 28, ours.length, "no trailing bytes after the 28 data bytes");

        SafeTensorsHeader.Table table = SafeTensorsHeader.read(out);
        assertEquals("a", table.tensors().get(0).name());
        assertEquals("b", table.tensors().get(1).name());
        byte[] data = Arrays.copyOfRange(ours, (int) (8 + n), ours.length);
        assertArrayEquals(Arrays.copyOfRange(WeightsFixtures.data(28), 0, 16), Arrays.copyOfRange(data, 0, 16));
        assertArrayEquals(Arrays.copyOfRange(WeightsFixtures.data(28), 16, 28), Arrays.copyOfRange(data, 16, 28));
    }

    @Test
    void an_own_sha256_that_is_wrong_is_refused_with_check_3_and_the_file_is_deleted() throws Exception {
        Path folder = WeightsFixtures.folder();
        byte[] content = WeightsFixtures.valid();
        Path source = WeightsFixtures.write(WeightsFixtures.folder(),"own-wrong-" + System.nanoTime() + ".safetensors",
                content);
        WeightsPin pin = WeightsFixtures.pin("model.safetensors", WeightsFixtures.sha256(content), "00".repeat(32));
        assertEquals("3", refusedCheck(() -> WeightsFetcher.fetch(source.toUri(), pin, folder)));
        assertFalse(Files.exists(folder.resolve("model.safetensors")));
    }

    @Test
    void an_own_sha256_that_is_right_passes_check_3() throws Exception {
        Path folder = WeightsFixtures.folder();
        Path folder2 = WeightsFixtures.folder();
        byte[] content = WeightsFixtures.valid();
        Path source = WeightsFixtures.write(WeightsFixtures.folder(),"own-right-" + System.nanoTime() + ".safetensors",
                content);
        Path first = WeightsFetcher.fetch(source.toUri(),
                WeightsFixtures.pin("model.safetensors", WeightsFixtures.sha256(content), ""), folder);
        String own = WeightsFixtures.sha256(first);
        Path second = WeightsFetcher.fetch(source.toUri(),
                WeightsFixtures.pin("model.safetensors", WeightsFixtures.sha256(content), own), folder2);
        assertTrue(Files.exists(second));
        assertEquals(own, WeightsFixtures.sha256(second));
    }

    @Test
    void a_plain_valid_file_fetched_twice_into_the_same_folder_gives_the_same_bytes() throws Exception {
        Path folder = WeightsFixtures.folder();
        byte[] content = WeightsFixtures.valid();
        Path source = WeightsFixtures.write(WeightsFixtures.folder(),"plain-" + System.nanoTime() + ".safetensors",
                content);
        WeightsPin pin = WeightsFixtures.pin("model.safetensors", WeightsFixtures.sha256(content), "");
        byte[] once = Files.readAllBytes(WeightsFetcher.fetch(source.toUri(), pin, folder));
        byte[] twice = Files.readAllBytes(WeightsFetcher.fetch(source.toUri(), pin, folder));
        assertArrayEquals(once, twice);
    }
}
