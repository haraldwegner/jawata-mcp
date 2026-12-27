package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Check 2: the header of a {@code .safetensors} file is validated; each refusal is its own test. */
class SafeTensorsHeaderTest {

    @TempDir
    Path folder;

    private static final String HEADER = WeightsFixtures.HEADER;

    private Path file(String name, byte[] content) throws Exception {
        return WeightsFixtures.write(folder, name, content);
    }

    private static SafeTensorsHeader.Tensor tensor(SafeTensorsHeader.Table table, String name) {
        return table.tensors().stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    private static WeightsRefused refused(Path p) {
        return assertThrows(WeightsRefused.class, () -> SafeTensorsHeader.read(p));
    }

    @Test
    void a_valid_file_gives_a_table_of_its_two_tensors() throws Exception {
        Path p = file("model.safetensors", WeightsFixtures.valid());
        SafeTensorsHeader.Table table = SafeTensorsHeader.read(p);
        assertEquals(2, table.tensors().size());
        assertEquals(8 + HEADER.getBytes("UTF-8").length, table.dataStart());

        SafeTensorsHeader.Tensor a = tensor(table, "a");
        assertEquals("F32", a.dtype());
        assertArrayEquals(new long[] {2, 2}, a.shape());
        assertEquals(0, a.begin());
        assertEquals(16, a.end());

        SafeTensorsHeader.Tensor b = tensor(table, "b");
        assertEquals("F32", b.dtype());
        assertArrayEquals(new long[] {3}, b.shape());
        assertEquals(16, b.begin());
        assertEquals(28, b.end());
    }

    /** A header declaring a 16-bit tensor is refused, and the refusal names the dtype. */
    @Test
    void a_16_bit_tensor_is_refused_and_the_message_names_its_dtype() throws Exception {
        for (String dtype : new String[] {"F16", "BF16"}) {
            String header = "{\"a\":{\"dtype\":\"" + dtype + "\",\"shape\":[2],\"data_offsets\":[0,4]}}";
            Path p = file("sixteen-" + dtype + ".safetensors", WeightsFixtures.file(header, WeightsFixtures.data(4)));
            WeightsRefused refusal = refused(p);
            assertTrue(refusal.getMessage().contains(dtype), "the refusal must name " + dtype + ": " + refusal.getMessage());
        }
    }

    @Test
    void a_file_shorter_than_eight_bytes_is_refused_with_check_2() throws Exception {
        Path p = file("short.safetensors", new byte[] {1, 2, 3, 4, 5});
        assertEquals("2", refused(p).check);
    }

    @Test
    void a_header_length_larger_than_the_file_is_refused_with_check_2() throws Exception {
        Path p = file("model.safetensors", WeightsFixtures.withHeaderLength(WeightsFixtures.valid(), 100_000));
        assertEquals("2", refused(p).check);
    }

    @Test
    void a_header_that_is_not_json_is_refused_with_check_2() throws Exception {
        Path p = file("model.safetensors", WeightsFixtures.file("not json at all!!", WeightsFixtures.data(28)));
        assertEquals("2", refused(p).check);
    }

    @Test
    void a_dtype_i64_is_refused_with_check_2() throws Exception {
        String header = "{\"a\":{\"dtype\":\"I64\",\"shape\":[2],\"data_offsets\":[0,16]},"
                + "\"b\":{\"dtype\":\"F32\",\"shape\":[3],\"data_offsets\":[16,28]}}";
        Path p = file("model.safetensors", WeightsFixtures.file(header, WeightsFixtures.data(28)));
        assertEquals("2", refused(p).check);
    }

    @Test
    void a_negative_shape_value_is_refused_with_check_2() throws Exception {
        String header = "{\"a\":{\"dtype\":\"F32\",\"shape\":[-2,2],\"data_offsets\":[0,16]},"
                + "\"b\":{\"dtype\":\"F32\",\"shape\":[3],\"data_offsets\":[16,28]}}";
        Path p = file("model.safetensors", WeightsFixtures.file(header, WeightsFixtures.data(28)));
        assertEquals("2", refused(p).check);
    }

    @Test
    void an_offset_beyond_the_data_area_is_refused_with_check_2() throws Exception {
        String header = "{\"a\":{\"dtype\":\"F32\",\"shape\":[2,2],\"data_offsets\":[0,16]},"
                + "\"b\":{\"dtype\":\"F32\",\"shape\":[3],\"data_offsets\":[40,46]}}";
        Path p = file("model.safetensors", WeightsFixtures.file(header, WeightsFixtures.data(28)));
        assertEquals("2", refused(p).check);
    }

    @Test
    void rangesThatTileButEndBeyondTheDataAreaAreRefused() throws Exception {
        String header = "{\"a\":{\"dtype\":\"F32\",\"shape\":[4],\"data_offsets\":[0,16]},"
                + "\"b\":{\"dtype\":\"F32\",\"shape\":[3],\"data_offsets\":[16,28]}}";
        byte[] data = Arrays.copyOf(WeightsFixtures.data(28), 20);
        Path p = file("model.safetensors", WeightsFixtures.file(header, data));
        assertEquals("2", refused(p).check);
    }

    @Test
    void a_shape_that_disagrees_with_the_byte_count_is_refused_with_check_2() throws Exception {
        String header = "{\"a\":{\"dtype\":\"F32\",\"shape\":[2,2],\"data_offsets\":[0,16]},"
                + "\"b\":{\"dtype\":\"F32\",\"shape\":[4],\"data_offsets\":[16,28]}}";
        Path p = file("model.safetensors", WeightsFixtures.file(header, WeightsFixtures.data(28)));
        assertEquals("2", refused(p).check);
    }

    @Test
    void two_overlapping_ranges_are_refused_with_check_2() throws Exception {
        String header = "{\"a\":{\"dtype\":\"F32\",\"shape\":[2,2],\"data_offsets\":[0,16]},"
                + "\"b\":{\"dtype\":\"F32\",\"shape\":[3],\"data_offsets\":[8,14]}}";
        Path p = file("model.safetensors", WeightsFixtures.file(header, WeightsFixtures.data(28)));
        assertEquals("2", refused(p).check);
    }

    @Test
    void a_gap_between_ranges_is_refused_with_check_2() throws Exception {
        String header = "{\"a\":{\"dtype\":\"F32\",\"shape\":[2,2],\"data_offsets\":[0,16]},"
                + "\"b\":{\"dtype\":\"F32\",\"shape\":[3],\"data_offsets\":[18,24]}}";
        Path p = file("model.safetensors", WeightsFixtures.file(header, WeightsFixtures.data(24)));
        assertEquals("2", refused(p).check);
    }

    @Test
    void trailing_bytes_after_the_last_range_are_accepted() throws Exception {
        byte[] data = Arrays.copyOf(WeightsFixtures.data(28), 33);
        Path p = file("model.safetensors", WeightsFixtures.file(HEADER, data));
        SafeTensorsHeader.Table table = SafeTensorsHeader.read(p);
        assertEquals(2, table.tensors().size());
    }
}
