package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/** GELU in the exact erf form, as the checkpoint declares it. */
class ActivationTest {

    @Test
    void geluOfKnownPointsIsTheExactErfForm() {
        float[] x = {0f, 1f, -1f, 6f};
        Activation.GELU.applyInPlace(x);
        assertArrayEquals(new float[] {0f, 0.8413f, -0.1587f, 6f}, x, 1e-4f);
    }
}
