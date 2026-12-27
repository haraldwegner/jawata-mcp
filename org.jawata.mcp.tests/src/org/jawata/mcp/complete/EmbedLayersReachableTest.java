package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.embed.Activation;
import org.jawata.mcp.embed.LayerNorm;
import org.jawata.mcp.embed.Linear;
import org.jawata.mcp.embed.ScalarMatMul;
import org.junit.jupiter.api.Test;

/**
 * The layer objects of the embed package, used from the complete package: the decoder of the word completion
 * uses them, so they must be reachable from outside embed.
 */
class EmbedLayersReachableTest {

    @Test
    void linearAppliesWeightThenBiasToOneRowFromOutsideEmbed() {
        // W is [in=2, out=2] = [[1,2],[3,4]], bias [0.5, -0.5], input row [1, 1]: 1*[1,2] + 1*[3,4] + bias
        Linear linear = new Linear(new float[] {1, 2, 3, 4}, new float[] {0.5f, -0.5f}, 2, 2, new ScalarMatMul());
        float[] y = linear.apply(new float[] {1, 1}, 1);
        assertEquals(2, y.length);
        assertEquals(4.5f, y[0], 1e-6f);
        assertEquals(5.5f, y[1], 1e-6f);
    }

    @Test
    void layerNormNormalizesOneRowInPlaceFromOutsideEmbed() {
        LayerNorm norm = new LayerNorm(new float[] {1, 1, 1, 1}, new float[] {0, 0, 0, 0}, 1e-5f);
        float[] x = {1, 2, 3, 4};
        norm.applyInPlace(x, 1);
        float sum = 0f;
        for (float v : x) {
            sum += v;
        }
        assertEquals(0f, sum / x.length, 1e-6f);
        assertEquals(-1.3416f, x[0], 1e-3f);
    }

    @Test
    void activationGeluAndGeluTanhGiveTheirValuesFromOutsideEmbed() {
        float[] exact = {1.0f};
        Activation.GELU.applyInPlace(exact);
        assertEquals(0.8413f, exact[0], 1e-4f);

        float[] tanh = {1.0f, 0.0f};
        Activation.GELU_TANH.applyInPlace(tanh);
        assertEquals(0.8412f, tanh[0], 1e-4f);
        assertEquals(0f, tanh[1], 1e-9f);
        assertTrue(tanh.length == 2);
    }
}
