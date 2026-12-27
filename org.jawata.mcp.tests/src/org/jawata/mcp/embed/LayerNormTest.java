package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/** LayerNorm: per-token normalisation with population variance, then gamma and beta. */
class LayerNormTest {

    @Test
    void normalisesOneTokenToZeroMeanAndUnitPopulationVariance() {
        float[] x = {1, 2, 3, 4};
        LayerNorm norm = new LayerNorm(new float[] {1, 1, 1, 1}, new float[] {0, 0, 0, 0}, 0f);
        norm.applyInPlace(x, 1);
        assertArrayEquals(new float[] {-1.3416f, -0.4472f, 0.4472f, 1.3416f}, x, 1e-4f);
    }

    @Test
    void gammaScalesAndBetaShifts() {
        float[] x = {1, 2, 3, 4};
        LayerNorm norm = new LayerNorm(new float[] {2, 2, 2, 2}, new float[] {1, 1, 1, 1}, 0f);
        norm.applyInPlace(x, 1);
        assertArrayEquals(new float[] {-1.6832f, 0.1056f, 1.8944f, 3.6832f}, x, 1e-4f);
    }
}
