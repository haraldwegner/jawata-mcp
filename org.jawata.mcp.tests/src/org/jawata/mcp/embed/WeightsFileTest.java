package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Check 4: the load-time check of the file our fetcher wrote (sha256 against the pin, then the header). */
class WeightsFileTest {

    private static final String NAME = "model.safetensors";

    /** Fetches a valid fixture into a fresh folder; returns our file and the pin holding its sha256. */
    private static Object[] fetchedFixture() throws Exception {
        Path folder = WeightsFixtures.folder();
        byte[] content = WeightsFixtures.valid();
        Path source = WeightsFixtures.write(folder, "source.safetensors", content);
        String sourceSha = WeightsFixtures.sha256(content);
        Path out = WeightsFetcher.fetch(source.toUri(), WeightsFixtures.pin(NAME, sourceSha, ""), folder);
        String ownSha = WeightsFixtures.sha256(out);
        return new Object[] {out, WeightsFixtures.pin(NAME, sourceSha, ownSha)};
    }

    private static String refusedCheck(Executable run) {
        return assertThrows(WeightsRefused.class, run).check;
    }

    @Test
    void a_file_written_by_the_fetcher_opens_with_the_pin_holding_its_own_sha256() throws Exception {
        Object[] f = fetchedFixture();
        assertNotNull(WeightsFile.open((Path) f[0], (WeightsPin) f[1]));
    }

    @Test
    void the_same_file_with_one_data_byte_flipped_is_refused_with_check_4() throws Exception {
        Object[] f = fetchedFixture();
        Path out = (Path) f[0];
        byte[] bytes = Files.readAllBytes(out);
        bytes[bytes.length - 1] ^= 0x01;
        Files.write(out, bytes);
        WeightsPin pin = (WeightsPin) f[1];
        assertEquals("4", refusedCheck(() -> WeightsFile.open(out, pin)));
    }

    @Test
    void the_same_file_opened_with_a_pin_whose_own_sha256_is_empty_is_refused_with_check_4() throws Exception {
        Object[] f = fetchedFixture();
        WeightsPin pin = (WeightsPin) f[1];
        WeightsPin empty = WeightsFixtures.pin(pin.fileName(), pin.sourceSha256(), "");
        Path out = (Path) f[0];
        assertEquals("4", refusedCheck(() -> WeightsFile.open(out, empty)));
    }

    @Test
    void the_same_file_with_its_header_corrupted_is_refused_with_check_4() throws Exception {
        Object[] f = fetchedFixture();
        Path out = (Path) f[0];
        WeightsPin pin = (WeightsPin) f[1];
        byte[] bytes = Files.readAllBytes(out);
        int headerLength = (int) java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(0);
        String header = new String(bytes, 8, headerLength, StandardCharsets.UTF_8);
        String corrupted = header.replaceFirst("\"F32\"", "\"I64\"");
        byte[] rewritten = WeightsFixtures.file(corrupted, java.util.Arrays.copyOfRange(bytes, 8 + headerLength, bytes.length));
        Files.write(out, rewritten);
        // The pin keeps the sha256 of the rewritten file, so only the header check can refuse it.
        WeightsPin rePinned = WeightsFixtures.pin(pin.fileName(), pin.sourceSha256(), WeightsFixtures.sha256(rewritten));
        assertEquals("4", refusedCheck(() -> WeightsFile.open(out, rePinned)));
    }
}
