package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The pin line format: {@code <file name> <sourceSha256> <ownSha256 or ->}, blanks as separators. */
class WeightsPinTest {

    @Test
    void parse_reads_a_valid_line() {
        WeightsPin pin = WeightsPin.parse("model.safetensors aa11 bb22");
        assertEquals("model.safetensors", pin.fileName());
        assertEquals("aa11", pin.sourceSha256());
        assertEquals("bb22", pin.ownSha256());
    }

    @Test
    void parseAll_skips_comment_lines_and_blank_lines() {
        List<WeightsPin> pins = WeightsPin.parseAll("# pinned weights\n\nmodel.safetensors aa11 -\n# the tail\n");
        assertEquals(1, pins.size());
        assertEquals("model.safetensors", pins.get(0).fileName());
    }

    @Test
    void a_line_with_two_fields_is_refused() {
        assertThrows(IllegalArgumentException.class, () -> WeightsPin.parse("model.safetensors aa11"));
    }
}
