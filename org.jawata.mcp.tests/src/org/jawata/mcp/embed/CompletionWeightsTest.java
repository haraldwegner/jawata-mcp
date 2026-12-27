package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** The public face of the checked weights: check 4 on open, then tensors read as floats. */
class CompletionWeightsTest {

    private static final String NAME = "model.safetensors";

    /** The 28 data bytes of the fixture header: a = 1.5, -2, 3, 4.25 as F32; b = 0.5, 2, 0 as F32. */
    private static byte[] data() {
        ByteBuffer b = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN);
        b.putFloat(1.5f).putFloat(-2f).putFloat(3f).putFloat(4.25f);
        b.putFloat(0.5f).putFloat(2f).putFloat(0f);
        return b.array();
    }

    /** Writes the stand-in model into a fresh folder; returns the folder. */
    private static Path folderWithModel() throws Exception {
        Path folder = WeightsFixtures.folder();
        WeightsFixtures.write(folder, NAME, WeightsFixtures.file(WeightsFixtures.HEADER, data()));
        return folder;
    }

    /** The pins text holding the model's own sha256 as {@code ownSha}. */
    private static String pins(String ownSha) {
        return NAME + " 0000 " + ownSha + "\ntokenizer.json - -\n";
    }

    /** Opens a fresh stand-in folder with the pin that matches its model file. */
    private static CompletionWeights opened() throws Exception {
        Path folder = folderWithModel();
        return CompletionWeights.open(folder, pins(WeightsFixtures.sha256(folder.resolve(NAME))));
    }

    @Test
    void a_stored_f32_tensor_is_returned_with_its_values() throws Exception {
        assertArrayEquals(new float[] {1.5f, -2f, 3f, 4.25f}, opened().tensor("a"), 0f);
    }

    /**
     * The completion model is 32-bit only (D6): an F16 model file is refused at open by check 4 with a WeightsRefused,
     * its message naming the dtype.
     */
    @Test
    void an_f16_tensor_is_refused() throws Exception {
        Path folder = WeightsFixtures.folder();
        String f16 = "{\"a\":{\"dtype\":\"F16\",\"shape\":[2,2],\"data_offsets\":[0,8]}}";
        WeightsFixtures.write(folder, NAME, WeightsFixtures.file(f16, WeightsFixtures.data(8)));
        WeightsRefused e = assertThrows(WeightsRefused.class,
                () -> CompletionWeights.open(folder, pins(WeightsFixtures.sha256(folder.resolve(NAME)))));
        assertTrue(e.getMessage().contains("F16"), e.getMessage());
    }

    @Test
    void the_shape_is_the_one_of_the_header() throws Exception {
        assertArrayEquals(new int[] {2, 2}, opened().shape("a"));
    }

    @Test
    void a_file_whose_sha256_differs_from_the_pin_is_refused_naming_check_4() throws Exception {
        Path folder = folderWithModel();
        String wrong = "0".repeat(64);
        WeightsRefused refused = assertThrows(WeightsRefused.class, () -> CompletionWeights.open(folder, pins(wrong)));
        assertTrue(refused.getMessage().contains("check 4"), refused.getMessage());
    }

    @Test
    void an_unknown_tensor_name_throws_naming_it() throws Exception {
        CompletionWeights w = opened();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> w.tensor("missing"));
        assertTrue(e.getMessage().contains("missing"), e.getMessage());
    }

    @Test
    void has_tells_a_present_name_from_an_absent_one() throws Exception {
        CompletionWeights w = opened();
        assertTrue(w.has("a"));
        assertFalse(w.has("missing"));
    }

    @Test
    void the_tokenizer_path_is_in_the_folder_and_its_absence_throws_naming_it() throws Exception {
        Path folder = folderWithModel();
        CompletionWeights w = CompletionWeights.open(folder, pins(WeightsFixtures.sha256(folder.resolve(NAME))));
        IllegalStateException e = assertThrows(IllegalStateException.class, w::tokenizerJson);
        assertTrue(e.getMessage().contains("tokenizer.json"), e.getMessage());
        WeightsFixtures.write(folder, "tokenizer.json", "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(folder.resolve("tokenizer.json"), w.tokenizerJson());
    }
}
